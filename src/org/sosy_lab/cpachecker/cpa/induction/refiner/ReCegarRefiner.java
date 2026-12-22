// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction.refiner;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.FluentIterable.from;
import static org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractState.getPredicateState;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMultiset;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.SetMultimap;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.counterexample.CounterexampleInfo;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Refiner;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.interfaces.StatisticsProvider;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGBasedRefiner;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.arg.ARGUtils;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionState;
import org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractionManager;
import org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractionRefinementStrategy;
import org.sosy_lab.cpachecker.cpa.predicate.PredicateCPARefinerFactory;
import org.sosy_lab.cpachecker.cpa.predicate.PredicatePrecision;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.exceptions.RefinementFailedException;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.LoopStructure;
import org.sosy_lab.cpachecker.util.LoopStructure.Loop;
import org.sosy_lab.cpachecker.util.graph.SccFinder;
import org.sosy_lab.cpachecker.util.graph.StronglyConnectedComponent;
import org.sosy_lab.cpachecker.util.predicates.AbstractionManager;
import org.sosy_lab.cpachecker.util.predicates.AbstractionPredicate;
import org.sosy_lab.cpachecker.util.predicates.regions.Region;
import org.sosy_lab.cpachecker.util.predicates.regions.RegionManager;
import org.sosy_lab.cpachecker.util.predicates.regions.RegionManager.IfThenElseParts;
import org.sosy_lab.cpachecker.util.predicates.smt.Solver;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * The refiner of ReCEGAR. It refines one counterexample like native predicate analysis, and then
 * decides per loop head with the heuristic of the paper: if the predicates mostly hold at single
 * visits, the abstractions move further apart; if almost no abstraction closes its loop, or if the
 * interpolation learned nothing, an induction step takes over. Predicates that occur in no
 * abstraction are dropped.
 *
 * <p>The refiner prefers targets whose paths contain no induction start. Targets in induction steps
 * pass the queries of k-induction first, so that spurious induction steps cannot hide a real
 * counterexample of the base case. Options let the refiner check counterexamples without
 * abstraction as BMC does, make spurious induction steps longer as k-induction does instead of
 * interpolating them, and only refine where the predicates describe single visits.
 */
@Options(prefix = "cpa.induction.refinement.recegar")
public final class ReCegarRefiner extends InductionRefiner {

  @Option(
      secure = true,
      description =
          "check the targets whose paths contain no abstraction at a loop head with one SAT query,"
              + " as BMC does, and remove the unreachable ones without interpolation")
  private boolean checkConcreteTargetsAsBmc = false;

  @Option(
      secure = true,
      description =
          "refine a spurious target of an induction step by interpolation. Otherwise, the"
              + " induction step gets longer, as in k-induction.")
  private boolean interpolateInductionSteps = true;

  @Option(
      secure = true,
      description =
          "raise k at a loop head whose predicates mostly describe single visits, which moves its"
              + " abstractions apart. Otherwise, the refinement only adds the predicates.")
  private boolean moveApartForSingleVisits = true;

  private final ReCegarStrategy strategy;
  private final ARGBasedRefiner predicateRefiner;
  private final AbstractionManager abstractionManager;
  private final LoopStructure loopStructure;

  /** The predicates that were dropped at a loop head once, and stay if they are learned again. */
  private final SetMultimap<CFANode, AbstractionPredicate> droppedBefore = HashMultimap.create();

