// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction.refiner;

import static org.sosy_lab.cpachecker.cpa.induction.refiner.InductionRefiner.INDUCTION_PRECISION;
import static org.sosy_lab.cpachecker.cpa.induction.refiner.InductionRefiner.inductionPrecisionOf;
import static org.sosy_lab.cpachecker.cpa.induction.refiner.InductionRefiner.inductionStateOf;

import com.google.common.collect.ImmutableList;
import java.io.PrintStream;
import java.util.Collection;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Refiner;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.interfaces.StatisticsProvider;
import org.sosy_lab.cpachecker.core.reachedset.ReachedSet;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGCPA;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.arg.ARGUtils;
import org.sosy_lab.cpachecker.cpa.induction.InductionCPA;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision;
import org.sosy_lab.cpachecker.cpa.induction.InductionState;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.CPAs;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;

/**
 * Makes the CEGAR loop behave like k-induction for an analysis that tracks explicit values with
 * full precision instead of predicates. A target of the base case is a counterexample of this
 * analysis, and a target of an induction step increases k by one.
 */
public final class ValueKInductionRefiner implements Refiner, StatisticsProvider, Statistics {

  private final ARGCPA argCpa;

  private int refinementNumber = 0;

  private final StatCounter failedInductionSteps = new StatCounter("Failed induction steps");
  private final StatInt maxK = new StatInt(StatKind.MAX, "Maximal k");

  private ValueKInductionRefiner(ConfigurableProgramAnalysis pCpa)
      throws InvalidConfigurationException {
    argCpa = CPAs.retrieveCPAOrFail(pCpa, ARGCPA.class, getClass());
    CPAs.retrieveCPAOrFail(pCpa, InductionCPA.class, getClass());
  }

  public static Refiner create(ConfigurableProgramAnalysis pCpa)
      throws InvalidConfigurationException {
    return new ValueKInductionRefiner(pCpa);
  }

  @Override
  public boolean performRefinement(ReachedSet pReached) throws CPAException, InterruptedException {
    ARGState target = (ARGState) pReached.getLastState();
    InductionState targetState = inductionStateOf(target);
    if (targetState.isCutOff()) {
      throw new CPAException(
          "k-induction with value analysis needs a precision that describes all abstractions");
    }
    if (!targetState.isInInductionStep()) {
      return false;
    }
    failedInductionSteps.inc();
    raiseK(new ARGReachedSet(pReached, argCpa, refinementNumber++), inductionStartOf(target));
    return true;
  }

  private static ARGState inductionStartOf(ARGState pState) {
    return ARGUtils.getStatesOnOnePathTo(pState, s -> inductionStateOf(s).isInductionStart())
        .getFirst();
  }

  /**
   * Explore again with k+1 from the given induction start, and from those that its step covers, as
   * they start the same step.
   */
  private void raiseK(ARGReachedSet pReached, ARGState pFailedStart) throws InterruptedException {
    // States inside other steps can get the raised precision, too. This is sound only if k grows by
    // one, as otherwise these steps would assume the property where nothing checked it.
    int raisedK = inductionStateOf(pFailedStart).getLoopPrecision().k() + 1;
    InductionPrecision raisedPrecision =
        inductionPrecisionOf(pReached, pFailedStart).withAll(p -> p.withK(raisedK));
    maxK.setNextValue(raisedK);

    ImmutableList<ARGState> failedStarts =
        pFailedStart
            .getSubgraph()
            .transformAndConcat(ARGState::getCoveredByThis)
            .filter(s -> inductionStateOf(s).isInductionStart())
            .append(pFailedStart)
            .toList();
    for (ARGState start : failedStarts) {
      if (!start.isDestroyed()) {
        pReached.readdParentsOf(start, raisedPrecision, INDUCTION_PRECISION);
      }
    }
  }

  @Override
  public void collectStatistics(Collection<Statistics> pStatsCollection) {
    pStatsCollection.add(this);
  }

  @Override
  public void printStatistics(PrintStream pOut, Result pResult, UnmodifiableReachedSet pReached) {
    StatisticsWriter.writingStatisticsTo(pOut).put(failedInductionSteps).put(maxK);
  }

  @Override
  public String getName() {
    return getClass().getSimpleName();
  }
}
