// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multiset;
import java.io.PrintStream;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.ClassOption;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.defaults.AbstractCPA;
import org.sosy_lab.cpachecker.core.defaults.AutomaticCPAFactory;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.CPAFactory;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.MergeOperator;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.interfaces.StatisticsProvider;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.util.LoopStructure;
import org.sosy_lab.cpachecker.util.automaton.TargetLocationProviderImpl;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;

/**
 * Decides at which arrival at a loop head the predicate analysis abstracts, and whether an
 * abstraction starts an induction step, following a precision per loop. A refiner can therefore
 * simulate different algorithms (BMC, k-induction, IMC, ISMC, PDR, predicate analysis) by the
 * precision it chooses.
 */
@Options(prefix = "cpa.induction")
public class InductionCPA extends AbstractCPA implements StatisticsProvider, Statistics {

  @Option(
      secure = true,
      description =
          "initial number of arrivals at a head of a loop after which the next arrival abstracts")
  private int k = 0;

  @Option(
      secure = true,
      description =
          "initially start an induction step at every abstraction of a loop in the base case")
  private boolean induction = false;

  @Option(
      secure = true,
      description =
          "initial number of abstractions of a loop head that the predicate precision describes,"
              + " -1 for all. A path ends without proof at the first abstraction that is not"
              + " described.")
  private int describedAbstractions = LoopPrecision.ALL_ABSTRACTIONS;

  @Option(
      secure = true,
      description = "initially forbid that abstractions of the same loop cover each other")
  private boolean unrolling = false;

  @Option(
      secure = true,
      description =
          "explore nothing if no target location of the specification is reachable, as native"
              + " BMC, k-induction, IMC and ISMC do")
  private boolean skipWithoutTargetLocations = false;

  @Option(
      secure = true,
      description =
          "CPAs (as in CompositeCPA.cpas) that every abstraction at a loop head abstracts to top,"
              + " i.e., to their initial state at the loop head")
  @ClassOption(packagePrefix = "org.sosy_lab.cpachecker")
  private List<Class<? extends ConfigurableProgramAnalysis>> abstractedCPAs = ImmutableList.of();

  @Option(
      secure = true,
      description =
          "CPAs (as in CompositeCPA.cpas) that every abstraction in an induction step also"
              + " abstracts to top, e.g., the callstack for an arbitrary calling context")
  @ClassOption(packagePrefix = "org.sosy_lab.cpachecker")
  private List<Class<? extends ConfigurableProgramAnalysis>> inductionStepCPAs = ImmutableList.of();

  @Option(
      secure = true,
      description =
          "CPAs (as in CompositeCPA.cpas) whose state at an induction start and at every"
              + " abstraction in an induction step is the join of their states at the visits of"
              + " the loop head since the last abstraction there, but not before the start of the"
              + " step. The predicate analysis joins the abstractions of the visits with its"
              + " precision. Another CPA joins two states that it cannot join to its initial state"
              + " at the loop head.")
  @ClassOption(packagePrefix = "org.sosy_lab.cpachecker")
  private List<Class<? extends ConfigurableProgramAnalysis>> joinedCPAs = ImmutableList.of();

  private final LoopStructure loopStructure;
  private final ComponentAbstraction componentAbstraction;
  private final InductionTransferRelation transferRelation;

  public static CPAFactory factory() {
    return AutomaticCPAFactory.forType(InductionCPA.class);
  }

  private InductionCPA(
      Configuration pConfig,
      CFA pCfa,
      LogManager pLogger,
      ShutdownNotifier pShutdownNotifier,
      Specification pSpecification)
      throws InvalidConfigurationException {
    super("sep", "sep", new InductionDomain(), null);
    pConfig.inject(this);
    loopStructure = loopStructureOf(pCfa);
    boolean exploresNothing =
        skipWithoutTargetLocations
            && new TargetLocationProviderImpl(pShutdownNotifier, pLogger, pCfa)
                .tryGetAutomatonTargetLocations(pCfa.getMainFunction(), pSpecification)
                .isEmpty();
    transferRelation = new InductionTransferRelation(loopStructure, exploresNothing);
    if (!Collections.disjoint(joinedCPAs, abstractedCPAs)
        || !Collections.disjoint(joinedCPAs, inductionStepCPAs)) {
      throw new InvalidConfigurationException(
          "cpa.induction.joinedCPAs must not contain a CPA that the abstractions abstract to top");
    }
    componentAbstraction =
        new ComponentAbstraction(
            ImmutableSet.copyOf(abstractedCPAs),
            ImmutableSet.copyOf(inductionStepCPAs),
            ImmutableSet.copyOf(joinedCPAs),
            new ComponentAbstraction.JoinStatistics());
  }

  @Override
  public InductionTransferRelation getTransferRelation() {
    return transferRelation;
  }

  private static LoopStructure loopStructureOf(CFA pCfa) throws InvalidConfigurationException {
    return pCfa.getLoopStructure()
        .orElseThrow(() ->
            new InvalidConfigurationException("InductionCPA needs the loop structure of the CFA"));
  }

  @Override
  public PrecisionAdjustment getPrecisionAdjustment() {
    return InductionPrecisionAdjustment.INSTANCE;
  }

  @Override
  public MergeOperator getMergeOperator() {
    return (state1, state2, _) -> mergeInBlock(state1, state2);
  }

  /**
   * Merge-sep that remembers the state of the same block that the first state was merged into, as
   * only this state covers the end of a block or an abstraction of an unrolling.
   */
  private static AbstractState mergeInBlock(AbstractState pState1, AbstractState pState2) {
    InductionState state1 = (InductionState) pState1;
    InductionState state2 = (InductionState) pState2;
    if (state1.isInSameBlock(state2)) {
      state1.setMergedInto(state2);
    }
    return pState2;
  }

  @Override
  public AbstractState getInitialState(CFANode pNode, StateSpacePartition pPartition) {
    return InductionState.initial(componentAbstraction);
  }

  @Override
  public Precision getInitialPrecision(CFANode pNode, StateSpacePartition pPartition) {
    return InductionPrecision.uniform(
        loopStructure.getAllLoops(),
        new LoopPrecision(
            k, induction, describedAbstractions, unrolling, /* concreteFirstArrival= */ false));
  }

  @Override
  public void collectStatistics(Collection<Statistics> pStatsCollection) {
    pStatsCollection.add(this);
  }

  @Override
  public void printStatistics(PrintStream pOut, Result pResult, UnmodifiableReachedSet pReached) {
    ComponentAbstraction.JoinStatistics joinStatistics = componentAbstraction.statistics();
    StatisticsWriter writer =
        StatisticsWriter.writingStatisticsTo(pOut)
            .put(transferRelation.abstractions)
            .put(transferRelation.inductionStarts)
            .put(transferRelation.earlyInductionSteps)
            .put(transferRelation.cutOffs)
            .put(transferRelation.suppressedTargets)
            .put(joinStatistics.joinedVisits)
            .beginLevel();
    for (Multiset.Entry<String> cpa : joinStatistics.joinsToInitialState.entrySet()) {
      writer.put("of " + cpa.getElement() + " to its initial state", cpa.getCount());
    }
  }

  @Override
  public @Nullable String getName() {
    return "InductionCPA";
  }
}