  private final StatCounter checkedConcreteTargets =
      new StatCounter("Concrete targets checked as BMC");
  private final StatCounter unreachableConcreteTargets = new StatCounter("unreachable");
  private final StatCounter interpolatedBaseCaseTargets =
      new StatCounter("Base-case targets checked with interpolation");
  private final StatCounter interpolatedStepTargets =
      new StatCounter("Induction-step targets checked with interpolation");
  private final StatCounter checkedStepTargets =
      new StatCounter("Induction-step targets checked as in k-induction");
  private final StatCounter removedInductionStarts =
      new StatCounter("Induction starts removed by bounding assertions");
  private final StatCounter unreachableStepTargets =
      new StatCounter("Induction-step targets unreachable from the region");
  private final StatCounter refinementsWithoutPredicates =
      new StatCounter("Refinements that learned no predicate");
  private final StatCounter pathsToOtherCallers = new StatCounter("path returns to another caller");
  private final StatCounter failedPredicateRefinements =
      new StatCounter("predicate refinement failed");
  private final StatCounter spuriousStepTargets =
      new StatCounter("induction step failed without counterexample");
  private final StatCounter raisedK = new StatCounter("Loop heads with a larger k");
  private final StatCounter raisedKWithoutLearning = new StatCounter("after learning nothing");
  private final StatCounter raisedKForSingleVisits =
      new StatCounter("for predicates about single visits");
  private final StatCounter raisedKForOpenLoops =
      new StatCounter("for induction as no abstraction closes its loop");
  private final StatCounter startedInductions = new StatCounter("Loop heads that start induction");
  private final StatCounter droppedPredicates = new StatCounter("Dropped predicates");

  private ReCegarRefiner(
      ConfigurableProgramAnalysis pCpa, LogManager pLogger, Configuration pConfig)
      throws InvalidConfigurationException {
    super(pCpa, pLogger, pConfig);
    pConfig.inject(this);
    abstractionManager = predicateCpa.getAbstractionManager();
    loopStructure = predicateCpa.getCfa().getLoopStructure().orElseThrow();
    strategy = new ReCegarStrategy(pConfig, pLogger, predicateCpa.getPredicateManager(), solver);
    predicateRefiner = new PredicateCPARefinerFactory(pCpa).create(strategy);
  }

  public static Refiner create(ConfigurableProgramAnalysis pCpa, LogManager pLogger)
      throws InvalidConfigurationException {
    return new ReCegarRefiner(pCpa, pLogger, configurationOf(pCpa, ReCegarRefiner.class));
  }

  private static boolean hasInductionStart(ARGState pState) {
    return from(abstractionChain(pState)).anyMatch(s -> inductionStateOf(s).isInductionStart());
  }

  @Override
  protected Optional<ARGState> refine(
      ARGReachedSet pReached, List<ARGState> pTargets, List<ARGState> pCutOffs)
      throws CPAException, InterruptedException, SolverException {
    if (!pCutOffs.isEmpty()) {
      throw new CPAException("ReCEGAR needs a precision that describes all abstractions");
    }
    List<ARGState> targets = pTargets;
    if (checkConcreteTargetsAsBmc) {
      // without an abstraction on the path, an interpolant could only rule out this path
      List<ARGState> concreteTargets =
          from(targets).filter(t -> firstLoopHeadAbstraction(t).isEmpty()).toList();
      if (!concreteTargets.isEmpty()) {
        checkedConcreteTargets.add(concreteTargets.size());
        Optional<ARGState> counterexample = findFeasibleTarget(concreteTargets);
        if (counterexample.isPresent()) {
          return counterexample;
        }
        unreachableConcreteTargets.add(concreteTargets.size());
        removeConcreteTargets(pReached, concreteTargets);
        targets = from(targets).filter(t -> !t.isDestroyed()).toList();
      }
    }
    Optional<ARGState> baseCaseTarget =
        from(targets).firstMatch(t -> !hasInductionStart(t)).toJavaUtil();
    if (baseCaseTarget.isPresent()) {
      interpolatedBaseCaseTargets.inc();
      return refinePath(pReached, baseCaseTarget.orElseThrow());
    }

    // Only induction steps are left, which are checked as k-induction does before a refinement.
    // The bounding assertion holds only after a concrete path, since an abstraction on the path
    // hides the paths that its coverage folds.
    ImmutableSet<ARGState> inductionStarts =
        from(targets)
            .transform(t ->
                from(abstractionChain(t))
                    .firstMatch(s -> inductionStateOf(s).isInductionStart())
                    .get())
            .filter(s -> firstLoopHeadAbstraction(s).orElseThrow() == s)
            .toSet();
    if (!inductionStarts.isEmpty() && removeIfNoneReachable(pReached, inductionStarts)) {
      removedInductionStarts.add(inductionStarts.size());
      return Optional.empty();
    }
    for (ARGState target : targets) {
      if (!target.isDestroyed() && !solver.isUnsat(lastBlockFromRegion(target))) {
        if (interpolateInductionSteps) {
          interpolatedStepTargets.inc();
          return refinePath(pReached, target);
        }
        // as k-induction: a counterexample if the path is feasible, otherwise a longer step
        checkedStepTargets.inc();
        Optional<ARGState> counterexample = findFeasibleTarget(ImmutableList.of(target));
        if (counterexample.isEmpty()) {
          spuriousStepTargets.inc();
          strategy.refineWithoutPredicates(pReached, target);
        }
        return counterexample;
      }
    }
    unreachableStepTargets.add(from(targets).filter(t -> !t.isDestroyed()).size());
    removeUnreachable(pReached, targets);
    return Optional.empty();
  }

