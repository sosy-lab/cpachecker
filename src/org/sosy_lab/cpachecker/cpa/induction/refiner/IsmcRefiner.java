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
import static org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractState.getBlockFormula;
import static org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractState.getPredicateState;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Iterables;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Lists;
import com.google.common.collect.SetMultimap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Refiner;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractionManager;
import org.sosy_lab.cpachecker.cpa.predicate.PredicatePrecision;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.predicates.AbstractionPredicate;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * Makes the CEGAR loop behave like ISMC.
 *
 * <p><b>Counterexample search.</b> With bound n, the exploration unrolls every loop n times. Every
 * visit L<sub>i</sub> of a loop head is an abstraction, so that every iteration is one block
 * B<sub>i</sub>, as in the unrolling of native ISMC:
 *
 * <pre>{@code
 *        B_0         B_1               B_(n-1)         B_n
 * init ------> L_1 ------> L_2  ...  ----------> L_n ------> error
 *              I_1         I_2                   I_n
 * }</pre>
 *
 * The block B<sub>n</sub> is the disjunction of the blocks of all targets behind L<sub>n</sub>. If
 * the path to a target is feasible, the refiner reports it. Otherwise, the interpolation sequence
 * I<sub>1</sub>, ..., I<sub>n</sub> of B<sub>0</sub>, ..., B<sub>n</sub> describes the visits.
 *
 * <p><b>Reachability vector.</b> The sequences are conjoined per loop head and visit: the frame
 * F<sub>i</sub> of a loop head is the conjunction of all I<sub>i</sub> of its i-th visit so far.
 * Native ISMC interpolates from bound 2 and only the unrolling of the largest bound, and so does
 * the refiner.
 *
 * <p><b>Abstraction during the search.</b> Native ISMC unrolls concretely and uses the frames only
 * in the fixpoint check. Here, the visits abstract with the frames F<sub>2</sub>, ...,
 * F<sub>m</sub> found so far as predicates, so that the exploration and not the refiner cuts the
 * paths that the frames show infeasible. Predicate abstraction over-approximates with any
 * predicates, so this is sound. The refiner checks the targets and interpolates with the block
 * formulas only, so its counterexamples stay concrete. If the frames cut all targets of the search,
 * the frames get no new interpolants, so the frame phase follows as if the fixpoint check
 * succeeded.
 *
 * <p><b>Fixpoint check.</b> As in native ISMC, the frames of a loop head close if
 *
 * <pre>
 *   F_j  ⇒  F_2 ∨ ... ∨ F_(j-1)    for some j ≥ 3.
 * </pre>
 *
 * The first frame F<sub>1</sub>, the image of the path in front of the loop, takes no part in the
 * check. If the frames of every loop head close, the frame phase follows. Otherwise, the
 * counterexample search continues with bound n+1, which extends the unrolling at its cut-offs.
 *
 * <p><b>Frame phase.</b> Every visit of a loop head after the first abstracts with the frames
 * F<sub>2</sub>, ..., F<sub>m</sub> as predicates. The first visit stays concrete, as the initial
 * states of native ISMC. The union F<sub>2</sub> ∨ ... ∨ F<sub>j-1</sub> is inductive and excludes
 * the errors of the next iteration, and Boolean abstraction is exact on the frames, so this
 * exploration closes the loops by coverage. It starts again at the parents of the first visits: the
 * states of the search abstract with fewer frames, and the refiner removed their targets with
 * concrete checks, which is sound only as long as no state covers another.
 */
@Options(prefix = "cpa.induction.refinement.ismc")
public final class IsmcRefiner extends UnrollingRefiner {

  @Option(
      secure = true,
      description =
          "continue as BMC if the program has more loop heads than bmcFallbackLoopLimit or"
              + " if an interpolation fails, as native ISMC does. Without it, the refiner applies"
              + " ISMC to every loop and ignores failed interpolations.")
  private boolean bmcFallback = true;

