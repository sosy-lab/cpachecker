// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.IntegerOption;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;

@Options(prefix = "symbolicBlockExecution")
final class SymbolicBlockExecutionOptions {

  @Option(
      secure = true,
      description =
          "Number of threads that analyze blocks. With 0, every block gets a thread and a message"
              + " queue of its own, exactly like the workers of distributed summary synthesis."
              + " Otherwise, this many threads take the blocks with pending messages from a"
              + " coordinator, each preferring the blocks it analyzed before; a thread without"
              + " work steals a block from another thread. With -1, there is a thread for every"
              + " processor available to the JVM.")
  @IntegerOption(min = -1)
  private int threads = 0;

  /** How the solver eliminates the existential variables that the projection keeps. */
  enum QuantifierElimination {
    /** Keep them as private variables. */
    NONE,
    /** Light-weight elimination, e.g., the tactic qe-light of Z3. */
    LIGHT,
    /** Complete elimination, which can take very long on bitvectors. */
    FULL
  }

  @Option(
      secure = true,
      description =
          "How to eliminate the existential variables that the projection keeps, if the solver"
              + " supports quantifiers. Variables that stay become private variables of the"
              + " condition. FULL can be very expensive with bitvectors.")
  private QuantifierElimination quantifierElimination = QuantifierElimination.LIGHT;

  @Option(
      secure = true,
      description =
          "Quantify the private variables of the known conditions in coverage checks, if the"
              + " solver supports quantifiers. Without it, a known condition with private"
              + " variables hardly ever covers a new condition.")
  private boolean quantifiedCoverage = true;

  @Option(
      secure = true,
      description =
          "Whether a block analyzes and propagates only the states of a new condition that its"
              + " known conditions do not contain yet, i.e., the new condition conjoined with the"
              + " negation of all known ones. Otherwise, it analyzes and propagates the whole new"
              + " condition, whose messages stay smaller but repeat known states. Conditions that"
              + " add no state are ignored either way.")
  private boolean subtractKnownStates = true;

  @Option(
      secure = true,
      description =
          "Analyze all conditions of the same kind that wait for a block in one analysis instead of"
              + " one after the other. The states of several preconditions are the states of their"
              + " disjunction, so one analysis of the block answers for all of them, and the block"
              + " sends one condition on instead of one per message. It costs more than it saves"
              + " where the solver is the bottleneck: the merged formula is larger, the analysis of"
              + " a formula is more than linear in its size, and every block behind this one"
              + " inherits the larger condition.")
  private boolean batchConditions = false;

  @Option(
      secure = true,
      description =
          "How many coverage checks of preconditions a block skips after its checks keep failing,"
              + " and thus how far it backs off from checks that do not pay off: after every failed"
              + " check it skips as many as it failed in a row, up to this many, and one covered"
              + " condition makes it check every condition again. A skipped check counts as 'not"
              + " covered', which only costs exploration. With 0, a block checks every"
              + " precondition. Backing off costs here: coverage of preconditions is what makes the"
              + " forward exploration converge on a loop, and unchecked preconditions accumulate"
              + " and make the remaining checks harder.")
  @IntegerOption(min = 0)
  private int longestForwardCoveragePause = 0;

  @Option(
      secure = true,
      description =
          "The same for the violation conditions. Backing off pays off here: a violation condition"
              + " is the preimage of the ones before it and carries their existential variables as"
              + " private variables, so the conditions grow and are hardly ever a subset of each"
              + " other, and their checks fail over and over.")
  @IntegerOption(min = 0)
  private int longestBackwardCoveragePause = 0;

  @Option(
      secure = true,
      description =
          "Whether a block sends the preimage of a new violation condition to its predecessors even"
              + " when it already has a precondition. Without this, such a condition stays in the"
              + " block, which checks every later precondition against it, and the predecessors"
              + " never learn about the states behind it. With it, the block builds the preimage as"
              + " if its precondition were 'true' and sends it on, so the backward exploration"
              + " reaches the root on paths the forward exploration has already taken, and no block"
              + " withholds a violation condition that blocks the backward proof. It costs the"
              + " analyses and the messages that the withheld conditions saved.")
  private boolean alwaysPropagateViolationConditions = false;

  @Option(
      secure = true,
      description =
          "Whether a block checks if a new condition adds states to the conditions it knows and"
              + " drops it if not. Without this, a block only drops a condition without any states"
              + " and analyzes and propagates every other one, so the exploration terminates on no"
              + " loop. Only for measuring what the checks contribute.")
  private boolean checkCoverage = true;

