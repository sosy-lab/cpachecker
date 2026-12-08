// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.block_analysis;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.NonNull;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.DssSingleWorkerStatistics;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssPostConditionMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.LoopInfo;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.DistributedConfigurableProgramAnalysis.StateAndPrecision;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.DssMessageProcessing;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * Groups preconditions by the block that sent them, so that every postcondition update replaces
 * everything previously received from that block.
 *
 * <p>The block stops as soon as an update carries only states it already knows for the sending
 * block. What the stored preconditions are then explored from is decided by {@link
 * AlwaysReplaceExplorationEngine}, which re-explores every known precondition on every round.
 */
final class AlwaysReplacePreconditionHandler implements DssPreconditionHandler {

  /** Stands in for the (nonexistent) predecessor of the root block. */
  private static final String ROOT_KEY = "root";

  private final BlockToProgramLocationMap preconditions;

  private final DssBlockAnalysis analysis;

  private final LoopInfo loops;

  /** How often this loop head has reset its loop body, see {@link #resetLoopBody}. */
  private int epoch = 0;

  /** The loop epochs of the postcondition last stored per sender. */
  private final Map<String, ImmutableMap<String, Integer>> epochsPerSender = new HashMap<>();

  AlwaysReplacePreconditionHandler(DssBlockAnalysis pAnalysis) throws InterruptedException {
    analysis = pAnalysis;
    loops = analysis.getLoops();
    if (analysis.getBlock().isRoot()) {
      // the root block has no predecessor to receive a precondition from, so it starts from the
      // unconstrained entry state under the synthetic key ROOT_KEY
      preconditions = new BlockToProgramLocationMap(analysis.getDcpa(), ImmutableSet.of(ROOT_KEY));
      preconditions.addStateForKey(
          ROOT_KEY,
          new StateAndPrecision(analysis.makeStartState(false), analysis.makeStartPrecision()));
    } else {
      preconditions =
          new BlockToProgramLocationMap(
              analysis.getDcpa(), analysis.getBlock().getPredecessorIds());
    }
  }

  @Override
  public DssMessageProcessing store(DssPostConditionMessage pReceived)
      throws InterruptedException, SolverException, CPAException {
    String sender = pReceived.getSenderId();
    ImmutableMap<String, Integer> epochs =
        ImmutableMap.copyOf(
            Maps.filterKeys(pReceived.getLoopEpochs(), loops.enclosingLoopHeads()::contains));
    boolean fromLoopBody = loops.backEdgePredecessors().contains(sender);
    if (fromLoopBody && epochs.getOrDefault(analysis.getBlock().getId(), epoch) < epoch) {
      // computed from preconditions this loop head has dropped since
      return DssMessageProcessing.stop();
    }
    // an enclosing loop was reset: so must be this one, which computed its body from the old entry
    boolean reset = !fromLoopBody && isLoopBodyOlderThan(epochs) && resetLoopBody();
    // a new epoch has to travel around the loop even if the states stay the same
    boolean changed =
        !epochs.equals(Objects.requireNonNullElse(epochsPerSender.put(sender, epochs), Map.of()))
            || reset;

    if (pReceived.indicatesUnreachableBlockEnd()) {
      // Re-analysing on an update that changes nothing republishes the very same message. Around a
      // cycle in the block graph that never terminates => stop.
      boolean alreadyRecorded =
          preconditions.isMarkedUnreachable(sender) && preconditions.isEmpty(sender);
      preconditions.markUnreachable(sender);
      if (alreadyRecorded && !changed) {
        return DssMessageProcessing.stop();
      }
      if (!fromLoopBody && !reset) {
        // an unreachable entry is the strongest possible update
        changed |= resetLoopBody();
      }
      if (preconditions.isEmpty(sender) && !isUnreachable() && !changed) {
        return DssMessageProcessing.stop();
      }
      preconditions.clearKey(sender);
      return DssMessageProcessing.proceed();
    }
    ImmutableList<@NonNull StateAndPrecision> received = analysis.deserialize(pReceived);
    preconditions.markReachable(sender);
    ImmutableListMultimap<Object, @NonNull StateAndPrecision> programPointToState =
        Multimaps.index(received, sap -> analysis.getDcpa().computeProgramPointId(sap.state()));
    DssSingleWorkerStatistics stats = analysis.statistics();
    stats.getStorePreconditionStatesTimer().start();
    try {
      DssMessageProcessing processing = analysis.shouldProceedForward(received);
      if (!processing.shouldProceed()) {
        return processing;
      }
      ImmutableList<StateAndPrecision> previous =
          ImmutableList.copyOf(preconditions.getStatesAndPrecisionsForKey(sender));

      preconditions.removeStatesWithIgnoreCallstackIfMorePrecise(sender, received);

      boolean stop = true;

      for (Object programPoint : programPointToState.keySet()) {
        ImmutableList<@NonNull StateAndPrecision> statesAtLocation =
            programPointToState.get(programPoint);
        Collection<StateAndPrecision> stored =
            preconditions.getStatesAndPrecisionsForKeyAndId(sender, programPoint);
        if (!analysis.statesEqual(statesAtLocation, stored)
            || !analysis.precisionsCoveredBy(statesAtLocation, stored)) {
          preconditions.overwriteStatesForKey(sender, programPoint, statesAtLocation);
          stop = false;
        }
      }

      if (stop && !changed) {
        // All states are equal, no need to proceed
        return DssMessageProcessing.stop();
      }
      if (!fromLoopBody
          && !reset
          && loops.isLoopHead()
          && !analysis.allCoveredBy(previous, preconditions.getStatesAndPrecisionsForKey(sender))) {
        resetLoopBody();
      }
      return DssMessageProcessing.proceed();
    } finally {
      stats.getStorePreconditionStatesTimer().stop();
      stats.getStorePreconditionStatesCounter().add(received.size());
    }
  }