  @Option(
      secure = true,
      description = "the number of loop heads up to which the refiner does not fall back to BMC")
  private int bmcFallbackLoopLimit = 1;

  /** The bound from which native ISMC interpolates. */
  private static final int BOUND_OF_FIRST_INTERPOLATION = 2;

  private final PredicateAbstractionManager predicateManager;

  /** The reachability vector per loop head, with the frame of the i-th visit at index i-1. */
  private final Map<CFANode, List<BooleanFormula>> frames = new LinkedHashMap<>();

  /** The number of iterations that the counterexample search unrolls. */
  private int bound = 1;

  private final StatCounter framePhases = new StatCounter("Switches to the frame phase");
  private final StatCounter searches = new StatCounter("Switches to a longer search");
  private final StatInt frameCount = new StatInt(StatKind.MAX, "Frames per loop head");

  private IsmcRefiner(ConfigurableProgramAnalysis pCpa, LogManager pLogger, Configuration pConfig)
      throws InvalidConfigurationException {
    super(pCpa, pLogger, pConfig);
    pConfig.inject(this);
    predicateManager = predicateCpa.getPredicateManager();
  }

  public static Refiner create(ConfigurableProgramAnalysis pCpa, LogManager pLogger)
      throws InvalidConfigurationException {
    return new IsmcRefiner(pCpa, pLogger, configurationOf(pCpa, IsmcRefiner.class));
  }

  @Override
  protected Optional<ARGState> refine(
      ARGReachedSet pReached, List<ARGState> pTargets, List<ARGState> pCutOffs)
      throws CPAException, InterruptedException, SolverException {
    if (isFallenBackToBmc()) {
      return refineAsBmc(pReached, pTargets, pCutOffs);
    }
    if (bmcFallback && hasMoreLoopHeadsThan(bmcFallbackLoopLimit)) {
      fallBackToBmc(
          pReached, 1, "the program has more than " + bmcFallbackLoopLimit + " loop heads");
      return Optional.empty();
    }

    Optional<ARGState> counterexample = findFeasibleTarget(pTargets);
    if (counterexample.isPresent()) {
      return counterexample;
    }
    List<ARGState> searchTargets = new ArrayList<>();
    List<ARGState> frameTargets = new ArrayList<>();
    List<ARGState> concreteTargets = new ArrayList<>();
    for (ARGState target : pTargets) {
      Optional<ARGState> first = firstLoopHeadAbstraction(target);
      if (first.isEmpty()) {
        concreteTargets.add(target);
      } else if (inductionStateOf(first.orElseThrow()).getLoopPrecision().unrolling()) {
        searchTargets.add(target);
      } else {
        frameTargets.add(target);
      }
    }
    // the forward condition of native ISMC: if the search reaches no cut-off, it is complete
    if (pCutOffs.isEmpty() || removeIfNoneReachable(pReached, pCutOffs)) {
      removeUnreachable(pReached, searchTargets);
      searchTargets.clear();
    }
    List<ARGState> failedFrameTargets = new ArrayList<>();
    for (ARGState target : frameTargets) {
      if (solver.isUnsat(lastBlockFromRegion(target))) {
        removeUnreachable(pReached, ImmutableList.of(target));
      } else {
        failedFrameTargets.add(target);
      }
    }
    removeUnreachable(pReached, concreteTargets);
    if (searchTargets.isEmpty()
        && failedFrameTargets.isEmpty()
        && from(pCutOffs).allMatch(ARGState::isDestroyed)) {
      return Optional.empty();
    }

    if (bound >= BOUND_OF_FIRST_INTERPOLATION) {
      addToFrames(searchTargets);
    }
    if (bmcFallback && hasFailedInterpolation()) {
      fallBackToBmc(pReached, bound + 1, "an interpolation failed");
      return Optional.empty();
    }
    List<ARGState> searchStates =
        from(searchTargets).append(pCutOffs).filter(state -> !state.isDestroyed()).toList();
    // Only a search changes the frames, so only a search can go on with the frame phase. It does
    // if the fixpoint check of native ISMC succeeds, or if the frames cut all targets of the
    // search.
    boolean framePhase =
        !searchStates.isEmpty()
            && ((searchTargets.isEmpty() && !frames.isEmpty()) || framesClose());
    if (framePhase) {
      framePhases.inc();
      for (ARGState root : rootsOf(searchStates)) {
        if (!root.isDestroyed()) {
          readdParentsWith(pReached, root, framePrecision(pReached, root), framePredicates());
        }
      }
    }
    if (failedFrameTargets.isEmpty() && (framePhase || searchStates.isEmpty())) {
      return Optional.empty();
    }

    // As native ISMC after a failed fixpoint check, search with a larger bound: extend a search at
    // its cut-offs, and search again where a frame phase did not close.
    bound++;
    searches.inc();
    PredicatePrecision predicates = framePredicates();
    if (!framePhase) {
      removeUnreachable(pReached, searchTargets);
      for (ARGState cutOff : pCutOffs) {
        if (!cutOff.isDestroyed()) {
          readdParentsWith(pReached, cutOff, searchPrecision(pReached, cutOff), predicates);
        }
      }
    }
    for (ARGState root : rootsOf(failedFrameTargets)) {
      if (!root.isDestroyed()) {
        readdParentsWith(pReached, root, searchPrecision(pReached, root), predicates);
      }
    }
    return Optional.empty();
  }

