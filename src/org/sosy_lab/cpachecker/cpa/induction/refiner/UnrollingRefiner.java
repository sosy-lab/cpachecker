// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction.refiner;

import static com.google.common.collect.FluentIterable.from;

import com.google.common.collect.ImmutableList;
import com.google.common.graph.Traverser;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionState;
import org.sosy_lab.cpachecker.cpa.predicate.PredicatePrecision;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * The common part of the refiners of BMC and of the refiners that can fall back to BMC, as native
 * IMC and ISMC do.
 */
abstract class UnrollingRefiner extends InductionRefiner {

  private boolean fallenBackToBmc = false;

  protected UnrollingRefiner(
      ConfigurableProgramAnalysis pCpa, LogManager pLogger, Configuration pConfig)
      throws InvalidConfigurationException {
    super(pCpa, pLogger, pConfig);
  }

  /** Whether the refiner continues as BMC. */
  protected boolean isFallenBackToBmc() {
    return fallenBackToBmc;
  }

  /** Continue as BMC with the current exploration, which must have the precision of BMC. */
  protected void continueAsBmc(String pReason) {
    logger.log(Level.INFO, "Falling back to BMC, because", pReason);
    fallenBackToBmc = true;
  }

  /**
   * Continue as BMC and explore again after the concrete prefix with the precision of BMC with
   * bound k, at least the given one.
   */
  protected void fallBackToBmc(ARGReachedSet pReached, int pMinimalK, String pReason)
      throws InterruptedException {
    continueAsBmc(pReason);
    restartAsBmc(pReached, pMinimalK);
  }

  protected boolean hasMoreLoopHeadsThan(int pLimit) {
    return predicateCpa.getCfa().getAllLoopHeads().orElseThrow().size() > pLimit;
  }

  /**
   * The refinement of BMC: check the targets, then the bounding assertions for the cut-offs, and
   * increment k at every reachable cut-off.
   */
  protected Optional<ARGState> refineAsBmc(
      ARGReachedSet pReached, List<ARGState> pTargets, List<ARGState> pCutOffs)
      throws InterruptedException, SolverException {
    Optional<ARGState> counterexample = findFeasibleTarget(pTargets);
    if (counterexample.isPresent()) {
      return counterexample;
    }
    removeUnreachable(pReached, pTargets);
    if (pCutOffs.isEmpty() || removeIfNoneReachable(pReached, pCutOffs)) {
      return Optional.empty();
    }
    for (ARGState cutOff : pCutOffs) {
      if (!cutOff.isDestroyed()) {
        pReached.readdParentsOf(
            cutOff,
            parentPrecisionWith(pReached, cutOff, p -> p.withK(p.k() + 1)),
            INDUCTION_PRECISION);
      }
    }
    return Optional.empty();
  }

  /**
   * Explore again with the precision of BMC with bound k, at least the given one. The concrete
   * prefix of the ARG stays, and the next refinement checks its targets and cut-offs.
   */
  private void restartAsBmc(ARGReachedSet pReached, int pMinimalK) throws InterruptedException {
    UnmodifiableReachedSet reached = pReached.asReachedSet();
    for (ARGState end : endsOfConcretePrefix((ARGState) reached.getFirstState())) {
      if (!end.isDestroyed()) {
        pReached.removeSubtree(end);
      }
    }
    // the parents of the removed subtrees, and states that the refinement added before
    for (AbstractState waiting : ImmutableList.copyOf(reached.getWaitlist())) {
      ARGState state = (ARGState) waiting;
      InductionPrecision precision =
          inductionPrecisionOf(pReached, state)
              .withAll(p ->
                  new LoopPrecision(
                      // at least the concrete arrivals in the prefix
                      Math.max(p.bound(true), pMinimalK),
                      /* induction= */ false,
                      /* describedAbstractions= */ 0,
                      /* unrolling= */ false,
                      /* concreteFirstArrival= */ false));
      recordK(precision);
      pReached.updatePrecisionForState(state, precision, INDUCTION_PRECISION);
      pReached.updatePrecisionForState(state, PredicatePrecision.empty(), PREDICATE_PRECISION);
    }
  }

  /** The first abstractions at loop heads, and the cut-offs in front of them. */
  private static List<ARGState> endsOfConcretePrefix(ARGState pRoot) {
    return from(Traverser.forGraph(
                (ARGState s) -> endsConcretePrefix(s) ? ImmutableList.of() : s.getChildren())
            .breadthFirst(pRoot))
        .filter(UnrollingRefiner::endsConcretePrefix)
        .toList();
  }

  private static boolean endsConcretePrefix(ARGState pState) {
    InductionState state = inductionStateOf(pState);
    return state.isAbstraction() || state.isCutOff();
  }
}
