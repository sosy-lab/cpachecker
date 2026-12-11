// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2023 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.terminationviamemory;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.sosy_lab.cpachecker.core.defaults.SimpleTargetInformation;
import org.sosy_lab.cpachecker.core.interfaces.AbstractQueryableState;
import org.sosy_lab.cpachecker.core.interfaces.Graphable;
import org.sosy_lab.cpachecker.core.interfaces.Targetable;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonState;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap;

/**
 * Tracks already seen states at loop-head locations and within the same call-stack. In the
 * following documentation, a loop-head is given by the location and call-stack.
 */
public class TerminationToReachState implements Graphable, AbstractQueryableState, Targetable {
  private static final ImmutableSet<TargetInformation> TERMINATION_PROPERTY =
      SimpleTargetInformation.singleton("termination");

  private boolean isTarget;

  /**
   * For every loop-head (i.e. given by location and call-stack), it maps the number of unrollings
   * of the loop to the SSA indices of the variables at that visit of the loop head.
   */
  private final ImmutableMap<ProgramCounter, ImmutableMap<Integer, SSAMap>> storedValues;

  /**
   * For every loop-head (given by location and call-stack), we track how many times have we passed
   * it in the abstract graph until reaching this state.
   */
  private final ImmutableMap<ProgramCounter, Integer> numberOfIterations;

  /**
   * For every loop-head (given by location and call-stack), we track the path formula until
   * reaching this abstract state. This is the part inside the loop, i.e. the loop iterations.
   */
  private final ImmutableMap<ProgramCounter, PathFormula> pathFormulaForIteration;

  /**
   * The path formula until the previous visit of the loop head of this abstract state, i.e., the
   * part before the last loop iteration.
   */
  private final Optional<PathFormula> pathFormulaForPrefix;

  /**
   * For every loop-head (given by location and call-stack), the path formula until its most recent
   * visit.
   */
  private final ImmutableMap<ProgramCounter, PathFormula> pathFormulaAtLastVisit;

  /**
   * For every loop-head (given by location and call-stack), the path formula from its most recent
   * visit until the most recent visit of any loop head. It is empty if no loop head was visited in
   * between.
   */
  private final ImmutableMap<ProgramCounter, PathFormula> pathFormulaSinceLastVisit;

  /**
   * We collect transition invariants that hold for previous iteration formulas at this abstract
   * state. If the transition invariant does not hold in another branch, we weaken it with another
   * candidate transition invariant. This set represents a conjunction of all possible transition
   * invariants at this location.
   *
   * <p>Every element is a transition invariant of the loop at this abstract state, i.e., it was
   * established with a fix-point check, because an abstract state with transition invariants covers
   * the next visit of its loop head. Transition predicates that are only inductive for the last
   * iteration, without a fix-point, belong to {@link #transitionPredicates} only.
   */
  private final ImmutableSet<PartitionedRelationFormula> transitionInvariants;

  /** Available transition predicates to use. */
  private final ImmutableSet<PartitionedRelationFormula> transitionPredicates;

  /**
   * Whether the transition invariants of this abstract state form a fix-point for the loop head of
   * this abstract state, i.e., a transition invariant that was checked for this loop with a
   * fix-point check. Only then, the abstract state may cover the next visit of its loop head.
   * Transition invariants that are only kept without a fix-point (e.g., the inductive transition
   * predicates for the witness) must not cover other states.
   */
  private final boolean isFixPoint;

  private final Optional<PathFormula> pathFormulaFull;
  private final PathSequence pathSequence;

  /** The visits of loop heads on the path to this abstract state, in the order of the path. */
  private final ImmutableList<LoopHeadVisit> loopHeadVisits;

  private final int numberOfTargetStateVisitsBeforeInfiniteLoop;

