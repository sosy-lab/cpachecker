// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.predicate;

import com.google.common.base.Function;
import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import org.sosy_lab.common.collect.PersistentMap;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.common.time.Timer;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicate;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.cfa.types.Type;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.acsl.AcslState;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.callstack.CallstackStateEqualsWrapper;
import org.sosy_lab.cpachecker.cpa.composite.CompositeState;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.predicates.AbstractionFormula;
import org.sosy_lab.cpachecker.util.predicates.AbstractionPredicate;
import org.sosy_lab.cpachecker.util.predicates.BlockOperator;
import org.sosy_lab.cpachecker.util.predicates.pathformula.LanguageToSmtConverter;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManager;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap;
import org.sosy_lab.cpachecker.util.predicates.pathformula.acsltoformula.AcslPredicateToFormulaVisitor;
import org.sosy_lab.cpachecker.util.predicates.pathformula.ctoformula.Constraints;
import org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.CToFormulaConverterWithPointerAliasing;
import org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.PointerTargetSet;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;
import org.sosy_lab.cpachecker.util.statistics.StatTimer;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.SolverException;

final class PredicatePrecisionAdjustment implements PrecisionAdjustment {

  private final LogManager logger;
  private final BlockOperator blk;
  private final PredicateAbstractionManager formulaManager;
  private final PathFormulaManager pathFormulaManager;
  private final FormulaManagerView fmgr;
  private final MachineModel machineModel;
  private final boolean injectAcslInvariants;

  private final PredicateCPAInvariantsManager invariants;
  private final PredicateProvider predicateProvider;

  // Statistics
  final StatTimer totalPrecTime = new StatTimer("Time for prec operator");
  final Timer computingAbstractionTime = new Timer();
  int numAbstractions = 0;
  int numTargetAbstractions = 0;
  int numAbstractionsFalse = 0;
  final StatInt blockSize = new StatInt(StatKind.AVG, "Avg ABE block size");

  PredicatePrecisionAdjustment(
      LogManager pLogger,
      FormulaManagerView pFmgr,
      PathFormulaManager pPfmgr,
      BlockOperator pBlk,
      PredicateAbstractionManager pPredAbsManager,
      PredicateCPAInvariantsManager pInvariantSupplier,
      PredicateProvider pPredicateProvider,
      MachineModel pModel,
      boolean pInjectAcslInvariants) {
    logger = pLogger;
    fmgr = pFmgr;
    pathFormulaManager = pPfmgr;
    blk = pBlk;
    formulaManager = pPredAbsManager;

    invariants = pInvariantSupplier;
    predicateProvider = pPredicateProvider;
    machineModel = pModel;
    injectAcslInvariants = pInjectAcslInvariants;
  }

  @Override
  public Optional<PrecisionAdjustmentResult> prec(
      AbstractState pElement,
      Precision pPrecision,
      UnmodifiableReachedSet pElements,
      Function<AbstractState, AbstractState> projection,
      AbstractState fullState)
      throws CPAException, InterruptedException {

    totalPrecTime.start();
    try {
      PredicateAbstractState element = (PredicateAbstractState) pElement;
      PredicatePrecision precision = (PredicatePrecision) pPrecision;

      // default number of locations is 1, for concurrent programs we can have multiple locations.
      // if any location wants to abstract, we compute the abstraction
      final Collection<CFANode> locations =
          ImmutableList.copyOf(AbstractStates.extractLocations(fullState));

      if (injectAcslInvariants) {
        // add additional predicates from the AcslState to the precision
        LanguageToSmtConverter<? extends Type> converter = pathFormulaManager.getConverter();
        if (converter instanceof CToFormulaConverterWithPointerAliasing cConverter) {
          PointerTargetSet pts =
              ((PredicateAbstractState) pElement).getPathFormula().getPointerTargetSet();
          AcslPredicateToFormulaVisitor acslToFormula =
              new AcslPredicateToFormulaVisitor(
                  fmgr,
                  SSAMap.emptySSAMap().builder(),
                  cConverter,
                  machineModel,
                  cConverter.createPointerTargetSetBuilder(pts),
                  new Constraints(fmgr.getBooleanFormulaManager()));
          PredicatePrecision newPrecision =
              addAcslInvariants(precision, fullState, locations, acslToFormula);

          if (!precision.equals(newPrecision)) {
            precision = newPrecision;
          }
        }
      }

      for (CFANode location : locations) {
        if (shouldComputeAbstraction(fullState, location, element)) {
          return computeAbstraction(element, precision, locations, fullState);
        }
      }

      return Optional.of(
          new PrecisionAdjustmentResult(
              element, precision, PrecisionAdjustmentResult.Action.CONTINUE));

    } catch (SolverException e) {
      throw new CPAException("Solver Failure: " + e.getMessage(), e);
    } finally {
      totalPrecTime.stop();
    }
  }

  private boolean shouldComputeAbstraction(
      AbstractState fullState, CFANode location, PredicateAbstractState predicateState) {
    if (predicateState.isAbstractionState()) {
      return false;
    }
    if (blk.isBlockEnd(location, predicateState.getPathFormula().getLength())) {
      return true;
    }
    if (AbstractStates.isTargetState(fullState)) {
      numTargetAbstractions++;
      return true;
    }
    return false;
  }