  /**
   * Conjoin the interpolation sequences of the deepest targets of each search to the frames, as
   * native ISMC interpolates the unrolling of the largest bound. The targets behind the same
   * abstraction share one sequence, whose last formula is the disjunction of their blocks.
   */
  private void addToFrames(List<ARGState> pSearchTargets)
      throws CPAException, InterruptedException {
    ListMultimap<ARGState, ARGState> targetsBehind = ArrayListMultimap.create();
    Map<ARGState, Integer> deepest = new LinkedHashMap<>();
    for (ARGState target : pSearchTargets) {
      if (!target.isDestroyed()) {
        List<ARGState> chain = abstractionChain(target);
        ARGState last = chain.get(chain.size() - 2);
        targetsBehind.put(last, target);
        deepest.merge(firstLoopHeadAbstraction(target).orElseThrow(), chain.size(), Math::max);
      }
    }
    for (ARGState last : targetsBehind.keySet()) {
      List<ARGState> chain = abstractionChain(last);
      if (chain.size() + 1 == deepest.get(firstLoopHeadAbstraction(last).orElseThrow())) {
        addToFrames(chain, targetsBehind.get(last));
      }
    }
  }

  private void addToFrames(List<ARGState> pChain, List<ARGState> pTargets)
      throws CPAException, InterruptedException {
    List<BooleanFormula> formulas =
        from(pChain)
            .skip(1)
            .transform(s -> getBlockFormula(getPredicateState(s)))
            .append(bfmgr.or(Lists.transform(pTargets, t -> getBlockFormula(getPredicateState(t)))))
            .toList();
    Optional<List<BooleanFormula>> interpolants = interpolate(formulas);
    // a false interpolant shows an infeasible path through the loops, whose frames say nothing
    if (interpolants.isEmpty() || interpolants.orElseThrow().stream().anyMatch(bfmgr::isFalse)) {
      return;
    }
    // the interpolant with index i lies behind the abstraction with index i+1 of the chain
    for (int i = 0; i < interpolants.orElseThrow().size(); i++) {
      ARGState abstraction = pChain.get(i + 1);
      if (!inductionStateOf(abstraction).isAbstraction()) {
        continue;
      }
      CFANode loopHead = inductionStateOf(abstraction).getLoopHead();
      int visit =
          checkNotNull(
              getPredicateState(abstraction).getAbstractionLocationsOnPath().get(loopHead));
      BooleanFormula interpolant = fmgr.uninstantiate(interpolants.orElseThrow().get(i));
      List<BooleanFormula> vector = frames.computeIfAbsent(loopHead, _ -> new ArrayList<>());
      while (vector.size() < visit) {
        vector.add(bfmgr.makeTrue());
      }
      vector.set(visit - 1, bfmgr.and(vector.get(visit - 1), interpolant));
      frameCount.setNextValue(vector.size());
    }
  }