  /**
   * Called on a loop head whose entry precondition lost states. What the loop body sent back was
   * computed from the old entry, and it may keep the lost states alive forever: the body only ever
   * replaces it by what it computes from the postcondition of the head, which contains them again.
   * So the head forgets everything its loop body sent, as if the body ends had not reported yet,
   * and starts a new epoch, so that it drops what the body computed in older ones. The body ends
   * need not report a postcondition again: one whose exploration finds a violation only sends
   * violation conditions, which the head then explores speculatively.
   *
   * @return whether this block is a loop head
   */
  private boolean resetLoopBody() {
    if (!loops.isLoopHead()) {
      return false;
    }
    epoch++;
    for (String bodyEnd : loops.backEdgePredecessors()) {
      preconditions.clearKey(bodyEnd);
      preconditions.markReachable(bodyEnd);
      epochsPerSender.remove(bodyEnd);
    }
    return true;
  }

  /** Whether the loop body sent its postconditions under an older epoch of an enclosing loop. */
  private boolean isLoopBodyOlderThan(Map<String, Integer> pEpochs) {
    for (String bodyEnd : loops.backEdgePredecessors()) {
      Map<String, Integer> bodyEpochs = epochsPerSender.getOrDefault(bodyEnd, ImmutableMap.of());
      for (Map.Entry<String, Integer> epochOfLoop : pEpochs.entrySet()) {
        if (bodyEpochs.getOrDefault(epochOfLoop.getKey(), epochOfLoop.getValue())
            < epochOfLoop.getValue()) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * The loop epochs the next postcondition is computed under: the current one of this block if it
   * is a loop head, and for every other enclosing loop the oldest one among the stored
   * preconditions, so that the head drops it if any part of it is outdated.
   */
  @Override
  public ImmutableMap<String, Integer> loopEpochs() {
    Map<String, Integer> result = new TreeMap<>();
    epochsPerSender.values().forEach(e -> e.forEach((head, n) -> result.merge(head, n, Math::min)));
    if (loops.isLoopHead()) {
      result.put(analysis.getBlock().getId(), epoch);
    }
    return ImmutableMap.copyOf(result);
  }

  /**
   * Whether this block cannot be entered. A loop head is unreachable if all its entries are, as its
   * loop body only reaches what it gets from the head.
   */
  boolean isUnreachable() {
    if (!loops.isLoopHead()) {
      return preconditions.isUnreachable();
    }
    return analysis.getBlock().getPredecessorIds().stream()
        .filter(p -> !loops.backEdgePredecessors().contains(p))
        .allMatch(preconditions::isMarkedUnreachable);
  }

  /** Whether this block lies inside a loop of the block graph. */
  boolean isInLoop() {
    return !loops.enclosingLoopHeads().isEmpty();
  }

  @Override
  public ImmutableList<@NonNull StateAndPrecision> getKnownPreconditions() {
    return preconditions.getStatesAndPrecisions();
  }

  /**
   * The stored preconditions, grouped by sending block and program point, for the {@link
   * AlwaysReplaceExplorationEngine} that explores them.
   */
  BlockToProgramLocationMap getPreconditions() {
    return preconditions;
  }
}