  public TerminationToReachState(
      ImmutableMap<ProgramCounter, ImmutableMap<Integer, SSAMap>> pStoredValues,
      ImmutableMap<ProgramCounter, Integer> pNumberOfIterations,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaForIteration,
      Optional<PathFormula> pPathFormulaForPrefix,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaAtLastVisit,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaSinceLastVisit,
      Optional<PathFormula> pPathFormulaFull,
      PathSequence pPathSequence,
      ImmutableList<LoopHeadVisit> pLoopHeadVisits,
      ImmutableSet<PartitionedRelationFormula> pTransitionInvariants,
      ImmutableSet<PartitionedRelationFormula> pAvailableTransitionPredicates) {
    this(
        pStoredValues,
        pNumberOfIterations,
        pPathFormulaForIteration,
        pPathFormulaForPrefix,
        pPathFormulaAtLastVisit,
        pPathFormulaSinceLastVisit,
        pPathFormulaFull,
        pPathSequence,
        pLoopHeadVisits,
        pTransitionInvariants,
        pAvailableTransitionPredicates,
        /* pIsFixPoint= */ false);
  }

  /**
   * Creates an abstract state whose transition invariants form a fix-point for its loop head if
   * {@code pIsFixPoint} is true, see {@link #isFixPoint()}.
   */
  public TerminationToReachState(
      ImmutableMap<ProgramCounter, ImmutableMap<Integer, SSAMap>> pStoredValues,
      ImmutableMap<ProgramCounter, Integer> pNumberOfIterations,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaForIteration,
      Optional<PathFormula> pPathFormulaForPrefix,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaAtLastVisit,
      ImmutableMap<ProgramCounter, PathFormula> pPathFormulaSinceLastVisit,
      Optional<PathFormula> pPathFormulaFull,
      PathSequence pPathSequence,
      ImmutableList<LoopHeadVisit> pLoopHeadVisits,
      ImmutableSet<PartitionedRelationFormula> pTransitionInvariants,
      ImmutableSet<PartitionedRelationFormula> pAvailableTransitionPredicates,
      boolean pIsFixPoint) {
    checkArgument(
        !pIsFixPoint || !pTransitionInvariants.isEmpty(),
        "A fix-point needs a transition invariant");

    storedValues = pStoredValues;
    numberOfIterations = pNumberOfIterations;
    pathFormulaForIteration = pPathFormulaForIteration;
    pathFormulaForPrefix = pPathFormulaForPrefix;
    pathFormulaAtLastVisit = pPathFormulaAtLastVisit;
    pathFormulaSinceLastVisit = pPathFormulaSinceLastVisit;
    pathFormulaFull = pPathFormulaFull;
    pathSequence = pPathSequence;
    loopHeadVisits = pLoopHeadVisits;
    isTarget = false;
    transitionInvariants = pTransitionInvariants;
    transitionPredicates = pAvailableTransitionPredicates;
    isFixPoint = pIsFixPoint;
    numberOfTargetStateVisitsBeforeInfiniteLoop = 0;
  }

  public TerminationToReachState(int pNumberOfTargetStateVisitsBeforeInfiniteLoop) {
    storedValues = ImmutableMap.of();
    numberOfIterations = ImmutableMap.of();
    pathFormulaForIteration = ImmutableMap.of();
    pathFormulaForPrefix = Optional.empty();
    pathFormulaAtLastVisit = ImmutableMap.of();
    pathFormulaSinceLastVisit = ImmutableMap.of();
    pathFormulaFull = Optional.empty();
    pathSequence = PathSequence.empty();
    loopHeadVisits = ImmutableList.of();
    isTarget = false;
    transitionInvariants = ImmutableSet.of();
    transitionPredicates = ImmutableSet.of();
    isFixPoint = false;
    numberOfTargetStateVisitsBeforeInfiniteLoop = pNumberOfTargetStateVisitsBeforeInfiniteLoop;
  }

  public int getNumberOfIterationsAtLoopHead(ProgramCounter pProgramCounter) {
    if (numberOfIterations.containsKey(pProgramCounter)) {
      return numberOfIterations.get(pProgramCounter);
    }
    return 0;
  }

  public ImmutableMap<ProgramCounter, Integer> getNumberOfIterations() {
    return numberOfIterations;
  }

  public ImmutableMap<ProgramCounter, ImmutableMap<Integer, SSAMap>> getStoredValues() {
    return storedValues;
  }

  public ImmutableMap<ProgramCounter, PathFormula> getPathFormulasForIteration() {
    return pathFormulaForIteration;
  }

  public Optional<PathFormula> getPathFormulasForPrefix() {
    return pathFormulaForPrefix;
  }

  public ImmutableMap<ProgramCounter, PathFormula> getPathFormulaAtLastVisit() {
    return pathFormulaAtLastVisit;
  }

