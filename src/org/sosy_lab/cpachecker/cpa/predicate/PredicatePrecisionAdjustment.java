// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.predicate;

import static com.google.common.base.Preconditions.checkArgument;
import static org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractState.getPredicateState;

import com.google.common.base.Function;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import org.sosy_lab.common.collect.PersistentMap;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.common.time.Timer;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.callstack.CallstackStateEqualsWrapper;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.predicates.AbstractionFormula;
import org.sosy_lab.cpachecker.util.predicates.AbstractionPredicate;
import org.sosy_lab.cpachecker.util.predicates.BlockOperator;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManager;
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
      PredicateProvider pPredicateProvider) {
    logger = pLogger;
    fmgr = pFmgr;
    pathFormulaManager = pPfmgr;
    blk = pBlk;
    formulaManager = pPredAbsManager;

    invariants = pInvariantSupplier;
    predicateProvider = pPredicateProvider;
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

      // default number of locations is 1, for concurrent programs we can have multiple locations.
      // if any location wants to abstract, we compute the abstraction
      final Collection<CFANode> locations =
          ImmutableList.copyOf(AbstractStates.extractLocations(fullState));
      for (CFANode location : locations) {
        if (shouldComputeAbstraction(fullState, location, element)) {
          PredicatePrecision precision = (PredicatePrecision) pPrecision;
          return computeAbstraction(element, precision, locations, fullState);
        }
      }

      return Optional.of(
          new PrecisionAdjustmentResult(
              element, pPrecision, PrecisionAdjustmentResult.Action.CONTINUE));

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
    AbstractionControllingState controllingState =
        AbstractStates.extractStateByType(fullState, AbstractionControllingState.class);
    Optional<Boolean> decision =
        controllingState == null ? Optional.empty() : controllingState.shouldComputeAbstraction();
    if (decision.orElseGet(
        () -> blk.isBlockEnd(location, predicateState.getPathFormula().getLength()))) {
      return true;
    }
    if (AbstractStates.isTargetState(fullState)) {
      numTargetAbstractions++;
      return true;
    }
    return false;
  }

  /**
   * The path formulas of the ARG ancestors at the given locations inside the current block, i.e.,
   * since the last abstraction.
   */
  private static List<PathFormula> earlierVisitsInBlock(
      AbstractState fullState, Collection<CFANode> pLocations) {
    ARGState argState = AbstractStates.extractStateByType(fullState, ARGState.class);
    if (argState == null) {
      return ImmutableList.of();
    }
    ImmutableList.Builder<PathFormula> visits = ImmutableList.builder();
    Set<ARGState> seen = new HashSet<>();
    Deque<ARGState> waitlist = new ArrayDeque<>(argState.getParents());
    while (!waitlist.isEmpty()) {
      ARGState ancestor = waitlist.pop();
      PredicateAbstractState predicateState = getPredicateState(ancestor);
      if (!seen.add(ancestor) || predicateState.isAbstractionState()) {
        continue;
      }
      if (pLocations.containsAll(ImmutableList.copyOf(AbstractStates.extractLocations(ancestor)))) {
        visits.add(predicateState.getPathFormula());
      }
      waitlist.addAll(ancestor.getParents());
    }
    return visits.build();
  }

  /**
   * The given abstraction state with an abstraction that also contains the given earlier states at
   * its location. The block formula stays, so that a refinement sees only the path to the
   * abstraction state. Each earlier state is abstracted with the predicates of the abstraction
   * state: in the current block only on the paths that continue to the abstraction state, in an
   * earlier block from the start of that block.
   */
  PredicateAbstractState joinVisits(
      List<PredicateAbstractState> pEarlierStates,
      PredicateAbstractState pAbstractionState,
      PredicatePrecision pPrecision,
      CFANode pLocation)
      throws CPAException, InterruptedException {
    checkArgument(pAbstractionState.isAbstractionState(), "Only an abstraction can join visits");
    AbstractionFormula abstraction = pAbstractionState.getAbstractionFormula();
    if (abstraction.isTrue()) {
      return pAbstractionState;
    }
    PathFormula blockFormula = abstraction.getBlockFormula();
    AbstractionFormula blockStart =
        pAbstractionState.getPreviousAbstractionState().getAbstractionFormula();
    ImmutableSet<AbstractionPredicate> predicates =
        pPrecision.getPredicates(
            pLocation, pAbstractionState.getAbstractionLocationsOnPath().get(pLocation));
    List<AbstractionFormula> abstractions = new ArrayList<>();
    abstractions.add(abstraction);
    computingAbstractionTime.start();
    try {
      for (PredicateAbstractState earlierState : pEarlierStates) {
        PathFormula pathFormula = earlierState.getPathFormula();
        if (earlierState.getAbstractionFormula().equals(blockStart)) {
          pathFormula =
              blockFormula.withContext(pathFormula.getSsa(), pathFormula.getPointerTargetSet());
        }
        abstractions.add(
            formulaManager.buildAbstraction(
                ImmutableList.of(pLocation),
                Optional.empty(),
                earlierState.getAbstractionFormula(),
                pathFormula,
                predicates));
      }
    } catch (SolverException e) {
      throw new CPAException("Solver Failure: " + e.getMessage(), e);
    } finally {
      computingAbstractionTime.stop();
    }
    return PredicateAbstractState.mkAbstractionState(
        pAbstractionState.getPathFormula(),
        formulaManager.makeOrOfRegions(abstractions, blockFormula),
        pAbstractionState.getAbstractionLocationsOnPath(),
        pAbstractionState.getPreviousAbstractionState());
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
    AbstractionControllingState controllingState =
        AbstractStates.extractStateByType(fullState, AbstractionControllingState.class);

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

      if (controllingState != null
          && controllingState.mustCoverEveryVisit()
          && !additionalPredicates.isEmpty()) {
        List<AbstractionFormula> abstractions = new ArrayList<>();
        abstractions.add(newAbstractionFormula);
        for (PathFormula visit : earlierVisitsInBlock(fullState, pLocations)) {
          abstractions.add(
              formulaManager.buildAbstraction(
                  pLocations,
                  callstackWrapper,
                  abstractionFormula,
                  pathFormula.withContext(visit.getSsa(), visit.getPointerTargetSet()),
                  additionalPredicates));
        }
        newAbstractionFormula = formulaManager.makeOrOfRegions(abstractions, pathFormula);
      }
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
}
