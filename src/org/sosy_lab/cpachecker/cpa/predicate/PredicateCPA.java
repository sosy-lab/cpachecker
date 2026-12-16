// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.predicate;

import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;

import com.google.common.base.Joiner;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.SequencedSet;
import java.util.logging.Level;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.collect.PathCopyingPersistentTreeMap;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.AnalysisDirection;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.DssDecompositionOptions;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraph;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.invariants.InvariantSupplier.TrivialInvariantSupplier;
import org.sosy_lab.cpachecker.core.defaults.AutomaticCPAFactory;
import org.sosy_lab.cpachecker.core.defaults.MergeSepOperator;
import org.sosy_lab.cpachecker.core.interfaces.AbstractDomain;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.CPAFactory;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.MergeOperator;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.interfaces.StatisticsProvider;
import org.sosy_lab.cpachecker.core.interfaces.StopOperator;
import org.sosy_lab.cpachecker.core.interfaces.pcc.ProofChecker;
import org.sosy_lab.cpachecker.core.reachedset.AggregatedReachedSets;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.exceptions.CPATransferException;
import org.sosy_lab.cpachecker.util.blocking.BlockedCFAReducer;
import org.sosy_lab.cpachecker.util.blocking.interfaces.BlockComputer;
import org.sosy_lab.cpachecker.util.predicates.AbstractionManager;
import org.sosy_lab.cpachecker.util.predicates.BlockOperator;
import org.sosy_lab.cpachecker.util.predicates.bdd.BDDManagerFactory;
import org.sosy_lab.cpachecker.util.predicates.pathformula.CachingPathFormulaManager;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManager;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManagerImpl;
import org.sosy_lab.cpachecker.util.predicates.regions.RegionManager;
import org.sosy_lab.cpachecker.util.predicates.regions.SymbolicRegionManager;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView;
import org.sosy_lab.cpachecker.util.predicates.smt.Solver;
import org.sosy_lab.java_smt.api.SolverException;

