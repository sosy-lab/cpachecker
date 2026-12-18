// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2023 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph;

import static com.google.common.base.Preconditions.checkArgument;

import com.google.common.collect.ImmutableSet;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;

public class BlockNode extends BlockNodeWithoutGraphInformation {
  private final ImmutableSet<String> predecessorIds;
  private final ImmutableSet<String> successorIds;
  private final CFANode violationConditionLocation;
  private final boolean iteratesItself;

  public BlockNode(
      String pId,
      CFANode pFirst,
      CFANode pLast,
      ImmutableSet<CFANode> pNodes,
      ImmutableSet<CFAEdge> pEdges,
      ImmutableSet<String> pPredecessorIds,
      ImmutableSet<String> pSuccessorIds) {
    this(pId, pFirst, pLast, pNodes, pEdges, pPredecessorIds, pSuccessorIds, pLast);
  }

  public BlockNode(
      String pId,
      CFANode pFirst,
      CFANode pLast,
      ImmutableSet<CFANode> pNodes,
      ImmutableSet<CFAEdge> pEdges,
      ImmutableSet<String> pPredecessorIds,
      ImmutableSet<String> pSuccessorIds,
      CFANode pViolationConditionLocation) {
    this(
        pId,
        pFirst,
        pLast,
        pNodes,
        pEdges,
        pPredecessorIds,
        pSuccessorIds,
        pViolationConditionLocation,
        false);
  }

  BlockNode(
      String pId,
      CFANode pFirst,
      CFANode pLast,
      ImmutableSet<CFANode> pNodes,
      ImmutableSet<CFAEdge> pEdges,
      ImmutableSet<String> pPredecessorIds,
      ImmutableSet<String> pSuccessorIds,
      CFANode pViolationConditionLocation,
      boolean pIteratesItself) {
    super(pId, pFirst, pLast, pNodes, pEdges);
    checkArgument(
        !pIteratesItself || (pFirst.equals(pLast) && !pSuccessorIds.contains(pId)),
        "Only a loop over its own head that is not its own successor can iterate itself: %s",
        pId);
    predecessorIds = pPredecessorIds;
    successorIds = pSuccessorIds;
    violationConditionLocation = pViolationConditionLocation;
    iteratesItself = pIteratesItself;
  }

  public boolean isAbstractionPossible() {
    return !getFinalLocation().equals(getViolationConditionLocation());
  }

  @Override
  public CFANode getViolationConditionLocation() {
    return violationConditionLocation;
  }

  @Override
  public boolean equals(Object pOther) {
    if (this == pOther) {
      return true;
    }
    return pOther instanceof BlockNode other && super.equals(other);
  }

  @Override
  public int hashCode() {
    // based on id
    return super.hashCode();
  }

  @Override
  public String toString() {
    return "BlockNode{"
        + "id="
        + getId()
        + ", first="
        + getInitialLocation()
        + ", last="
        + getFinalLocation()
        + ", pred="
        + predecessorIds
        + ", succ="
        + successorIds
        + ", code="
        + getCode()
        + ", nodes="
        + getNodes()
        + '}';
  }

  /**
   * Whether this block is a loop that its own analysis iterates to a fixpoint: it starts and ends
   * at the loop head, but it is not its own successor. Only {@link
   * BlockGraph#withLoopBlocksIteratedInternally()} creates such blocks.
   */
  public boolean iteratesItself() {
    return iteratesItself;
  }

  public boolean isRoot() {
    return getPredecessorIds().isEmpty();
  }

  public ImmutableSet<String> getPredecessorIds() {
    return predecessorIds;
  }

  public ImmutableSet<String> getSuccessorIds() {
    return successorIds;
  }

  public boolean containsTarget(Set<CFANode> pTargetLocations) {
    return getEdges().stream().anyMatch(e -> pTargetLocations.contains(e.getSuccessor()));
  }
}