  /**
   * Remove the given unreachable targets. Their parents get the predicate false at the location of
   * the target, as from the interpolants of predicate analysis, so that a parent that the
   * exploration expands again does not reach the target again.
   */
  private void removeConcreteTargets(ARGReachedSet pReached, List<ARGState> pTargets)
      throws InterruptedException {
    ImmutableSetMultimap.Builder<ARGState, CFANode> parentsBuilder = ImmutableSetMultimap.builder();
    for (ARGState target : pTargets) {
      for (ARGState parent : target.getParents()) {
        parentsBuilder.put(parent, AbstractStates.extractLocation(target));
      }
    }
    ImmutableSetMultimap<ARGState, CFANode> parents = parentsBuilder.build();
    removeUnreachable(pReached, pTargets);
    AbstractionPredicate falsePredicate = abstractionManager.makeFalsePredicate();
    for (Map.Entry<ARGState, Collection<CFANode>> entry : parents.asMap().entrySet()) {
      ARGState parent = entry.getKey();
      if (!parent.isDestroyed()) {
        pReached.updatePrecisionForState(
            parent,
            predicatePrecisionOf(pReached, parent)
                .addLocalPredicates(
                    from(entry.getValue()).transform(l -> Map.entry(l, falsePredicate))),
            PREDICATE_PRECISION);
      }
    }
  }

  /** Refine the path to the given target as predicate analysis does, followed by the heuristic. */
  private Optional<ARGState> refinePath(ARGReachedSet pReached, ARGState pTarget)
      throws CPAException, InterruptedException {
    if (!isRealPath(pTarget)) {
      // a path formula that returns to another caller than the one of the call
      pathsToOtherCallers.inc();
      strategy.refineWithoutPredicates(pReached, pTarget);
      return Optional.empty();
    }
    CounterexampleInfo counterexample;
    try {
      counterexample =
          predicateRefiner.performRefinementForPath(pReached, ARGUtils.getOnePathTo(pTarget));
    } catch (RefinementFailedException e) {
      // the interpolation failed or learned nothing, so only the induction can make progress
      logger.logDebugException(e, "Predicate refinement failed");
      failedPredicateRefinements.inc();
      strategy.refineWithoutPredicates(pReached, pTarget);
      return Optional.empty();
    }
    if (counterexample.isSpurious()) {
      return Optional.empty();
    }
    pTarget.addCounterexampleInformation(counterexample);
    return Optional.of(pTarget);
  }

  /**
   * The refinement strategy of native predicate analysis, whose update of the ARG applies the
   * heuristic of ReCEGAR to the new precision.
   */
  private final class ReCegarStrategy extends PredicateAbstractionRefinementStrategy {

    /** The abstraction states of the path that is refined. */
    private @Nullable List<ARGState> trace = null;

    /** The predicates of the interpolants of that path. */
    private PredicatePrecision interpolantPredicates = PredicatePrecision.empty();

