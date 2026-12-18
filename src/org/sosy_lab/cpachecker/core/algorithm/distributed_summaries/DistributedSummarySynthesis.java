// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2021 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries;

import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import org.sosy_lab.common.JSON;
import org.sosy_lab.common.ShutdownManager;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.algorithm.Algorithm;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.block_analysis.DssBlockAnalysisType;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.DssBlockDecomposition;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.DssDecompositionOptions;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.DssDecompositionOptions.DecompositionType;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraph;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraphModification;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraphModification.Modification;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors.DssExecutor;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors.DssExecutor.StatusAndResult;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors.MultithreadingDssExecutor;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors.SequentialDssExecutor;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors.SingleWorkerDssExecutor;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.witness.DssWitnessArgStateCollector;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.witness.DssWitnessExporter;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssAnalysisOptions;
import org.sosy_lab.cpachecker.core.defaults.DummyTargetState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.interfaces.StatisticsProvider;
import org.sosy_lab.cpachecker.core.reachedset.ReachedSet;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.automaton.TargetLocationProviderImpl;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * Main class for Distributed Summary Synthesis (DSS).
 *
 * <p>DSS partitions the program into blocks and distributes verification across multiple workers
 * that communicate via message passing. The analysis follows these phases:
 *
 * <h2>1. Decomposition</h2>
 *
 * <p>The CFA is partitioned into blocks using some {@link DssBlockDecomposition}. The resulting
 * {@link BlockGraph} and the underlying CFA are then instrumented with {@link
 * BlockGraphModification} to ensure clean block boundaries.
 *
 * <h2>2. Worker Creation</h2>
 *
 * Workers are spawned for all blocks resulting from the decomposition. Special workers like the
 * {@link org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssVisualizationWorker
 * visualization worker} are created in debug mode to get an overview of all messages. The {@link
 * org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssObserverWorker observer
 * worker} is used to collect statistics.
 *
 * <h2>3. Execution and Coordination</h2>
 *
 * <p>After worker creation, DistributedSummarySynthesis coordinates the analysis execution based on
 * the configured executor. However, they all have common steps:
 *
 * <ul>
 *   <li>Execute one of three {@link DssExecutor executors} to either run DSS, a single block
 *       analysis, or DSS but every worker is scheduled after the other in deterministic order
 *   <li>Delegating the interpretation of messages to conclude a final verdict to observers.
 *   <li>Processes the final result by updating the {@link ReachedSet}:
 *       <ul>
 *         <li>For UNSAFE results: Adds a {@link DummyTargetState} to indicate property violation
 *         <li>For SAFE results: Clears the reached set to indicate successful verification
 *       </ul>
 * </ul>
 *
 * There are two execution strategies implemented in DSS:
 *
 * <ul>
 *   <li><strong>Block Graph Export Only:</strong> When {@link
 *       DssDecompositionOptions#generateBlockGraphOnly()} is enabled, the analysis stops after
 *       decomposition and exports the block graph to JSON format
 *   <li><strong>Incremental Analysis:</strong> You can provide one of three executors to run
 *       different strategies.
 * </ul>
 */
@Options(prefix = "distributedSummaries")
public class DistributedSummarySynthesis implements Algorithm, StatisticsProvider {

  private final Configuration configuration;
  private final LogManager logger;
  private final CFA initialCFA;
  private final ShutdownManager shutdownManager;
  private final DistributedSummarySynthesisStatistics dssStats;
  private final DssExecutor executor;
  private final DssDecompositionOptions decompositionOptions;
  private final boolean iterateLoopBlocks;
  private final Specification spec;

  private final DssWitnessExporter witnessExporter;

  @Option(description = "Decomposition type to use for the block analysis.", secure = true)
  private ExecutorType executorType = ExecutorType.DSS;

  @Option(
      description =
          "Report UNKNOWN instead of FALSE if the analysis that replays the violation path for the"
              + " violation witness does not reach a property violation.",
      secure = true)
  private boolean requireConfirmedViolation = true;

  private enum ExecutorType {
    DSS,
    SINGLE_WORKER,
    SEQUENTIAL
  }

  // Cache is static because it is shared between different instances of
  // DistributedSummarySynthesis: node ids in the messages between blocks only match if all
  // instances use the same instrumented copy of the CFA.
  private static final Map<CFA, Modification> modifiedBlockGraphCache = new HashMap<>();

  public DistributedSummarySynthesis(
      Configuration pConfig,
      LogManager pLogger,
      CFA pInitialCFA,
      ShutdownManager pShutdownManager,
      Specification pSpecification,
      ConfigurableProgramAnalysis pViolationCPA)
      throws InvalidConfigurationException {
    configuration = pConfig;
    configuration.inject(this);

    decompositionOptions = new DssDecompositionOptions(configuration, pInitialCFA);
    iterateLoopBlocks = new DssAnalysisOptions(configuration).iterateLoopBlocks();
    if (new DssAnalysisOptions(configuration).getBlockAnalysisType()
            == DssBlockAnalysisType.PARTIAL_REPLACE
        && decompositionOptions.getDecompositionType()
            != DecompositionType.INLINING_DECOMPOSITION) {
      // PARTIAL_REPLACE ignores program points, which is only correct if every block has exactly
      // one entry and one exit context, i.e., with the inlining decomposition
      throw new InvalidConfigurationException(
          "distributedSummaries.blockAnalysisType=PARTIAL_REPLACE requires"
              + " distributedSummaries.decomposition.decompositionType=INLINING_DECOMPOSITION");
    }
    dssStats = new DistributedSummarySynthesisStatistics(configuration);

    logger = pLogger;
    DssAnalysisOptions analysisOptions = new DssAnalysisOptions(configuration);
    if (analysisOptions.isDebugModeEnabled() && analysisOptions.compressMessages()) {
      // contrib/worker-visualization reads the message logs of debug mode, but cannot decode them.
      logger.log(
          Level.WARNING,
          "Debug mode writes dictionary-encoded messages, which the worker visualization cannot"
              + " display. Set distributedSummaries.compressMessages=false to inspect them.");
    }
    initialCFA = pInitialCFA;
    shutdownManager = pShutdownManager;
    executor = getExecutor(pSpecification);
    spec = pSpecification;

    witnessExporter =
        new DssWitnessExporter(
            pViolationCPA, logger, configuration, shutdownManager, pSpecification);
  }

  private DssExecutor getExecutor(Specification specification)
      throws InvalidConfigurationException {
    return switch (executorType) {
      case DSS -> new MultithreadingDssExecutor(configuration, specification, shutdownManager);
      case SINGLE_WORKER ->
          new SingleWorkerDssExecutor(configuration, specification, shutdownManager);
      case SEQUENTIAL -> new SequentialDssExecutor(configuration, specification, shutdownManager);
    };
  }

  private BlockGraph decompose(DssBlockDecomposition decomposer) throws InterruptedException {
    dssStats.getDecompositionTimer().start();
    BlockGraph blockGraph = decomposer.decompose(initialCFA);
    dssStats.getDecompositionTimer().stop();
    blockGraph.checkConsistency(shutdownManager.getNotifier());
    return blockGraph;
  }

  private ImmutableSet<CFANode> findTargetLocations() {
    return new TargetLocationProviderImpl(shutdownManager.getNotifier(), logger, initialCFA)
        .tryGetAutomatonTargetLocations(initialCFA.getMainFunction(), spec);
  }

  private void logTargetBlocks(BlockGraph pBlockGraph, ImmutableSet<CFANode> pTargetLocations) {
    long targetBlocks =
        pBlockGraph.getNodes().stream().filter(b -> b.containsTarget(pTargetLocations)).count();
    logger.logf(
        Level.INFO,
        "%d of %d blocks contain one of %d target locations.",
        targetBlocks,
        pBlockGraph.getNodes().size(),
        pTargetLocations.size());
  }

  private Modification modifyBlockGraph(BlockGraph blockGraph) {
    dssStats.getInstrumentationTimer().start();
    Modification modification =
        BlockGraphModification.instrumentCFA(initialCFA, blockGraph, configuration, logger);

    dssStats.getInstrumentationTimer().stop();
    ImmutableSet<CFANode> abstractionDeadEnds = modification.metadata().unableToAbstract();
    dssStats.getNumberWorkersWithoutAbstraction().setNextValue(abstractionDeadEnds.size());
    if (!abstractionDeadEnds.isEmpty() && !decompositionOptions.allowMissingAbstractionNodes()) {
      if (blockGraph
          .getRoot()
          .getViolationConditionLocation()
          .equals(blockGraph.getRoot().getFinalLocation())) {
        throw new AssertionError(
            "Direct successors of the root node are required to have an abstraction"
                + " location.");
      }
    }
    if (!abstractionDeadEnds.isEmpty()) {
      logger.logf(Level.INFO, "Abstraction is not possible at: %s", abstractionDeadEnds);
    }
    for (BlockNode node : modification.blockGraph().getNodes()) {
      dssStats.getAverageNumberOfEdges().setNextValue(node.getEdges().size());
    }
    dssStats.getNumberWorkers().setNextValue(blockGraph.getNodes().size());
    return modification;
  }

  private AlgorithmStatus interpretResult(
      StatusAndResult statusAndResult, ReachedSet reachedSet, Modification pModification)
      throws CPAException, InterruptedException, InvalidConfigurationException {

    boolean violationReplayed =
        witnessExporter.export(statusAndResult.result(), reachedSet, pModification);

    if (!violationReplayed && requireConfirmedViolation) {
      // The reached set still contains a dummy target state, so an imprecise status makes
      // CPAchecker report UNKNOWN instead of FALSE.
      logger.log(
          Level.WARNING,
          "Reporting UNKNOWN because the violation found by the block analysis could not be"
              + " confirmed by the violation witness check.");
      return statusAndResult.status().withPrecise(false);
    }
    return statusAndResult.status();
  }

  @Override
  public AlgorithmStatus run(ReachedSet reachedSet) throws CPAException, InterruptedException {
    logger.log(Level.INFO, "Starting block analysis...");
    try {
      // create blockGraph and reduce to relevant parts

      BlockGraph blockGraph;
      if (decompositionOptions.generateBlockGraphOnly()) {
        blockGraph = decompose(decompositionOptions.getConfiguredDecomposition());
        ImmutableSet<CFANode> targetLocations = findTargetLocations();
        logTargetBlocks(blockGraph, targetLocations);
        JSON.writeJSONString(
            blockGraph.getExportData(initialCFA, targetLocations),
            decompositionOptions.getBlockCFAFile());
        logger.logf(
            Level.INFO, "Block graph exported to %s.", decompositionOptions.getBlockCFAFile());
        return AlgorithmStatus.NO_PROPERTY_CHECKED;
      }
      Modification modification;
      synchronized (modifiedBlockGraphCache) {
        if (modifiedBlockGraphCache.containsKey(initialCFA)) {
          logger.logf(Level.INFO, "Using cached modified block graph.");
          modification = modifiedBlockGraphCache.get(initialCFA);
        } else {
          blockGraph = decompose(decompositionOptions.getConfiguredDecomposition());
          modification = modifyBlockGraph(blockGraph);
          if (iterateLoopBlocks) {
            modification =
                new Modification(
                    modification.cfa(),
                    modification.blockGraph().withLoopBlocksIteratedInternally(),
                    modification.metadata());
          }
          modifiedBlockGraphCache.put(initialCFA, modification);
        }
      }
      CFA cfa = modification.cfa();
      blockGraph = modification.blockGraph();
      logger.logf(
          Level.INFO,
          "Decomposed CFA in %d blocks using the %s.",
          blockGraph.getNodes().size(),
          decompositionOptions.getDecompositionType());

      DssWitnessArgStateCollector stateCollector =
          new DssWitnessArgStateCollector(
              new DssAnalysisOptions(configuration),
              blockGraph,
              modification,
              spec,
              dssStats.getAllWorkerStatistics());

      return interpretResult(
          executor.execute(cfa, blockGraph, stateCollector, dssStats.getAllWorkerStatistics()),
          reachedSet,
          modification);
    } catch (InvalidConfigurationException | IOException | SolverException e) {
      logger.logException(Level.SEVERE, e, "Block analysis stopped unexpectedly.");
      throw new CPAException("Component Analysis run into an error.", e);
    } finally {
      logger.log(Level.INFO, "Block analysis finished.");
    }
  }

  @Override
  public void collectStatistics(Collection<Statistics> statsCollection) {
    statsCollection.add(dssStats);
  }
}
