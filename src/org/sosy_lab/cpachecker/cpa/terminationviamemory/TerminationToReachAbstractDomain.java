// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.terminationviamemory;

import static com.google.common.collect.FluentIterable.from;

import com.google.common.collect.ImmutableSet;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractDomain;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.LoopStructure;
import org.sosy_lab.cpachecker.util.LoopStructure.Loop;

public class TerminationToReachAbstractDomain implements AbstractDomain {

  private final LoopStructure loopStructure;

  public TerminationToReachAbstractDomain(LoopStructure pLoopStructure) {
    loopStructure = pLoopStructure;
  }

  @Override
  public AbstractState join(AbstractState pState1, AbstractState pState2) throws CPAException {
    throw new UnsupportedOperationException("These states cannot be joined.");
  }

  @Override
  public boolean isLessOrEqual(AbstractState newState, AbstractState reachedState)
      throws CPAException {
    TerminationToReachState newTerminationState =
        AbstractStates.extractStateByType(newState, TerminationToReachState.class);
    TerminationToReachState reachedTerminationState =
        AbstractStates.extractStateByType(reachedState, TerminationToReachState.class);

    // An abstract state in this domain expresses paths.
    // Therefore, one abstract state can cover other only if they are on the same path.
    // A state with more transition invariants represents fewer pairs of states.
    if (newTerminationState.isTarget() != reachedTerminationState.isTarget()
        || !newTerminationState
            .getTransitionInvariants()
            .containsAll(reachedTerminationState.getTransitionInvariants())) {
      return false;
    }
    if (newTerminationState.getPathSequence().equals(reachedTerminationState.getPathSequence())) {
      return newTerminationState
          .getTransitionPredicates()
          .equals(reachedTerminationState.getTransitionPredicates());
    }
    // Only a fix-point summarizes all further iterations of the loop. The transition invariants
    // of an abstract state without a fix-point (which are kept, e.g., for the witness) may come
    // from another loop and are not checked to exclude a repeated state of this loop.
    return reachedTerminationState.isFixPoint()
        && isSubsequence(
            newTerminationState.getPathSequence(), reachedTerminationState.getPathSequence());
  }

  private boolean isSubsequence(PathSequence newPath, PathSequence reachedPath) {
    if (newPath.size() <= reachedPath.size()
        || !newPath.prefix(reachedPath.size()).equals(reachedPath)) {
      return false;
    }

    // Only cover the state by the abstract state of the previous visit of its loop head, i.e., the
    // path between them is exactly one iteration of the loop. It may contain iterations of
    // nested loops, but it must not leave the loop, e.g., through the head of an outer loop.
    CFANode loopHead = newPath.getLast();
    ImmutableSet<CFANode> loopNodes =
        from(loopStructure.getLoopsForLoopHead(loopHead))
            .transformAndConcat(Loop::getLoopNodes)
            .toSet();
    // Taking one more state away with reachPath.size() instead of reachedPath.size() - 1, because
    // the previous loop head is included twice at the end.
    return loopNodes.contains(loopHead)
        && newPath.allNodesMatch(
            reachedPath.size(),
            newPath.size() - 1,
            node -> !node.equals(loopHead) && loopNodes.contains(node));
  }
}