    private ReCegarStrategy(
        Configuration pConfig,
        LogManager pLogger,
        PredicateAbstractionManager pPredicateManager,
        Solver pSolver)
        throws InvalidConfigurationException {
      super(pConfig, pLogger, pPredicateManager, pSolver);
    }

    @Override
    public boolean performRefinement(
        ARGReachedSet pReached,
        List<ARGState> pTrace,
        List<BooleanFormula> pInterpolants,
        boolean pRepeatedCounterexample)
        throws CPAException, InterruptedException {
      trace = pTrace;
      try {
        return super.performRefinement(pReached, pTrace, pInterpolants, pRepeatedCounterexample);
      } finally {
        trace = null;
      }
    }

    @Override
    protected PredicatePrecision addPredicatesToPrecision(PredicatePrecision pBasePrecision) {
      interpolantPredicates = super.addPredicatesToPrecision(PredicatePrecision.empty());
      return super.addPredicatesToPrecision(pBasePrecision);
    }

    @Override
    protected AbstractState getRefinedTargetState(
        UnmodifiableReachedSet pReached, List<ARGState> pTrace) {
      return pTrace.getLast();
    }

    @Override
    protected void updateARG(
        PredicatePrecision pNewPrecision, ARGState pRefinementRoot, ARGReachedSet pReached)
        throws InterruptedException {
      List<ARGState> path = checkNotNull(trace);
      ARGState target = path.getLast();
      applyHeuristic(
          pReached,
          target,
          pRefinementRoot,
          predicatePrecisionOf(pReached, target),
          pNewPrecision,
          interpolantPredicates,
          learnedPredicate(pReached, path));
    }

    /**
     * Whether an abstraction of the path gets a predicate of the interpolants that it was not
     * computed with. The abstractions above the refinement root of an earlier refinement keep their
     * older precision.
     */
    private boolean learnedPredicate(ARGReachedSet pReached, List<ARGState> pPath) {
      for (ARGState state : pPath.subList(0, pPath.size() - 1)) {
        if (inductionStateOf(state).isAbstraction()) {
          CFANode loopHead = inductionStateOf(state).getLoopHead();
          int instance =
              checkNotNull(getPredicateState(state).getAbstractionLocationsOnPath().get(loopHead));
          if (!predicatePrecisionOf(pReached, state)
              .getPredicates(loopHead, instance)
              .containsAll(interpolantPredicates.getPredicates(loopHead, instance))) {
            return true;
          }
        }
      }
      return false;
    }

    /** Refine for a path that taught no predicate, which only the induction can answer. */
    private void refineWithoutPredicates(ARGReachedSet pReached, ARGState pTarget)
        throws InterruptedException {
      refinementsWithoutPredicates.inc();
      PredicatePrecision precision = predicatePrecisionOf(pReached, pTarget);
      applyHeuristic(
          pReached, pTarget, null, precision, precision, PredicatePrecision.empty(), false);
    }
  }

