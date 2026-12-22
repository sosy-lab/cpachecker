// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction;

import static com.google.common.base.Preconditions.checkState;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.errorprone.annotations.concurrent.LazyInit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.collect.PathCopyingPersistentTreeMap;
import org.sosy_lab.common.collect.PersistentSortedMap;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.defaults.SimpleTargetInformation;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Graphable;
import org.sosy_lab.cpachecker.core.interfaces.LoopIterationReportingState;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;
import org.sosy_lab.cpachecker.core.interfaces.Targetable;
import org.sosy_lab.cpachecker.core.interfaces.TopAbstractingState;
import org.sosy_lab.cpachecker.core.interfaces.VisitJoiningState;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.cpa.induction.InductionPrecision.LoopPrecision;
import org.sosy_lab.cpachecker.cpa.predicate.AbstractionControllingState;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.LoopStructure.Loop;

/**
 * The state of {@link InductionCPA}: how often the path arrived at each loop since the last
 * abstraction, and whether it is in the base case or in an induction step.
 */
public final class InductionState
    implements Targetable,
        Graphable,
        LoopIterationReportingState,
        AbstractionControllingState,
        TopAbstractingState,
        VisitJoiningState {

  enum Kind {
    CONCRETE,
    ABSTRACTION,
    INDUCTION_START,
    /** The precision describes no abstraction here, so the path ends without a proof. */
    CUT_OFF
  }

  private final PersistentSortedMap<Loop, Integer> arrivals;
  private final PersistentSortedMap<CFANode, Integer> abstractions;
  private final boolean inInductionStep;
  private final Kind kind;
  private final boolean atLoopHead;

  private final boolean reportsTargets;

  /** The loop head and its precision for all kinds except CONCRETE. */
  private final @Nullable CFANode loopHead;

  private final @Nullable LoopPrecision loopPrecision;

  private final ComponentAbstraction componentAbstraction;

  /**
   * The state that started the block of this state, or null in the first block. Only the
   * abstractions of an unrolling and the ends of blocks compare it, so that they merge within a
   * block but never cover a state of another path through the loops.
   */
  private final @Nullable InductionState blockStart;

  /**
   * The precision of the split that this state continues the base case after, or null. A
   * continuation ends at the bound of its precision, so it never covers a state of another one.
   */
  private final @Nullable InductionPrecision continuedPrecision;

  /**
   * Whether an abstraction in an induction step precedes this state on its path, after which the
   * path can return to another caller than the one of the call.
   */
  private final boolean followsAbstractionInInductionStep;

  /** Whether another component of the composite state violates the property. */
  private final boolean violatesProperty;

  /** The state of the same block that this state was merged into, or null. */
  private @Nullable InductionState mergedInto = null;

  private @LazyInit int hashCache = 0;
  private @LazyInit @Nullable PartitionKey partitionKey = null;

  /**
   * The arrivals and the phase, which states must share to cover each other. The hash is computed
   * once, because the reached set looks it up for every new state.
   */
  private record PartitionKey(
      PersistentSortedMap<Loop, Integer> arrivals, boolean inInductionStep, int hash) {

    @Override
    public boolean equals(Object pOther) {
      return pOther instanceof PartitionKey other
          && hash == other.hash
          && inInductionStep == other.inInductionStep
          && arrivals.equals(other.arrivals);
    }

    @Override
    public int hashCode() {
      return hash;
    }
  }

  private InductionState(
      PersistentSortedMap<Loop, Integer> pArrivals,
      PersistentSortedMap<CFANode, Integer> pAbstractions,
      boolean pInInductionStep,
      Kind pKind,
      boolean pAtLoopHead,
      boolean pReportsTargets,
      @Nullable CFANode pLoopHead,
      @Nullable LoopPrecision pLoopPrecision,
      ComponentAbstraction pComponentAbstraction,
      @Nullable InductionState pBlockStart,
      @Nullable InductionPrecision pContinuedPrecision,
      boolean pPredecessorFollowsAbstractionInInductionStep,
      boolean pViolatesProperty) {
    arrivals = pArrivals;
    abstractions = pAbstractions;
    inInductionStep = pInInductionStep;
    kind = pKind;
    atLoopHead = pAtLoopHead;
    reportsTargets = pReportsTargets;
    loopHead = pLoopHead;
    loopPrecision = pLoopPrecision;
    componentAbstraction = pComponentAbstraction;
    blockStart = pBlockStart;
    continuedPrecision = pContinuedPrecision;
    followsAbstractionInInductionStep =
        pPredecessorFollowsAbstractionInInductionStep || (isAbstraction() && inInductionStep);
    violatesProperty = pViolatesProperty;
  }

  static InductionState initial(ComponentAbstraction pComponentAbstraction) {
    return new InductionState(
        PathCopyingPersistentTreeMap.of(),
        PathCopyingPersistentTreeMap.of(),
        false,
        Kind.CONCRETE,
        false,
        true,
        null,
        null,
        pComponentAbstraction,
        null,
        null,
        false,
        false);
  }

  InductionState concrete(
      PersistentSortedMap<Loop, Integer> pArrivals, boolean pAtLoopHead, boolean pReportsTargets) {
    return new InductionState(
        pArrivals,
        abstractions,
        inInductionStep,
        Kind.CONCRETE,
        pAtLoopHead,
        pReportsTargets,
        null,
        null,
        componentAbstraction,
        blockStartOfSuccessors(),
        continuedPrecision,
        followsAbstractionInInductionStep,
        false);
  }

  /** The base case after the split at a loop head, next to the induction start. */
  InductionState continuation(
      PersistentSortedMap<Loop, Integer> pArrivals,
      boolean pReportsTargets,
      InductionPrecision pPrecision) {
    return new InductionState(
        pArrivals,
        abstractions,
        inInductionStep,
        Kind.CONCRETE,
        true,
        pReportsTargets,
        null,
        null,
        componentAbstraction,
        blockStartOfSuccessors(),
        pPrecision,
        followsAbstractionInInductionStep,
        false);
  }

  /**
   * An abstraction at the given loop head. It restarts the counters of the loops of the head, and
   * the start of an induction step restarts all counters. The other loops keep counting, so that an
   * abstraction of an inner loop does not delay the abstraction of the outer loop, and an induction
   * step reaches the arrival that checks the property for every loop, as the arrivals since the
   * start of the step count in native k-induction.
   */
  InductionState abstraction(
      CFANode pLoopHead,
      Set<Loop> pLoops,
      LoopPrecision pLoopPrecision,
      InductionPrecision pPrecision,
      boolean pStartsInductionStep,
      boolean pReportsTargets) {
    PersistentSortedMap<Loop, Integer> remainingArrivals = PathCopyingPersistentTreeMap.of();
    if (!pStartsInductionStep) {
      remainingArrivals = arrivals;
      for (Loop loop : pLoops) {
        remainingArrivals = remainingArrivals.removeAndCopy(loop);
      }
      if (successorsInFirstBlock()) {
        // from now on, the concrete first arrival at a loop does not count
        for (Map.Entry<Loop, Integer> entry : arrivals.entrySet()) {
          if (remainingArrivals.containsKey(entry.getKey())
              && pPrecision.get(entry.getKey()).concreteFirstArrival()) {
            remainingArrivals =
                entry.getValue() > 1
                    ? remainingArrivals.putAndCopy(entry.getKey(), entry.getValue() - 1)
                    : remainingArrivals.removeAndCopy(entry.getKey());
          }
        }
      }
    }
    // Only finite stacks need the index, and counting it otherwise prevents merges and coverage.
    boolean countsAbstractions =
        pLoopPrecision.describedAbstractions() != LoopPrecision.ALL_ABSTRACTIONS;
    return new InductionState(
        remainingArrivals,
        countsAbstractions
            ? abstractions.putAndCopy(pLoopHead, getAbstractionIndex(pLoopHead) + 1)
            : abstractions,
        pStartsInductionStep || pLoopPrecision.induction(),
        pStartsInductionStep ? Kind.INDUCTION_START : Kind.ABSTRACTION,
        true,
        pReportsTargets,
        pLoopHead,
        pLoopPrecision,
        componentAbstraction,
        blockStartOfSuccessors(),
        null,
        followsAbstractionInInductionStep,
        false);
  }

  InductionState cutOff(
      PersistentSortedMap<Loop, Integer> pArrivals,
      CFANode pLoopHead,
      LoopPrecision pLoopPrecision,
      boolean pReportsTargets) {
    return new InductionState(
        pArrivals,
        abstractions,
        inInductionStep,
        Kind.CUT_OFF,
        true,
        pReportsTargets,
        pLoopHead,
        pLoopPrecision,
        componentAbstraction,
        blockStartOfSuccessors(),
        continuedPrecision,
        followsAbstractionInInductionStep,
        false);
  }

  /** This state, marked as a violation of the property by another component. */
  InductionState violatingProperty() {
    return new InductionState(
        arrivals,
        abstractions,
        inInductionStep,
        kind,
        atLoopHead,
        reportsTargets,
        loopHead,
        loopPrecision,
        componentAbstraction,
        blockStart,
        continuedPrecision,
        followsAbstractionInInductionStep,
        true);
  }

  private @Nullable InductionState blockStartOfSuccessors() {
    return isAbstraction() ? this : blockStart;
  }

  /** Whether the state continues the base case after an induction start. */
  boolean continuesBaseCase() {
    return continuedPrecision != null;
  }

  /** Whether the successors lie in the first block, before any abstraction on the path. */
  boolean successorsInFirstBlock() {
    return blockStartOfSuccessors() == null;
  }

  /** Whether the state is at a head of a loop. */
  public boolean isAtLoopHead() {
    return atLoopHead;
  }

  /** Whether both states lie in the block of the same abstraction. */
  boolean isInSameBlock(InductionState pOther) {
    return blockStart == pOther.blockStart;
  }

  /** Whether this state was merged into the given state of its block. */
  boolean wasMergedInto(InductionState pOther) {
    return isInSameBlock(pOther) && mergedInto == pOther;
  }

  void setMergedInto(InductionState pOther) {
    mergedInto = pOther;
  }

  public boolean isAbstraction() {
    return kind == Kind.ABSTRACTION || kind == Kind.INDUCTION_START;
  }

  public boolean isInductionStart() {
    return kind == Kind.INDUCTION_START;
  }

  public boolean isCutOff() {
    return kind == Kind.CUT_OFF;
  }

  public boolean isInInductionStep() {
    return inInductionStep;
  }

  public boolean followsAbstractionInInductionStep() {
    return followsAbstractionInInductionStep;
  }

  /** Whether the state violates the property, in contrast to a cut-off. */
  public boolean violatesProperty() {
    return violatesProperty;
  }

  boolean reportsTargets() {
    return reportsTargets;
  }

  PersistentSortedMap<Loop, Integer> getArrivals() {
    return arrivals;
  }

  /** The number of abstractions at the given loop head on the path. */
  public int getAbstractionIndex(CFANode pLoopHead) {
    return abstractions.getOrDefault(pLoopHead, 0);
  }

  /** The loop head of an abstraction or a cut-off. */
  public CFANode getLoopHead() {
    checkState(loopHead != null, "State %s is not at an abstraction or cut-off", this);
    return loopHead;
  }

  /** The precision of the loop of an abstraction or a cut-off at the time it was created. */
  public LoopPrecision getLoopPrecision() {
    checkState(loopPrecision != null, "State %s is not at an abstraction or cut-off", this);
    return loopPrecision;
  }

  /** Whether the successors of this state report the targets they reach. */
  boolean successorsReportTargets(InductionPrecision pPrecision) {
    if (!inInductionStep) {
      return true;
    }
    // At least k, since a refinement can lower the k of a loop below the counter of a path.
    for (Map.Entry<Loop, Integer> entry : arrivals.entrySet()) {
      if (entry.getValue() >= pPrecision.get(entry.getKey()).k()) {
        return true;
      }
    }
    return false;
  }

  @Override
  public Optional<Boolean> shouldComputeAbstraction() {
    return atLoopHead ? Optional.of(isAbstraction()) : Optional.empty();
  }

  @Override
  public Optional<AbstractState> topStateOf(ConfigurableProgramAnalysis pCpa, CFANode pLocation)
      throws InterruptedException {
    boolean abstracts =
        switch (kind) {
          case ABSTRACTION, INDUCTION_START ->
              componentAbstraction.abstractsToTop(pCpa, inInductionStep);
          case CONCRETE, CUT_OFF -> false;
        };
    return abstracts
        ? Optional.of(pCpa.getInitialState(pLocation, StateSpacePartition.getDefaultPartition()))
        : Optional.empty();
  }

  /**
   * An induction start and an abstraction in an induction step join the states at the visits of the
   * loop head since the last abstraction there, but not before the start of the step.
   */
  @Override
  public ImmutableList<AbstractState> earlierVisits(AbstractState pFullState) {
    if (!isAbstraction() || !inInductionStep || !componentAbstraction.joinsAny()) {
      return ImmutableList.of();
    }
    ARGState argState = AbstractStates.extractStateByType(pFullState, ARGState.class);
    checkState(argState != null, "Joining the visits of a loop head needs the ARG");
    ImmutableList<AbstractState> visits =
        LoopHeadVisits.sinceLastAbstraction(argState, getLoopHead());
    if (!visits.isEmpty()) {
      componentAbstraction.statistics().joinedVisits.setNextValue(visits.size() + 1);
    }
    return visits;
  }

  @Override
  public Optional<AbstractState> join(
      ConfigurableProgramAnalysis pCpa,
      List<AbstractState> pStates,
      Precision pPrecision,
      CFANode pLocation)
      throws CPAException, InterruptedException {
    return componentAbstraction.joins(pCpa)
        ? Optional.of(componentAbstraction.join(pCpa, pStates, pPrecision, pLocation))
        : Optional.empty();
  }

  @Override
  public boolean isTarget() {
    return kind == Kind.CUT_OFF;
  }

  @Override
  public Set<TargetInformation> getTargetInformation() {
    checkState(isTarget());
    return SimpleTargetInformation.singleton(
        "precision describes no abstraction of loop head " + loopHead);
  }

  @Override
  public int getIteration(Loop pLoop) {
    return arrivals.getOrDefault(pLoop, 0);
  }

  @Override
  public int getDeepestIteration() {
    int deepest = 0;
    for (int count : arrivals.values()) {
      deepest = Math.max(deepest, count);
    }
    return deepest;
  }

  @Override
  public Set<Loop> getDeepestIterationLoops() {
    int deepest = getDeepestIteration();
    ImmutableSet.Builder<Loop> loops = ImmutableSet.builder();
    for (Map.Entry<Loop, Integer> entry : arrivals.entrySet()) {
      if (entry.getValue() == deepest) {
        loops.add(entry.getKey());
      }
    }
    return loops.build();
  }

  @Override
  public Object getPartitionKey() {
    PartitionKey key = partitionKey;
    if (key == null) {
      key =
          new PartitionKey(
              arrivals, inInductionStep, 31 * hashOf(arrivals) + Boolean.hashCode(inInductionStep));
      partitionKey = key;
    }
    return key;
  }

  /**
   * A hash of the counters that separates small counts, unlike {@link Map#hashCode}, which adds up
   * the entries.
   */
  private static int hashOf(PersistentSortedMap<?, Integer> pCounters) {
    int hash = 1;
    for (Map.Entry<?, Integer> entry : pCounters.entrySet()) {
      hash = 31 * (31 * hash + entry.getKey().hashCode()) + entry.getValue();
    }
    return hash;
  }

  @Override
  public String toDOTLabel() {
    return kind + (inInductionStep ? " (induction step)" : "") + " " + arrivals.values();
  }

  @Override
  public boolean shouldBeHighlighted() {
    return false;
  }

  @Override
  public boolean equals(Object pOther) {
    if (this == pOther) {
      return true;
    }
    return pOther instanceof InductionState other
        && hashCode() == other.hashCode()
        && inInductionStep == other.inInductionStep
        && kind == other.kind
        && atLoopHead == other.atLoopHead
        && reportsTargets == other.reportsTargets
        && violatesProperty == other.violatesProperty
        && arrivals.equals(other.arrivals)
        && abstractions.equals(other.abstractions)
        && Objects.equals(loopHead, other.loopHead)
        && Objects.equals(loopPrecision, other.loopPrecision)
        && Objects.equals(continuedPrecision, other.continuedPrecision);
  }

  @Override
  public int hashCode() {
    if (hashCache == 0) {
      hashCache =
          Objects.hash(
              hashOf(arrivals),
              hashOf(abstractions),
              inInductionStep,
              kind,
              atLoopHead,
              reportsTargets,
              violatesProperty,
              loopHead,
              loopPrecision,
              continuedPrecision);
    }
    return hashCache;
  }

  @Override
  public String toString() {
    return "InductionState{"
        + kind
        + (inInductionStep ? ", induction step" : "")
        + ", arrivals="
        + arrivals
        + ", abstractions="
        + abstractions
        + "}";
  }
}