  /** Compute an abstraction. */
  private Optional<PrecisionAdjustmentResult> computeAbstraction(
      PredicateAbstractState element,
      PredicatePrecision precision,
      Collection<CFANode> pLocations,
      AbstractState fullState)
      throws SolverException, CPAException, InterruptedException {

    AbstractionFormula abstractionFormula = element.getAbstractionFormula();
    PersistentMap<CFANode, Integer> abstractionLocations = element.getAbstractionLocationsOnPath();
    PathFormula pathFormula = element.getPathFormula();
    Optional<CallstackStateEqualsWrapper> callstackWrapper =
        AbstractStates.extractOptionalCallstackWraper(fullState);

    numAbstractions++;
    logger.log(Level.FINEST, "Computing abstraction at node", pLocations, "in path.");

    blockSize.setNextValue(pathFormula.getLength());

    // update/get invariants and add them, the need to be instantiated
    // (we do only update global invariants (computed by a parallelalgorithm) here
    // as everything else can only be computed during refinement)
    invariants.updateGlobalInvariants();

    final List<BooleanFormula> invariantFormulas = new ArrayList<>();
    for (CFANode loc : pLocations) {
      if (invariants.appendToPathFormula()) {
        BooleanFormula invariant =
            fmgr.instantiate(
                invariants.getInvariantFor(
                    loc, callstackWrapper, fmgr, pathFormulaManager, pathFormula),
                pathFormula.getSsa());
        invariantFormulas.add(invariant);
      }
    }
    final BooleanFormula invariant = fmgr.getBooleanFormulaManager().and(invariantFormulas);

    // we don't want to add trivially true invariants
    if (!fmgr.getBooleanFormulaManager().isTrue(invariant)) {
      pathFormula = pathFormulaManager.makeAnd(pathFormula, invariant);
    }

    // get additional predicates
    Set<AbstractionPredicate> additionalPredicates = predicateProvider.getPredicates(fullState);

    AbstractionFormula newAbstractionFormula = null;

    // compute new abstraction
    computingAbstractionTime.start();
    try {
      for (CFANode loc : pLocations) {
        Integer newLocInstance = abstractionLocations.getOrDefault(loc, 0) + 1;
        additionalPredicates.addAll(precision.getPredicates(loc, newLocInstance));
        // update abstraction locations map
        abstractionLocations = abstractionLocations.putAndCopy(loc, newLocInstance);
      }

      // compute a new abstraction with a precision based on `preds`
      newAbstractionFormula =
          formulaManager.buildAbstraction(
              pLocations, callstackWrapper, abstractionFormula, pathFormula, additionalPredicates);
    } finally {
      computingAbstractionTime.stop();
    }

    // if the abstraction is false, return bottom (represented by empty set)
    if (newAbstractionFormula.isFalse()) {
      numAbstractionsFalse++;
      logger.log(Level.FINEST, "Abstraction is false, node is not reachable");
      return Optional.empty();
    }

    // create new empty path formula
    PathFormula newPathFormula =
        pathFormulaManager.makeEmptyPathFormulaWithContextFrom(pathFormula);

    // initialize path formula with current invariants
    // we don't want to add trivially true invariants
    if (!fmgr.getBooleanFormulaManager().isTrue(invariant)) {
      newPathFormula = pathFormulaManager.makeAnd(newPathFormula, invariant);
    }

    PredicateAbstractState state =
        PredicateAbstractState.mkAbstractionState(
            newPathFormula,
            newAbstractionFormula,
            abstractionLocations,
            element.getPreviousAbstractionState());
    return Optional.of(
        new PrecisionAdjustmentResult(state, precision, PrecisionAdjustmentResult.Action.CONTINUE));
  }

  /** Add ACSL invariants from the AcslState (Acsl CPA) as local predicates to the precision */
  private PredicatePrecision addAcslInvariants(
      PredicatePrecision pPrecision,
      AbstractState fullState,
      Collection<CFANode> pLocations,
      AcslPredicateToFormulaVisitor acslToFormula) {

    if (!((fullState instanceof ARGState as)
        && (as.getWrappedState() instanceof CompositeState cs))) {
      // we don't have a composite state, so there cannot be an AcslState
      return pPrecision;
    }

    List<Map.Entry<CFANode, AbstractionPredicate>> newPreds = new ArrayList<>();

    for (AbstractState wrapped : cs.getWrappedStates()) {
      if (wrapped instanceof AcslState acslState) {
        for (CFANode loc : pLocations) {

          AcslPredicate acslPred =
              acslState.getAcslPredicate(loc, FileLocation.DUMMY); // TODO is dummy a good idea?
          if (acslPred == null) {
            continue;
          }
          BooleanFormula invariant = acslPred.accept(acslToFormula);

          if (fmgr.getBooleanFormulaManager().isTrue(invariant)) {
            // needed so we can safely call getPredicateFor below
            continue;
          }
          AbstractionPredicate predicate = formulaManager.getPredicateFor(invariant);

          // Do not add predicates that already exist
          if (!pPrecision.getLocalPredicates().get(loc).contains(predicate)) {
            newPreds.add(Map.entry(loc, predicate));
            logger.log(
                Level.INFO,
                "Adding ACSL predicate to the precision in prec!"); // TODO lower log level later
          }
        }
      }
    }

    return pPrecision.addLocalPredicates(newPreds);
  }
}