  /**
   * Decide k and the induction of every loop head (Alg. recegar-heuristic), drop the predicates
   * that occur in no abstraction, and re-add the parents of the earliest state the change concerns.
   */
  private void applyHeuristic(
      ARGReachedSet pReached,
      ARGState pTarget,
      @Nullable ARGState pRefinementRoot,
      PredicatePrecision pOldPrecision,
      PredicatePrecision pNewPrecision,
      PredicatePrecision pInterpolantPredicates,
      boolean pLearned)
      throws InterruptedException {
    UnmodifiableReachedSet reached = pReached.asReachedSet();
    InductionPrecision oldInduction = inductionPrecisionOf(pReached, pTarget);
    Exploration exploration = new Exploration(pReached, oldInduction);

    InductionPrecision induction = oldInduction;
    ImmutableSet.Builder<Loop> changedLoopsBuilder = ImmutableSet.builder();
    for (CFANode loopHead : exploration.abstractions.elementSet()) {
      for (Loop loop : loopStructure.getLoopsForLoopHead(loopHead)) {
        LoopPrecision precision = induction.get(loop);
        Set<AbstractionPredicate> predicates = pOldPrecision.getLocalPredicates().get(loopHead);
        long aboutOneVisit =
            from(predicates).filter(q -> exploration.holdingCount(loopHead, q) == 1).size();
        long aboutTheLoop =
            from(predicates).filter(q -> exploration.holdingCount(loopHead, q) > 1).size();
        int abstractions = exploration.abstractions.count(loopHead);
        int notClosing = exploration.notClosing.count(loopHead);
        boolean base = exploration.unrolledInBaseCase.contains(loopHead);

        LoopPrecision changed = precision;
        @Nullable StatCounter reason = null;
        if (!pLearned) {
          // nothing learned: only the induction can make progress
          changed = precision.withK(precision.k() + 1).withInduction(precision.induction() || base);
          reason = raisedKWithoutLearning;
        } else if (aboutOneVisit > Math.max(aboutTheLoop, precision.k() + 1)) {
          // the predicates describe single visits: move the abstractions apart
          if (moveApartForSingleVisits) {
            changed = precision.withK(precision.k() + 1);
            reason = raisedKForSingleVisits;
          }
        } else if (abstractions > precision.k() + 3 && notClosing >= abstractions - 1 && base) {
          // no abstraction closes its loop: use the induction
          changed = precision.withK(precision.k() + 1).withInduction(true);
          reason = raisedKForOpenLoops;
        }
        if (!changed.equals(precision)) {
          logger.logf(
              Level.FINE,
              "Loop head %s changes from %s to %s with %d predicates about one visit, %d about the"
                  + " loop, %d abstractions and %d not closing",
              loopHead,
              precision,
              changed,
              aboutOneVisit,
              aboutTheLoop,
              abstractions,
              notClosing);
          if (changed.k() > precision.k()) {
            raisedK.inc();
            checkNotNull(reason).inc();
          }
          if (changed.induction() && !precision.induction()) {
            startedInductions.inc();
          }
          induction = induction.with(loop, changed);
          changedLoopsBuilder.add(loop);
        }
      }
    }
    recordK(induction);
    ImmutableSet<Loop> changedLoops = changedLoopsBuilder.build();

    // only a complete exploration shows which predicates hold nowhere
    PredicatePrecision predicates =
        reached.hasWaitingState()
            ? pNewPrecision
            : withoutUnusedPredicates(
                pOldPrecision, pNewPrecision, pInterpolantPredicates, exploration);

    // The root is the earliest of the native one and the first abstraction of a changed loop.
    ARGState root = pRefinementRoot;
    for (ARGState state : abstractionChain(pTarget)) {
      InductionState inductionState = inductionStateOf(state);
      if (inductionState.isAbstraction()
          && !changedLoops.isEmpty()
          && from(loopStructure.getLoopsForLoopHead(inductionState.getLoopHead()))
              .anyMatch(changedLoops::contains)) {
        if (root == null || !isAbove(root, state)) {
          root = state;
        }
        break;
      }
    }
    if (root == null) {
      root = (ARGState) reached.getFirstState();
    }

    pReached.readdParentsOf(
        root,
        ImmutableList.of(predicates, induction),
        ImmutableList.of(PREDICATE_PRECISION, INDUCTION_PRECISION));
  }

  /** Whether the first abstraction state lies on the path to the second one. */
  private static boolean isAbove(ARGState pUpper, ARGState pLower) {
    return abstractionChain(pLower).contains(pUpper);
  }