  /**
   * The first arrivals at a loop head on the paths to the given states, which the search abstracts
   * and the frame phase does not.
   */
  private static Set<ARGState> rootsOf(Iterable<ARGState> pStates) {
    Set<ARGState> roots = new LinkedHashSet<>();
    for (ARGState state : pStates) {
      if (!state.isDestroyed()) {
        @Nullable ARGState first = null;
        for (ARGState s = state; !s.getParents().isEmpty(); s = s.getParents().getFirst()) {
          if (inductionStateOf(s).isAtLoopHead()) {
            first = s;
          }
        }
        roots.add(checkNotNull(first));
      }
    }
    return roots;
  }

  /**
   * Whether for every loop head some frame is implied by the disjunction of the frames in front of
   * it after the first one, which is the fixpoint check of native ISMC. The first frame, the image
   * of the path before the loop, takes no part in it.
   */
  private boolean framesClose() throws SolverException, InterruptedException {
    if (frames.isEmpty()) {
      return false;
    }
    for (List<BooleanFormula> vector : frames.values()) {
      if (!closes(vector)) {
        return false;
      }
    }
    return true;
  }

  private boolean closes(List<BooleanFormula> pVector)
      throws SolverException, InterruptedException {
    for (int j = 2; j < pVector.size(); j++) {
      if (solver.implies(pVector.get(j), bfmgr.or(pVector.subList(1, j)))) {
        return true;
      }
    }
    return false;
  }

  private InductionPrecision framePrecision(ARGReachedSet pReached, ARGState pRoot) {
    return inductionPrecisionOf(pReached, pRoot.getParents().getFirst())
        .withAll(_ ->
            new LoopPrecision(
                0,
                /* induction= */ false,
                LoopPrecision.ALL_ABSTRACTIONS,
                /* unrolling= */ false,
                /* concreteFirstArrival= */ true));
  }

  private InductionPrecision searchPrecision(ARGReachedSet pReached, ARGState pRoot) {
    return inductionPrecisionOf(pReached, pRoot.getParents().getFirst())
        .withAll(_ ->
            new LoopPrecision(
                0,
                /* induction= */ false,
                bound,
                /* unrolling= */ true,
                /* concreteFirstArrival= */ false));
  }

  /** Every frame of a loop head that the fixpoint check uses as a predicate of all its visits. */
  private PredicatePrecision framePredicates() {
    SetMultimap<CFANode, AbstractionPredicate> predicates = LinkedHashMultimap.create();
    for (Map.Entry<CFANode, List<BooleanFormula>> entry : frames.entrySet()) {
      for (BooleanFormula frame : Iterables.skip(entry.getValue(), 1)) {
        if (!bfmgr.isTrue(frame)) {
          predicates.put(entry.getKey(), predicateManager.getPredicateFor(frame));
        }
      }
    }
    return PredicatePrecision.empty().addLocalPredicates(predicates.entries());
  }

  private void readdParentsWith(
      ARGReachedSet pReached,
      ARGState pState,
      InductionPrecision pInductionPrecision,
      PredicatePrecision pPredicatePrecision)
      throws InterruptedException {
    recordK(pInductionPrecision);
    pReached.readdParentsOf(
        pState,
        ImmutableList.of(pInductionPrecision, pPredicatePrecision),
        ImmutableList.of(INDUCTION_PRECISION, PREDICATE_PRECISION));
  }

  @Override
  protected void printRefinerStatistics(StatisticsWriter pWriter) {
    pWriter
        .put(framePhases)
        .put(searches)
        .put(frameCount)
        .put("Bound of the counterexample search", bound);
  }
}
