// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.block_analysis;

import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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

  /** The precision fingerprint of the message last received from each entry of this loop head. */
  private final Map<String, ImmutableSortedSet<String>> entryPrecisions = new HashMap<>();

  /** The loop stamps of the postcondition last stored per sender. */
  private final Map<String, ImmutableMap<String, String>> stampsPerSender = new HashMap<>();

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
    ImmutableMap<String, String> stamps =
        ImmutableMap.copyOf(
            Maps.filterKeys(pReceived.getLoopStamps(), loops.enclosingLoopHeads()::contains));
    boolean fromLoopBody = loops.backEdgePredecessors().contains(sender);
    String self = analysis.getBlock().getId();
    if (fromLoopBody && stamps.containsKey(self) && !isCurrent(stamps.get(self))) {
      // computed from another entry than the current one
      return DssMessageProcessing.stop();
    }
    // a new stamp has to travel around the loop even if the states stay the same
    boolean changed =
        !stamps.equals(Objects.requireNonNullElse(stampsPerSender.put(sender, stamps), Map.of()));
    if (!fromLoopBody
        && loops.isLoopHead()
        && !pReceived.precisionFingerprint().equals(entryPrecisions.get(sender))) {
      entryPrecisions.put(sender, pReceived.precisionFingerprint());
      forgetOutdatedLoopBody();
      changed = true;
    }

    if (pReceived.indicatesUnreachableBlockEnd()) {
      // Re-analysing on an update that changes nothing republishes the very same message. Around a
      // cycle in the block graph that never terminates => stop.
      boolean alreadyRecorded =
          preconditions.isMarkedUnreachable(sender) && preconditions.isEmpty(sender);
      preconditions.markUnreachable(sender);
      if (alreadyRecorded && !changed) {
        return DssMessageProcessing.stop();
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
      return DssMessageProcessing.proceed();
    } finally {
      stats.getStorePreconditionStatesTimer().stop();
      stats.getStorePreconditionStatesCounter().add(received.size());
    }
  }

  /**
   * The predicates of the entry of this loop head, as a stamp: a function of the messages last
   * received from its entry predecessors only, so that a worker rebuilt from them, as in {@code
   * SingleWorkerDssExecutor}, decides exactly as the original one did.
   */
  private ImmutableSortedSet<String> entryStamp() {
    ImmutableSortedSet.Builder<String> stamp = ImmutableSortedSet.naturalOrder();
    entryPrecisions.values().forEach(stamp::addAll);
    return stamp.build();
  }

  /**
   * Whether the loop body computed a postcondition under the given stamp from the current entry.
   * The entry can only have become stronger since if it gained a predicate or became unreachable.
   */
  private boolean isCurrent(String pStamp) {
    return parseStamp(pStamp).containsAll(entryStamp());
  }

  /**
   * What the loop body sent back may keep states alive forever that a stronger entry no longer
   * reaches: the body only ever replaces it by what it computes from the postcondition of the head,
   * which contains them again. So the head forgets what its loop body sent from an older entry, as
   * if those body ends had not reported yet. They need not report a postcondition again: a body end
   * whose exploration finds a violation only sends violation conditions, which the head then
   * explores speculatively.
   */
  private void forgetOutdatedLoopBody() {
    for (String bodyEnd : loops.backEdgePredecessors()) {
      String stamp =
          stampsPerSender.getOrDefault(bodyEnd, ImmutableMap.of()).get(analysis.getBlock().getId());
      if (stamp == null || !isCurrent(stamp)) {
        preconditions.clearKey(bodyEnd);
        preconditions.markReachable(bodyEnd);
        stampsPerSender.remove(bodyEnd);
      }
    }
  }

  private static ImmutableSortedSet<String> parseStamp(String pStamp) {
    return ImmutableSortedSet.copyOf(Splitter.on('+').omitEmptyStrings().split(pStamp));
  }

  /**
   * The loop stamps the next postcondition is computed under: the entry stamp of this block if it
   * is a loop head, and for every other enclosing loop the predicates that all stored preconditions
   * were computed with. A loop head takes them from its entry only, because what its body sends
   * derives from its own earlier postconditions.
   */
  @Override
  public ImmutableMap<String, String> loopStamps() {
    Map<String, Set<String>> result = new TreeMap<>();
    stampsPerSender.forEach((sender, stamps) -> {
      if (!loops.backEdgePredecessors().contains(sender)) {
        stamps.forEach((head, stamp) ->
            result.merge(
                head,
                new TreeSet<>(parseStamp(stamp)),
                (a, b) -> {
                  a.retainAll(b);
                  return a;
                }));
      }
    });
    if (loops.isLoopHead()) {
      result.put(analysis.getBlock().getId(), entryStamp());
    }
    return ImmutableMap.copyOf(Maps.transformValues(result, Joiner.on('+')::join));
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
