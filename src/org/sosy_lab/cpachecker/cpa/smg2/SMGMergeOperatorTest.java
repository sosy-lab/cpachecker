// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.smg2;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.math.BigInteger;
import java.util.Optional;
import org.junit.Test;
import org.sosy_lab.cpachecker.cfa.types.c.CPointerType;
import org.sosy_lab.cpachecker.cfa.types.c.CType;
import org.sosy_lab.cpachecker.cpa.smg2.SMGOptions.SMGMergeOptions.MergePolicy;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.SymbolicValueFactory;
import org.sosy_lab.cpachecker.cpa.value.type.NumericValue;
import org.sosy_lab.cpachecker.cpa.value.type.Value;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.smg.graph.SMGObject;
import org.sosy_lab.cpachecker.util.smg.graph.SMGSinglyLinkedListSegment;
import org.sosy_lab.cpachecker.util.smg.graph.SMGTargetSpecifier;
import org.sosy_lab.cpachecker.util.smg.join.SMGMergeStatus;
import org.sosy_lab.cpachecker.util.smg.util.EitherMergedStateAndMergeStatusOrFailureInfo;

/**
 * Tests that the merge operator returns a merged state if and only if the merge policy of the new
 * successor state allows the merge status of the merge. In all other cases, the state from the
 * reached-set has to be returned unchanged.
 *
 * <p>All states consist of stack variables that each point to an abstracted singly-linked list that
 * ends in 0. The merge status depends only on the minimum lengths of the lists: equal lengths are
 * isomorph, a list with a larger minimum length is entailed in a list with a smaller one, and two
 * variables with opposing entailment are incomparable.
 *
 * <p>The only exception are the tests with concrete lists. They check that the merge operator
 * applies the list abstraction to both states and tries again after a failed merge.
 */
public class SMGMergeOperatorTest extends SMGCPATest0 {

  private static final String VARIABLE_1 = "list1";
  private static final String VARIABLE_2 = "list2";

  private static final ImmutableMap<MergePolicy, ImmutableSet<SMGMergeStatus>>
      ALLOWED_MERGE_STATUS =
          ImmutableMap.of(
              MergePolicy.SEP,
              ImmutableSet.of(),
              MergePolicy.ISOMORPHISM_ONLY,
              ImmutableSet.of(SMGMergeStatus.EQUAL),
              MergePolicy.ENTAILMENT,
              ImmutableSet.of(
                  SMGMergeStatus.EQUAL,
                  SMGMergeStatus.LEFT_ENTAILED_IN_RIGHT,
                  SMGMergeStatus.RIGHT_ENTAILED_IN_LEFT),
              MergePolicy.MERGE,
              ImmutableSet.copyOf(SMGMergeStatus.values()));

  @Test
  public void mergePolicyAllowsMergeStatusTest() {
    for (MergePolicy policy : MergePolicy.values()) {
      for (SMGMergeStatus status : SMGMergeStatus.values()) {
        assertWithMessage("Policy %s with merge status %s", policy, status)
            .that(policy.allowsMergeStatus(status))
            .isEqualTo(ALLOWED_MERGE_STATUS.get(policy).contains(status));
      }
    }
  }

  @Test
  public void isomorphicStatesAreMergedWithAllPoliciesExceptSepTest()
      throws CPAException, InterruptedException {
    assertMergeOperatorResult(
        SMGMergeStatus.EQUAL,
        stateWithListsOfMinLength(2),
        stateWithListsOfMinLength(2),
        ImmutableList.of(2));
  }

  @Test
  public void newStateEntailedInReachedStateIsMergedWithEntailmentAndMergePolicyTest()
      throws CPAException, InterruptedException {
    assertMergeOperatorResult(
        SMGMergeStatus.LEFT_ENTAILED_IN_RIGHT,
        stateWithListsOfMinLength(3),
        stateWithListsOfMinLength(2),
        ImmutableList.of(2));
  }

  @Test
  public void reachedStateEntailedInNewStateIsMergedWithEntailmentAndMergePolicyTest()
      throws CPAException, InterruptedException {
    assertMergeOperatorResult(
        SMGMergeStatus.RIGHT_ENTAILED_IN_LEFT,
        stateWithListsOfMinLength(2),
        stateWithListsOfMinLength(3),
        ImmutableList.of(2));
  }

  @Test
  public void incomparableStatesAreMergedOnlyWithMergePolicyTest()
      throws CPAException, InterruptedException {
    assertMergeOperatorResult(
        SMGMergeStatus.INCOMPARABLE,
        stateWithListsOfMinLength(2, 3),
        stateWithListsOfMinLength(3, 2),
        ImmutableList.of(2, 2));
  }

