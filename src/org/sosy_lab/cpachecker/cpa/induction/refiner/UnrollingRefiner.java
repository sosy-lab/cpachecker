// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction.refiner;

import com.google.common.base.Predicates;
import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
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
   * Continue as BMC and explore again with the precision of BMC with bound k, at least the given
   * one.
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
      increaseK(pReached, cutOff);
    }
    return Optional.empty();
  }

  /** Explore again from the root with the precision of BMC with bound k, at least the given one. */
  private void restartAsBmc(ARGReachedSet pReached, int pMinimalK) throws InterruptedException {
    ARGState root = (ARGState) pReached.asReachedSet().getFirstState();
    InductionPrecision precision =
        inductionPrecisionOf(pReached, root)
            .withAll(p ->
                new LoopPrecision(
                    Math.max(p.k(), pMinimalK),
                    /* induction= */ false,
                    /* describedAbstractions= */ 0,
                    /* unrolling= */ false,
                    /* concreteFirstArrival= */ false));
    recordK(precision);
    pReached.removeAllExceptFirstStateWithPrecision(
        ImmutableList.of(precision, PredicatePrecision.empty()),
        ImmutableList.of(
            Predicates.instanceOf(InductionPrecision.class),
            Predicates.instanceOf(PredicatePrecision.class)));
  }
}
