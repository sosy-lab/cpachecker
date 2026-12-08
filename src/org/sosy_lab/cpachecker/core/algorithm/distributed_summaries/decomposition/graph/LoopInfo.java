// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.SetMultimap;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

/**
 * The loops a block belongs to in the block graph.
 *
 * <p>A depth-first search from the root classifies every edge that leads back to a block on the
 * search stack as a back edge, and its target as a loop head. The body of a loop consists of the
 * head and every block that reaches one of its back edges without passing the head. This needs no
 * reducible graph: every cycle contains at least one back edge.
 *
 * @param backEdgePredecessors the predecessors that reach this block via a back edge, i.e., the
 *     ends of its loop body; empty if the block is no loop head
 * @param enclosingLoopHeads the heads of all loops whose body contains this block, including itself
 *     if it is a loop head
 */
public record LoopInfo(
    ImmutableSet<String> backEdgePredecessors, ImmutableSet<String> enclosingLoopHeads) {

  public static final LoopInfo NONE = new LoopInfo(ImmutableSet.of(), ImmutableSet.of());

  public boolean isLoopHead() {
    return !backEdgePredecessors.isEmpty();
  }

  public static ImmutableMap<String, LoopInfo> of(BlockGraph pGraph) {
    Map<String, BlockNode> byId = new LinkedHashMap<>();
    byId.put(pGraph.getRoot().getId(), pGraph.getRoot());
    pGraph.getNodes().forEach(n -> byId.putIfAbsent(n.getId(), n));

    SetMultimap<String, String> backEdges = LinkedHashMultimap.create();
    Set<String> visited = new HashSet<>();
    Set<String> onStack = new HashSet<>();
    Deque<Entry<String, Iterator<String>>> stack = new ArrayDeque<>();
    for (String start : byId.keySet()) {
      if (!visited.add(start)) {
        continue;
      }
      onStack.add(start);
      stack.push(Map.entry(start, byId.get(start).getSuccessorIds().iterator()));
      while (!stack.isEmpty()) {
        Entry<String, Iterator<String>> top = stack.peek();
        if (!top.getValue().hasNext()) {
          onStack.remove(stack.pop().getKey());
          continue;
        }
        String successor = top.getValue().next();
        if (onStack.contains(successor)) {
          backEdges.put(successor, top.getKey());
        } else if (byId.containsKey(successor) && visited.add(successor)) {
          onStack.add(successor);
          stack.push(Map.entry(successor, byId.get(successor).getSuccessorIds().iterator()));
        }
      }
    }

    SetMultimap<String, String> headsOf = LinkedHashMultimap.create();
    for (String head : backEdges.keySet()) {
      headsOf.put(head, head);
      Deque<String> waiting = new ArrayDeque<>(backEdges.get(head));
      while (!waiting.isEmpty()) {
        String block = waiting.pop();
        if (headsOf.put(block, head)) {
          waiting.addAll(byId.get(block).getPredecessorIds());
        }
      }
    }

    ImmutableSetMultimap<String, String> backEdgePredecessors =
        ImmutableSetMultimap.copyOf(backEdges);
    ImmutableMap.Builder<String, LoopInfo> result = ImmutableMap.builder();
    for (String block : byId.keySet()) {
      result.put(
          block,
          new LoopInfo(backEdgePredecessors.get(block), ImmutableSet.copyOf(headsOf.get(block))));
    }
    return result.buildOrThrow();
  }
}
