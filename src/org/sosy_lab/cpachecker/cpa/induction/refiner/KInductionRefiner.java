// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction.refiner;

import static com.google.common.collect.FluentIterable.from;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Refiner;
import org.sosy_lab.cpachecker.cpa.arg.ARGReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * Makes the CEGAR loop behave like k-induction: the abstractions are true, and every induction step
 * that the SAT queries of native k-induction cannot prove increases k by one. As native
 * k-induction, the refiner first checks the base case up to the bound, where the precision cuts the
 * paths off, and the bounding assertions. Only then the exploration continues with the induction
 * steps, whose targets the step case checks. Optionally, one exploration contains both cases, as in
 * split-case k-induction.
 */
@Options(prefix = "cpa.induction.refinement.kInduction")
public final class KInductionRefiner extends InductionRefiner {

  @Option(
      secure = true,
      description =
          "Optimization: check the bounding assertions again when the induction steps reach"
              + " targets, for the induction starts of these steps. Native k-induction checks them"
              + " only before the step case, for all states at the bound.")
  private boolean targetedBoundingAssertions = false;

  @Option(
      secure = true,
      description =
          "explore the base case and the induction steps in one pass, as split-case k-induction"
              + " does. Otherwise, the refiner alternates between rounds for the base case and"
              + " rounds for the step case, as native k-induction does.")
  private boolean combineCases = false;

  private final StatCounter provedByBoundingAssertions =
      new StatCounter("Proofs by unreachable induction starts");
  private final StatCounter provedByStepCase = new StatCounter("Proofs by the step case");

  private KInductionRefiner(
      ConfigurableProgramAnalysis pCpa, LogManager pLogger, Configuration pConfig)
      throws InvalidConfigurationException {
    super(pCpa, pLogger, pConfig);
    pConfig.inject(this);
  }

  public static Refiner create(ConfigurableProgramAnalysis pCpa, LogManager pLogger)
      throws InvalidConfigurationException {
    return new KInductionRefiner(pCpa, pLogger, configurationOf(pCpa, KInductionRefiner.class));
  }

  @Override
  protected Optional<ARGState> refine(
      ARGReachedSet pReached, List<ARGState> pTargets, List<ARGState> pCutOffs)
      throws CPAException, InterruptedException, SolverException {
    List<ARGState> baseCaseTargets =
        from(pTargets).filter(t -> !inductionStateOf(t).isInInductionStep()).toList();
    Optional<ARGState> counterexample = findFeasibleTarget(baseCaseTargets);
    if (counterexample.isPresent()) {
      return counterexample;
    }
    removeUnreachable(pReached, baseCaseTargets);

    if (!pCutOffs.isEmpty()) {
      // the base case reached the bound: the bounding assertions, then the induction steps
      if (removeIfNoneReachable(pReached, pCutOffs)) {
        provedByBoundingAssertions.inc();
        return Optional.empty();
      }
      for (ARGState cutOff : pCutOffs) {
        if (!cutOff.isDestroyed()) {
          pReached.readdParentsOf(
              cutOff,
              parentPrecisionWith(
                  pReached,
                  cutOff,
                  p -> p.withDescribedAbstractions(LoopPrecision.ALL_ABSTRACTIONS)),
              INDUCTION_PRECISION);
        }
      }
      return Optional.empty();
    }

    List<ARGState> stepTargets =
        from(pTargets).filter(t -> inductionStateOf(t).isInInductionStep()).toList();
    if (stepTargets.isEmpty()) {
      return Optional.empty();
    }
    Set<ARGState> inductionStarts = new LinkedHashSet<>();
    for (ARGState target : stepTargets) {
      inductionStarts.add(firstLoopHeadAbstraction(target).orElseThrow());
    }
    // Native k-induction checks the bounding assertions only before the step case. For all
    // induction starts, the query would repeat the one of the cut-offs at the bound, which the
    // combined cases do not have.
    if ((combineCases
            || (targetedBoundingAssertions
                && inductionStarts.size() < countInductionStarts(pReached)))
        && removeIfNoneReachable(pReached, inductionStarts)) {
      provedByBoundingAssertions.inc();
      return Optional.empty();
    }
    if (removeIfNoneReachableFromRegion(pReached, stepTargets)) {
      provedByStepCase.inc();
      return Optional.empty();
    }

    int describedAbstractions = combineCases ? LoopPrecision.ALL_ABSTRACTIONS : 0;
    for (ARGState start : inductionStarts) {
      if (!start.isDestroyed()) {
        // the base case up to the next bound, followed by the induction steps if combined
        pReached.readdParentsOf(
            start,
            parentPrecisionWith(
                pReached,
                start,
                p -> p.withK(p.k() + 1).withDescribedAbstractions(describedAbstractions)),
            INDUCTION_PRECISION);
      }
    }
    return Optional.empty();
  }

  private static int countInductionStarts(ARGReachedSet pReached) {
    return from(pReached.asReachedSet())
        .filter(ARGState.class)
        .filter(s -> inductionStateOf(s).isInductionStart())
        .size();
  }

  @Override
  protected void printRefinerStatistics(StatisticsWriter pWriter) {
    pWriter.put(provedByBoundingAssertions).put(provedByStepCase);
  }
}