  public ImmutableMap<ProgramCounter, PathFormula> getPathFormulaSinceLastVisit() {
    return pathFormulaSinceLastVisit;
  }

  public Optional<PathFormula> getPathFormulaFull() {
    return pathFormulaFull;
  }

  public PathSequence getPathSequence() {
    return pathSequence;
  }

  public ImmutableList<LoopHeadVisit> getLoopHeadVisits() {
    return loopHeadVisits;
  }

  /**
   * A visit of a loop head on the path to an abstract state.
   *
   * @param loopHead the program counter of the loop head
   * @param pathIndex the position of the loop head in the path sequence
   * @param block the path formula from the previous visit of any loop head to this visit
   * @param transitionInvariants the transition invariants of the abstract state of this visit
   * @param cycleAutomatonStates the states at this visit of the automata that contain a cycle,
   *     e.g., of a non-termination witness
   */
  public record LoopHeadVisit(
      ProgramCounter loopHead,
      int pathIndex,
      PathFormula block,
      ImmutableSet<PartitionedRelationFormula> transitionInvariants,
      ImmutableList<AutomatonState> cycleAutomatonStates) {

    LoopHeadVisit withTransitionInvariants(
        ImmutableSet<PartitionedRelationFormula> pTransitionInvariants) {
      return new LoopHeadVisit(
          loopHead, pathIndex, block, pTransitionInvariants, cycleAutomatonStates);
    }

    /**
     * Whether a path from the given earlier visit to this visit goes around the cycle of every
     * automaton with a cycle, such that it can be repeated forever along the cycles.
     */
    boolean completesAutomatonCyclesSince(LoopHeadVisit pEarlier) {
      for (int i = 0; i < cycleAutomatonStates.size(); i++) {
        AutomatonState earlier = pEarlier.cycleAutomatonStates.get(i);
        AutomatonState current = cycleAutomatonStates.get(i);
        // The automaton returns to a state with more transitions only along its cycle
        if (!earlier.getInternalStateName().equals(current.getInternalStateName())
            || earlier.getMatches() >= current.getMatches()) {
          return false;
        }
      }
      return true;
    }
  }

  public void makeTarget() {
    isTarget = true;
  }

  public int getNumberOfTargetStateVisitsBeforeInfiniteLoop() {
    return numberOfTargetStateVisitsBeforeInfiniteLoop;
  }

  public ImmutableSet<PartitionedRelationFormula> getTransitionInvariants() {
    return transitionInvariants;
  }

  public ImmutableSet<PartitionedRelationFormula> getTransitionPredicates() {
    return transitionPredicates;
  }

  /**
   * Returns whether the transition invariants of this abstract state were proven to be a fix-point
   * for its loop head, such that this abstract state may cover the next visit of its loop head.
   */
  public boolean isFixPoint() {
    return isFixPoint;
  }

  @Override
  public int hashCode() {
    return Objects.hash(transitionInvariants, isTarget);
  }

  @Override
  public boolean isTarget() {
    return isTarget;
  }

  @Override
  public Set<TargetInformation> getTargetInformation() {
    checkState(isTarget);
    return TERMINATION_PROPERTY;
  }

  @Override
  public String toString() {
    return "TerminationState{transitionPredicates=["
        + getReadableTransitionInvariants()
        + "]"
        + '}';
  }

  @Override
  public boolean equals(Object pOther) {
    if (this == pOther) {
      return true;
    }
    return pOther instanceof TerminationToReachState other
        && transitionInvariants.equals(other.getTransitionInvariants())
        && !transitionInvariants.isEmpty()
        && !other.getTransitionInvariants().isEmpty()
        && isFixPoint == other.isFixPoint()
        && isTarget == other.isTarget();
  }

  private String getReadableTransitionInvariants() {
    StringBuilder sb = new StringBuilder();
    for (PartitionedRelationFormula transInv : transitionInvariants) {
      sb.append(transInv.getFormula());
    }
    return sb.toString();
  }

  @Override
  public String toDOTLabel() {
    return "Transition Predicates:\n" + getReadableTransitionInvariants().replace(", ", "\n");
  }

  @Override
  public boolean shouldBeHighlighted() {
    return false;
  }

  @Override
  public String getCPAName() {
    return "TerminationToReachCPA";
  }
}