  /**
   * The new predicates without the old ones of a loop head that its abstractions were computed with
   * and that occur in no abstraction. The predicates of the interpolants stay, as do predicates
   * that were dropped before, since a predicate that only makes abstractions infeasible occurs
   * nowhere.
   */
  private PredicatePrecision withoutUnusedPredicates(
      PredicatePrecision pOldPrecision,
      PredicatePrecision pNewPrecision,
      PredicatePrecision pInterpolantPredicates,
      Exploration pExploration) {
    SetMultimap<CFANode, AbstractionPredicate> local =
        LinkedHashMultimap.create(pNewPrecision.getLocalPredicates());
    for (CFANode loopHead : pExploration.abstractions.elementSet()) {
      for (AbstractionPredicate predicate : pOldPrecision.getLocalPredicates().get(loopHead)) {
        if (pExploration.offered.containsEntry(loopHead, predicate)
            && !pExploration.usedVariables.contains(predicate.getAbstractVariable())
            && !pInterpolantPredicates.getLocalPredicates().containsEntry(loopHead, predicate)
            && !bfmgr.isFalse(predicate.getSymbolicAtom())
            && droppedBefore.put(loopHead, predicate)
            && local.remove(loopHead, predicate)) {
          logger.log(Level.FINE, "Dropping predicate", predicate, "at loop head", loopHead);
          droppedPredicates.inc();
        }
      }
    }
    return new PredicatePrecision(
        pNewPrecision.getLocationInstancePredicates(),
        local,
        pNewPrecision.getFunctionPredicates(),
        pNewPrecision.getGlobalPredicates());
  }

  /** What the heuristic needs to know about the abstractions of the last exploration. */
  private final class Exploration {

    private final ImmutableMultiset<CFANode> abstractions;
    private final ImmutableMultiset<CFANode> notClosing;

    /** How many abstractions of a loop head a predicate holds at. */
    private final ImmutableMultiset<Map.Entry<CFANode, AbstractionPredicate>> holding;

    /** The predicates that some abstraction of a loop head was computed with. */
    private final ImmutableSetMultimap<CFANode, AbstractionPredicate> offered;

    /** The variables of the predicates that some abstraction depends on. */
    private final ImmutableSet<Region> usedVariables;

    private final ImmutableSet<CFANode> unrolledInBaseCase;

    private Exploration(ARGReachedSet pReached, InductionPrecision pInduction)
        throws InterruptedException {
      UnmodifiableReachedSet reached = pReached.asReachedSet();
      Set<ARGState> onCycles = abstractionsOnCycles(reached);
      ImmutableMultiset.Builder<CFANode> abstractionsBuilder = ImmutableMultiset.builder();
      ImmutableMultiset.Builder<CFANode> notClosingBuilder = ImmutableMultiset.builder();
      ImmutableMultiset.Builder<Map.Entry<CFANode, AbstractionPredicate>> holdingBuilder =
          ImmutableMultiset.builder();
      ImmutableSetMultimap.Builder<CFANode, AbstractionPredicate> offeredBuilder =
          ImmutableSetMultimap.builder();
      ImmutableSet.Builder<Region> variablesBuilder = ImmutableSet.builder();
      ImmutableSet.Builder<CFANode> unrolledBuilder = ImmutableSet.builder();
      for (ARGState state : from(reached).filter(ARGState.class)) {
        InductionState inductionState = inductionStateOf(state);
        if (getPredicateState(state).isAbstractionState()) {
          addVariables(
              getPredicateState(state).getAbstractionFormula().asRegion(), variablesBuilder);
        }
        if (inductionState.isAbstraction()) {
          CFANode loopHead = inductionState.getLoopHead();
          abstractionsBuilder.add(loopHead);
          if (!onCycles.contains(state)) {
            notClosingBuilder.add(loopHead);
          }
          for (AbstractionPredicate predicate :
              predicatePrecisionOf(pReached, state).getLocalPredicates().get(loopHead)) {
            offeredBuilder.put(loopHead, predicate);
            if (holds(state, predicate)) {
              holdingBuilder.add(Map.entry(loopHead, predicate));
            }
          }
        } else if (getPredicateState(state).getAbstractionLocationsOnPath().isEmpty()) {
          CFANode location = AbstractStates.extractLocation(state);
          for (Loop loop : loopStructure.getLoopsForLoopHead(location)) {
            if (inductionState.getIteration(loop) >= pInduction.get(loop).k()) {
              unrolledBuilder.add(location);
            }
          }
        }
      }
      abstractions = abstractionsBuilder.build();
      notClosing = notClosingBuilder.build();
      holding = holdingBuilder.build();
      offered = offeredBuilder.build();
      usedVariables = variablesBuilder.build();
      unrolledInBaseCase = unrolledBuilder.build();
    }