  /** The policy of the state from the reached-set must not enable a merge. */
  @Test
  public void mergePolicyOfReachedStateIsIgnoredTest() throws CPAException, InterruptedException {
    SMGState newState = stateWithListsOfMinLength(2);
    SMGState reachedState = stateWithListsOfMinLength(2);
    setMergePolicy(reachedState, MergePolicy.MERGE);

    assertThat(mergeOp.merge(newState, reachedState, null)).isSameInstanceAs(reachedState);
  }

  @Test
  public void statesWithDistinctVariablesAreNotMergedTest()
      throws CPAException, InterruptedException {
    SMGState newState = stateWithListsOfMinLength(2);
    SMGState reachedState = stateWithListsOfMinLength(2, 2);
    setMergePolicy(newState, MergePolicy.MERGE);

    assertThat(mergeOp.merge(newState, reachedState, null)).isSameInstanceAs(reachedState);
  }

  /**
   * The merged state covers the new state for merge status EQUAL and LEFT_ENTAILED_IN_RIGHT, which
   * the stop operator has to detect, as the new state is not added to the reached-set then.
   */
  @Test
  public void newStateIsLessOrEqualThanMergedStateTest() throws CPAException, InterruptedException {
    for (int minLengthOfNewState : ImmutableList.of(2, 3)) {
      SMGState newState = stateWithListsOfMinLength(minLengthOfNewState);
      SMGState reachedState = stateWithListsOfMinLength(2);
      setMergePolicy(newState, MergePolicy.ENTAILMENT);

      SMGState mergedState = (SMGState) mergeOp.merge(newState, reachedState, null);

      assertThat(mergedState).isNotSameInstanceAs(reachedState);
      assertThat(newState.isLessOrEqual(mergedState)).isTrue();
    }
  }

  /**
   * Concrete lists of distinct lengths cannot be merged as they are. The merge operator then
   * applies the list abstraction to both states and tries again. This succeeds here, as both lists
   * are long enough to be abstracted, and the longer list is entailed in the shorter one.
   */
  @Test
  public void concreteListsAreAbstractedAndMergedWithEntailmentAndMergePolicyTest()
      throws CPAException, InterruptedException {
    int minLength = smgOptions.getAbstractionOptions().getListAbstractionMinimumLengthThreshold();

    for (MergePolicy policy : ImmutableList.of(MergePolicy.ENTAILMENT, MergePolicy.MERGE)) {
      SMGState newState = stateWithConcreteListOfLength(minLength + 1);
      SMGState reachedState = stateWithConcreteListOfLength(minLength);
      setMergePolicy(newState, policy);

      SMGState resultState = (SMGState) mergeOp.merge(newState, reachedState, null);

      assertWithMessage("Policy %s", policy).that(resultState).isNotSameInstanceAs(reachedState);
      assertWithMessage("Policy %s", policy).that(resultState).isNotSameInstanceAs(newState);
      assertThat(resultState.isResultOfMerge()).isTrue();
      assertThat(getMinLengthsOfAbstractedLists(resultState)).containsExactly(minLength);
      // The input states are not changed
      assertThat(getMinLengthsOfAbstractedLists(newState)).isEmpty();
      assertThat(getMinLengthsOfAbstractedLists(reachedState)).isEmpty();
      // The new state is not added to the reached-set, so the merged state has to cover it
      assertThat(newState.isLessOrEqual(resultState)).isTrue();
    }
  }

  /**
   * The abstracted lists of distinct minimum lengths are not isomorph, so the second merge attempt
   * with the abstracted states must not succeed with ISOMORPHISM_ONLY.
   */
  @Test
  public void concreteListsOfDistinctLengthsAreNotMergedWithIsomorphismOnlyPolicyTest()
      throws CPAException, InterruptedException {
    int minLength = smgOptions.getAbstractionOptions().getListAbstractionMinimumLengthThreshold();
    SMGState newState = stateWithConcreteListOfLength(minLength + 1);
    SMGState reachedState = stateWithConcreteListOfLength(minLength);
    setMergePolicy(newState, MergePolicy.ISOMORPHISM_ONLY);

    assertThat(mergeOp.merge(newState, reachedState, null)).isSameInstanceAs(reachedState);
  }