/** CPA that defines symbolic predicate abstraction. */
@Options(prefix = "cpa.predicate")
public class PredicateCPA
    implements ConfigurableProgramAnalysis, StatisticsProvider, ProofChecker, AutoCloseable {

  public static CPAFactory factory() {
    return AutomaticCPAFactory.forType(PredicateCPA.class).withOptions(BlockOperator.class);
  }

  @Option(
      secure = true,
      name = "abstraction.type",
      toUppercase = true,
      values = {"BDD", "FORMULA"},
      description = "What to use for storing abstractions")
  private String abstractionType = "BDD";

  @Option(secure = true, name = "blk.useCache", description = "use caching of path formulas")
  private boolean useCache = true;

  @Option(
      secure = true,
      name = "enableBlockreducer",
      description = "Enable the possibility to precompute explicit abstraction locations.")
  private boolean enableBlockreducer = false;

  @Option(
      secure = true,
      description =
          "Use the entries of the blocks into which distributed summary synthesis decomposes the"
              + " program as explicit abstraction locations. The decomposition is configured with"
              + " the options distributedSummaries.decomposition.*, and the locations are only used"
              + " with blk.alwaysAndOnlyAtExplicitNodes or blk.alwaysAtExplicitNodes.")
  private boolean abstractAtDssBlockEntries = false;

  @Option(
      secure = true,
      name = "merge",
      values = {"SEP", "ABE"},
      toUppercase = true,
      description = "which merge operator to use for predicate cpa (usually ABE should be used)")
  private String mergeType = "ABE";

  @Option(
      secure = true,
      name = "stop",
      values = {"SEP", "SEPPCC", "SEPNAA"},
      toUppercase = true,
      description =
          "which stop operator to use for predicate cpa (usually SEP should be used in analysis)."
              + " SEPNAA works the same as SEP, except that it Never stops At Abstraction states."
              + " SEPNAA is used in bmc-IMC.properties for config bmc-incremental-ABEl to keep"
              + " exploring covered states.")
  private String stopType = "SEP";

  @Option(secure = true, description = "Direction of the analysis?")
  private AnalysisDirection direction = AnalysisDirection.FORWARD;

  protected final Configuration config;
  protected final LogManager logger;
  protected final ShutdownNotifier shutdownNotifier;

  private final PredicateAbstractDomain domain;
  private final MergeOperator merge;
  private final PredicatePrecisionAdjustment prec;
  private final StopOperator stop;
  private final PredicateTransferRelation transfer;

  private final PredicatePrecision initialPrecision;
  private final PathFormulaManager pathFormulaManager;
  private final Solver solver;
  private final PredicateCPAStatistics stats;
  private final CFA cfa;
  private final AbstractionManager abstractionManager;
  private final PredicateAbstractionManager predAbsManager;
  private final PredicateCPAInvariantsManager invariantsManager;
  private final BlockOperator blk;

  // path formulas for PCC
  private final Map<PredicateAbstractState, PathFormula> computedPathFormulaePcc = new HashMap<>();

  protected PredicateCPA(
      Configuration config,
      LogManager logger,
      BlockOperator pBlk,
      CFA pCfa,
      ShutdownNotifier pShutdownNotifier,
      Specification specification,
      AggregatedReachedSets pAggregatedReachedSets)
      throws InvalidConfigurationException, CPAException, InterruptedException {
    config.inject(this, PredicateCPA.class);

    this.config = config;
    this.logger = logger;
    shutdownNotifier = pShutdownNotifier;

    cfa = pCfa;
    blk = pBlk;

    if (enableBlockreducer && abstractAtDssBlockEntries) {
      throw new InvalidConfigurationException(
          "Only one of cpa.predicate.enableBlockreducer and cpa.predicate.abstractAtDssBlockEntries"
              + " can compute the explicit abstraction locations.");
    }
    if (enableBlockreducer) {
      BlockComputer blockComputer = new BlockedCFAReducer(config, logger);
      blk.setExplicitAbstractionNodes(blockComputer.computeAbstractionNodes(cfa));
    }
    if (abstractAtDssBlockEntries) {
      if (!blk.usesExplicitAbstractionNodes()) {
        throw new InvalidConfigurationException(
            "cpa.predicate.abstractAtDssBlockEntries needs"
                + " cpa.predicate.blk.alwaysAndOnlyAtExplicitNodes or"
                + " cpa.predicate.blk.alwaysAtExplicitNodes.");
      }
      ImmutableSet<CFANode> blockEntries = dssBlockEntries(config, cfa);
      logger.logf(
          Level.INFO, "Using the %d block entries of the DSS decomposition.", blockEntries.size());
      logger.log(Level.FINE, "Block entries of the DSS decomposition:", blockEntries);
      blk.setExplicitAbstractionNodes(blockEntries);
    }
    blk.setCFA(cfa);

    solver = Solver.create(config, logger, pShutdownNotifier);
    FormulaManagerView formulaManager = solver.getFormulaManager();
    SequencedSet<String> libraries = new LinkedHashSet<>();
    libraries.add(solver.getVersion());
    libraries.add(solver.getInterpolatingVersion());

    PathFormulaManager pfMgr =
        new PathFormulaManagerImpl(
            formulaManager, config, logger, shutdownNotifier, cfa, direction);
    if (useCache) {
      pfMgr = new CachingPathFormulaManager(pfMgr);
    }
    pathFormulaManager = pfMgr;

    RegionManager regionManager;
    if (abstractionType.equals("FORMULA") || blk.alwaysReturnsFalse()) {
      // No need to load BDD library if we never abstract (might use lots of memory)
      regionManager = new SymbolicRegionManager(solver);
    } else {
      assert abstractionType.equals("BDD");
      regionManager = new BDDManagerFactory(config, logger).createRegionManager();
      libraries.add(regionManager.getVersion());
    }
    String librariesStr = libraries.removeLast();
    if (!libraries.isEmpty()) {
      librariesStr = Joiner.on(", ").join(libraries) + " and " + librariesStr;
    }
    logger.logf(Level.INFO, "Using predicate analysis with %s.", librariesStr);

    abstractionManager = new AbstractionManager(regionManager, config, logger, solver);

    invariantsManager =
        new PredicateCPAInvariantsManager(
            config, logger, pShutdownNotifier, pCfa, specification, pAggregatedReachedSets);

    predAbsManager =
        new PredicateAbstractionManager(
            abstractionManager,
            pathFormulaManager,
            solver,
            config,
            logger,
            shutdownNotifier,
            invariantsManager.appendToAbstractionFormula()
                ? invariantsManager
                : TrivialInvariantSupplier.INSTANCE);

    PredicatePrecisionBootstrapper precisionBootstraper =
        new PredicatePrecisionBootstrapper(
            config,
            logger,
            cfa,
            abstractionManager,
            formulaManager,
            shutdownNotifier,
            pathFormulaManager,
            predAbsManager);
    initialPrecision = precisionBootstraper.prepareInitialPredicates();
    logger.log(Level.FINEST, "Initial precision is", initialPrecision);

    PredicateProvider predicateProvider =
        new PredicateProvider(config, pCfa, logger, formulaManager, predAbsManager);

    domain = new PredicateAbstractDomain(config, predAbsManager);
    merge =
        switch (mergeType) {
          case "SEP" -> MergeSepOperator.getInstance();
          case "ABE" ->
              new PredicateMergeOperator(config, logger, pathFormulaManager, predAbsManager);
          default -> throw new AssertionError("Update list of allowed merge operators");
        };
    prec =
        new PredicatePrecisionAdjustment(
            logger,
            formulaManager,
            pathFormulaManager,
            blk,
            predAbsManager,
            invariantsManager,
            predicateProvider);
    stop =
        switch (stopType) {
          case "SEP" -> new PredicateStopOperator(domain);
          case "SEPPCC" -> new PredicatePCCStopOperator(pathFormulaManager, predAbsManager, solver);
          case "SEPNAA" -> new PredicateNeverAtAbstractionStopOperator(domain);
          default -> throw new AssertionError("Update list of allowed stop operators");
        };
    transfer =
        new PredicateTransferRelation(
            config, logger, direction, formulaManager, pathFormulaManager, blk, predAbsManager);

    stats =
        new PredicateCPAStatistics(
            config,
            logger,
            pCfa,
            domain,
            merge instanceof PredicateMergeOperator predicateMergeOperator
                ? predicateMergeOperator
                : null,
            prec,
            transfer,
            solver,
            pathFormulaManager,
            blk,
            regionManager,
            abstractionManager,
            predAbsManager,
            initialPrecision);
  }

  @Override
  public AbstractDomain getAbstractDomain() {
    return domain;
  }

  @Override
  public PredicateTransferRelation getTransferRelation() {
    return transfer;
  }

  @Override
  public MergeOperator getMergeOperator() {
    return merge;
  }

  @Override
  public StopOperator getStopOperator() {
    return stop;
  }

  public PredicateAbstractionManager getPredicateManager() {
    return predAbsManager;
  }

  public PathFormulaManager getPathFormulaManager() {
    return pathFormulaManager;
  }

  public Solver getSolver() {
    return solver;
  }

  public Configuration getConfiguration() {
    return config;
  }

  LogManager getLogger() {
    return logger;
  }

  public ShutdownNotifier getShutdownNotifier() {
    return shutdownNotifier;
  }

  @Override
  public AbstractState getInitialState(CFANode node, StateSpacePartition pPartition) {
    return PredicateAbstractState.mkAbstractionState(
        pathFormulaManager.makeEmptyPathFormula(),
        predAbsManager.makeTrueAbstractionFormula(null),
        PathCopyingPersistentTreeMap.of());
  }

  @Override
  public Precision getInitialPrecision(CFANode pNode, StateSpacePartition pPartition) {
    return initialPrecision;
  }

  @Override
  public PrecisionAdjustment getPrecisionAdjustment() {
    return prec;
  }

  @Override
  public void collectStatistics(Collection<Statistics> pStatsCollection) {
    pStatsCollection.add(stats);
    invariantsManager.collectStatistics(pStatsCollection);
  }

  @Override
  public void close() {
    solver.close();
  }

  @Override
  public boolean areAbstractSuccessors(
      AbstractState pElement, CFAEdge pCfaEdge, Collection<? extends AbstractState> pSuccessors)
      throws CPATransferException, InterruptedException {
    try {
      return transfer.areAbstractSuccessors(
          pElement, pCfaEdge, pSuccessors, computedPathFormulaePcc);
    } catch (SolverException e) {
      throw new CPATransferException("Solver failed during abstract-successor check", e);
    }
  }

  @Override
  public boolean isCoveredBy(AbstractState pElement, AbstractState pOtherElement)
      throws CPAException, InterruptedException {
    // isLessOrEqual for proof checking; formula based; elements can be trusted (i.e., invariants do
    // not have to be checked)

    PredicateAbstractState e1 = (PredicateAbstractState) pElement;
    PredicateAbstractState e2 = (PredicateAbstractState) pOtherElement;

    if (e1.isAbstractionState() && e2.isAbstractionState()) {
      try {
        return predAbsManager.checkCoverage(
            e1.getAbstractionFormula(),
            pathFormulaManager.makeEmptyPathFormulaWithContextFrom(e1.getPathFormula()),
            e2.getAbstractionFormula());
      } catch (SolverException e) {
        throw new CPAException("Solver Failure", e);
      }
    } else {
      return false;
    }
  }

  /** The initial locations of the blocks of the decomposition that DSS would use for the CFA. */
  private static ImmutableSet<CFANode> dssBlockEntries(Configuration pConfig, CFA pCfa)
      throws InvalidConfigurationException, InterruptedException {
    // The block operator of the decomposition falls back to the options of the predicate analysis,
    // but it cannot depend on the explicit abstraction locations it is about to compute.
    String prefix = "distributedSummaries.decomposition.cpa.predicate.blk.";
    Configuration decompositionConfig =
        Configuration.builder()
            .copyFrom(pConfig)
            .setOption(prefix + "alwaysAndOnlyAtExplicitNodes", "false")
            .setOption(prefix + "alwaysAtExplicitNodes", "false")
            .build();
    BlockGraph blockGraph;
    try {
      blockGraph =
          new DssDecompositionOptions(decompositionConfig, pCfa)
              .getConfiguredDecomposition()
              .decompose(pCfa);
    } catch (IOException e) {
      throw new InvalidConfigurationException(
          "Could not import the decomposition: " + e.getMessage(), e);
    }
    return transformedImmutableSetCopy(blockGraph.getNodes(), BlockNode::getInitialLocation);
  }

  public CFA getCfa() {
    return cfa;
  }

  public AbstractionManager getAbstractionManager() {
    return abstractionManager;
  }

  public PredicateCPAInvariantsManager getInvariantsManager() {
    return invariantsManager;
  }

  public void changeExplicitAbstractionNodes(final ImmutableSet<CFANode> explicitlyAbstractAt) {
    blk.setExplicitAbstractionNodes(explicitlyAbstractAt);
  }
}