  @Option(
      secure = true,
      description =
          "Whether the two directions may meet in any block: a precondition that reaches a stored"
              + " violation condition, or the preimage of a violation condition that meets a"
              + " stored precondition, is an alarm. Without this, an alarm is only reported where"
              + " distributed summary synthesis reports one: in the root block, or in a block whose"
              + " precondition reaches a target location inside it. Every other block then sends"
              + " every preimage to its predecessors and checks its preconditions against nothing."
              + " Only for measuring what meeting early contributes.")
  private boolean earlyMeeting = true;

  @Option(
      secure = true,
      description =
          "Whether a block is initialized only once a condition reaches it, instead of all blocks"
              + " at the start. Initializing a block encodes it, which is by far the most"
              + " expensive step of a block that never runs, and a block sends nothing before it"
              + " receives something, so only the root and the blocks with a target location have"
              + " anything to do at the start. On a program with many blocks, initializing all of"
              + " them can take the whole time limit before the first condition is analyzed, and"
              + " the blocks no condition ever reaches are encoded for nothing. Without this, the"
              + " blocks are encoded in parallel while the first conditions are still on their"
              + " way, which only pays off while the blocks are few. Only the scheduler with a"
              + " fixed number of threads can do this; with threads=0 every block has a thread"
              + " that initializes it right away.")
  private boolean lazyInitialization = false;

  @Option(
      secure = true,
      description =
          "How many blocks with a pending postcondition a thread takes for every block with a"
              + " pending violation condition, while both are there. The directions are otherwise"
              + " equal, and with 1 a thread alternates between them. The forward direction is the"
              + " cheaper one: a precondition that adds no state is recognised and dropped in about"
              + " a third of all cases, while a violation condition practically never is, so"
              + " backward work multiplies where forward work converges. A higher value spends"
              + " more of the time limit on the direction that terminates. It cannot change a"
              + " verdict, only when it is found.")
  @IntegerOption(min = 1)
  private int forwardBlocksPerBackward = 1;

  @Option(
      secure = true,
      description =
          "Whether a thread takes the block closest to the goal of its direction instead of the one"
              + " that waited longest: forward, the block with the fewest blocks between it and a"
              + " block with a target location; backward, the block with the fewest blocks between"
              + " it and the root. Both distances are shortest paths in the block graph, which is"
              + " static, so one search computes them before the analysis starts. A violation needs"
              + " the two directions to meet, and with queues in arrival order they advance on all"
              + " fronts at once, so on a program with many blocks neither reaches the other within"
              + " the time limit. The order does not change any verdict, because every condition is"
              + " still analysed eventually, but it does change which conditions a block already"
              + " knows when the next one arrives, and therefore how often coverage succeeds.")
  private boolean targetDirectedOrder = false;

  @Option(
      secure = true,
      description =
          "Prove the program safe as soon as no postcondition is queued or processed, i.e., once"
              + " the forward exploration is exhausted. Every reachable state was then checked"
              + " against the target locations of its block.")
  private boolean forwardProof = true;

  @Option(
      secure = true,
      description =
          "Prove the program safe as soon as no violation condition is queued or processed and no"
              + " block except the root holds a violation condition while it has a precondition,"
              + " i.e., once the backward exploration is exhausted.")
  private boolean backwardProof = true;

  SymbolicBlockExecutionOptions(Configuration pConfiguration) throws InvalidConfigurationException {
    pConfiguration.inject(this);
  }

  int threads() {
    return threads == -1 ? Runtime.getRuntime().availableProcessors() : threads;
  }

  QuantifierElimination quantifierElimination() {
    return quantifierElimination;
  }

  boolean quantifiedCoverage() {
    return quantifiedCoverage;
  }

  boolean subtractKnownStates() {
    return subtractKnownStates;
  }

  boolean batchConditions() {
    return batchConditions;
  }

  int longestForwardCoveragePause() {
    return longestForwardCoveragePause;
  }

  int longestBackwardCoveragePause() {
    return longestBackwardCoveragePause;
  }

  boolean alwaysPropagateViolationConditions() {
    return alwaysPropagateViolationConditions;
  }

  boolean checkCoverage() {
    return checkCoverage;
  }

  boolean earlyMeeting() {
    return earlyMeeting;
  }

  int forwardBlocksPerBackward() {
    return forwardBlocksPerBackward;
  }

  boolean targetDirectedOrder() {
    return targetDirectedOrder;
  }

  boolean lazyInitialization() {
    return lazyInitialization;
  }

  boolean forwardProof() {
    return forwardProof;
  }

  boolean backwardProof() {
    return backwardProof;
  }

  boolean useQuantifiers() {
    return quantifierElimination != QuantifierElimination.NONE || quantifiedCoverage;
  }
}