  /**
   * Asserts that the merge of the two states has the expected merge status, and that the merge
   * operator returns a merged state with abstracted lists of the given minimum lengths for exactly
   * the policies that allow this merge status. For all other policies, the state from the
   * reached-set has to be returned.
   */
  private void assertMergeOperatorResult(
      SMGMergeStatus pExpectedMergeStatus,
      SMGState pNewState,
      SMGState pReachedState,
      ImmutableList<Integer> pExpectedMinLengthsOfMergedLists)
      throws CPAException, InterruptedException {
    for (MergePolicy policy : MergePolicy.values()) {
      boolean mergeAllowed = ALLOWED_MERGE_STATUS.get(policy).contains(pExpectedMergeStatus);

      if (policy != MergePolicy.SEP) {
        // The merge is never started for SEP
        EitherMergedStateAndMergeStatusOrFailureInfo mergeResult =
            SMGState.mergeStatesWithPostProcessing(
                pNewState, pReachedState, policy, true, Optional.empty());
        assertWithMessage("Policy %s", policy)
            .that(mergeResult.isMergedSuccessfully())
            .isEqualTo(mergeAllowed);
        if (mergeAllowed) {
          assertThat(mergeResult.getMergedStateAndMergeStatus().getMergeStatus())
              .isEqualTo(pExpectedMergeStatus);
        } else {
          assertWithMessage("Policy %s", policy)
              .that(mergeResult.failedDueToPrecisionLoss())
              .isTrue();
        }
      }

      setMergePolicy(pNewState, policy);
      SMGState resultState = (SMGState) mergeOp.merge(pNewState, pReachedState, null);

      if (mergeAllowed) {
        assertWithMessage("Policy %s", policy).that(resultState).isNotSameInstanceAs(pReachedState);
        assertWithMessage("Policy %s", policy).that(resultState).isNotSameInstanceAs(pNewState);
        assertThat(resultState.isResultOfMerge()).isTrue();
        assertThat(getMinLengthsOfAbstractedLists(resultState))
            .containsExactlyElementsIn(pExpectedMinLengthsOfMergedLists);
      } else {
        assertWithMessage("Policy %s", policy).that(resultState).isSameInstanceAs(pReachedState);
      }
    }
  }

  private static ImmutableList<Integer> getMinLengthsOfAbstractedLists(SMGState pState) {
    return pState.getMemoryModel().getSmg().getAllValidAbstractedObjects().stream()
        .map(SMGObject::getMinLength)
        .collect(ImmutableList.toImmutableList());
  }

  /**
   * Returns a state with one stack variable per given minimum length. Each variable points to the
   * first element of a distinct abstracted singly-linked list with this minimum length.
   */
  private SMGState stateWithListsOfMinLength(int... pMinLengths) throws CPAException {
    ImmutableList<String> variableNames = ImmutableList.of(VARIABLE_1, VARIABLE_2);
    SMGState state = getFreshState();
    for (int i = 0; i < pMinLengths.length; i++) {
      state = addVariablePointingToList(state, variableNames.get(i), pMinLengths[i]);
    }
    return state;
  }

  /**
   * Returns a state with one stack variable that points to the first element of a concrete (not
   * abstracted) singly-linked list with the given number of equal elements, which ends in 0.
   */
  private SMGState stateWithConcreteListOfLength(int pLength) throws CPAException {
    CType pointerType = CPointerType.POINTER_TO_VOID;
    Value zero = new NumericValue(BigInteger.ZERO);

    // The list builder of the super class works on currentState
    currentState = getFreshState();
    Value[] pointersToElements = buildConcreteList(false, sllSize, pLength, false);

    SMGState state =
        currentState.copyAndAddLocalVariable(numericPointerSizeInBits, VARIABLE_1, pointerType);
    SMGObject variable = state.getMemoryModel().getStackFrames().peek().getVariable(VARIABLE_1);
    return state.writeValueWithChecks(
        variable, zero, numericPointerSizeInBits, pointersToElements[0], pointerType, null);
  }

  private SMGState addVariablePointingToList(SMGState pState, String pVariableName, int pMinLength)
      throws CPAException {
    CType pointerType = CPointerType.POINTER_TO_VOID;
    Value zero = new NumericValue(BigInteger.ZERO);

    // The list elements consist only of the next pointer
    SMGObject list =
        new SMGSinglyLinkedListSegment(
            0,
            numericPointerSizeInBits,
            BigInteger.ZERO,
            BigInteger.ZERO,
            BigInteger.ZERO,
            BigInteger.ZERO,
            pMinLength);
    SMGState state =
        pState.copyAndReplaceMemoryModel(pState.getMemoryModel().copyAndAddHeapObject(list));
    Value pointerToList = SymbolicValueFactory.getInstance().newIdentifier(null);
    state =
        state.createAndAddPointer(
            pointerToList, list, pointerType, zero, 0, SMGTargetSpecifier.IS_FIRST_POINTER);
    state =
        state.writeValueWithChecks(list, zero, numericPointerSizeInBits, zero, pointerType, null);

    state = state.copyAndAddLocalVariable(numericPointerSizeInBits, pVariableName, pointerType);
    SMGObject variable = state.getMemoryModel().getStackFrames().peek().getVariable(pVariableName);
    return state.writeValueWithChecks(
        variable, zero, numericPointerSizeInBits, pointerToList, pointerType, null);
  }
}