    private void addVariables(Region pRegion, ImmutableSet.Builder<Region> pVariables) {
      RegionManager regionManager = abstractionManager.getRegionCreator();
      Set<Region> visited = new HashSet<>();
      Deque<Region> waitlist = new ArrayDeque<>();
      waitlist.push(pRegion);
      while (!waitlist.isEmpty()) {
        Region region = waitlist.pop();
        if (!region.isTrue() && !region.isFalse() && visited.add(region)) {
          IfThenElseParts parts = regionManager.getIfThenElse(region);
          pVariables.add(parts.condition());
          waitlist.push(parts.thenBranch());
          waitlist.push(parts.elseBranch());
        }
      }
    }

    /** At how many abstractions of the loop head the predicate holds. */
    private int holdingCount(CFANode pLoopHead, AbstractionPredicate pPredicate) {
      return holding.count(Map.entry(pLoopHead, pPredicate));
    }

    private boolean holds(ARGState pState, AbstractionPredicate pPredicate)
        throws InterruptedException {
      try {
        return abstractionManager.entails(
            getPredicateState(pState).getAbstractionFormula().asRegion(),
            pPredicate.getAbstractVariable());
      } catch (SolverException e) {
        logger.logDebugException(e, "Could not decide whether a predicate holds");
        return false;
      }
    }
  }

  /**
   * The abstraction states that lie on a cycle of the graph whose edges lead from an abstraction to
   * the next ones and from a covered state to the abstraction that covers it. An abstraction on
   * such a cycle closes its loop.
   */
  private static Set<ARGState> abstractionsOnCycles(UnmodifiableReachedSet pReached) {
    SetMultimap<ARGState, ARGState> next =
        ARGUtils.projectARG(
            (ARGState) pReached.getFirstState(),
            ReCegarRefiner::successorsWithCoverage,
            s -> getPredicateState(s).isAbstractionState());
    return from(SccFinder.findSCCs(next.keySet(), next::get))
        .filter(
            c -> c.getNodes().size() > 1 || next.containsEntry(c.getRootNode(), c.getRootNode()))
        .transformAndConcat(StronglyConnectedComponent::getNodes)
        .toSet();
  }

  /** The children of a state, or the abstraction state that covers it. */
  private static Collection<ARGState> successorsWithCoverage(ARGState pState) {
    if (!pState.isCovered()) {
      return pState.getChildren();
    }
    // projectARG visits every state once, so a state inside a block stays with its abstraction
    ARGState covering = pState.getCoveringState();
    return getPredicateState(covering).isAbstractionState()
        ? ImmutableList.of(covering)
        : ImmutableList.of();
  }

  @Override
  public void collectStatistics(Collection<Statistics> pStatsCollection) {
    super.collectStatistics(pStatsCollection);
    if (predicateRefiner instanceof StatisticsProvider provider) {
      provider.collectStatistics(pStatsCollection);
    }
  }

  @Override
  protected void printRefinerStatistics(StatisticsWriter pWriter) {
    pWriter
        .put(checkedConcreteTargets)
        .beginLevel()
        .put(unreachableConcreteTargets)
        .endLevel()
        .put(interpolatedBaseCaseTargets)
        .put(interpolatedStepTargets)
        .put(checkedStepTargets)
        .put(removedInductionStarts)
        .put(unreachableStepTargets)
        .put(refinementsWithoutPredicates)
        .beginLevel()
        .put(pathsToOtherCallers)
        .put(failedPredicateRefinements)
        .put(spuriousStepTargets)
        .endLevel()
        .put(raisedK)
        .beginLevel()
        .put(raisedKWithoutLearning)
        .put(raisedKForSingleVisits)
        .put(raisedKForOpenLoops)
        .endLevel()
        .put(startedInductions)
        .put(droppedPredicates);
  }
}
