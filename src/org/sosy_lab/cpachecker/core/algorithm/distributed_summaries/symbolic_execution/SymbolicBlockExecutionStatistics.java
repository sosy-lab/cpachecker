// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import java.io.PrintStream;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;
import org.sosy_lab.common.time.TimeSpan;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.util.statistics.StatTimer;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;

/** Statistics of symbolic block execution. Counters and timers may be updated by any thread. */
final class SymbolicBlockExecutionStatistics implements Statistics {

  final StatTimer decompositionTime = new StatTimer("Time for decomposition");
  final StatTimer targetLocationTime = new StatTimer("Time for finding target locations");

  final SharedTimer encodingTime = new SharedTimer("Time for encoding blocks");
  final SharedTimer projectionTime = new SharedTimer("Time for projecting conditions");
  final SharedTimer quantifierEliminationTime = new SharedTimer("Time for quantifier elimination");
  final SharedTimer coverageTime = new SharedTimer("Time for coverage checks");
  final SharedTimer satisfiabilityTime = new SharedTimer("Time for satisfiability checks");
  final SharedTimer renamingTime = new SharedTimer("Time for renaming symbols");
  final SharedTimer quantifyingTime = new SharedTimer("Time for quantifying private variables");
  final SharedTimer serializationTime = new SharedTimer("Time for writing and reading SMT-LIB");

  /** The blocks that were initialized, i.e., that a condition reached or that started one. */
  final LongAdder initializedBlocks = new LongAdder();

  final LongAdder encodedBlocks = new LongAdder();
  final LongAdder allocatingBlocks = new LongAdder();
  final LongAdder staticBases = new LongAdder();
  final LongAdder satisfiabilityChecks = new LongAdder();
  final LongAdder coverageChecks = new LongAdder();
  final LongAdder coverageChecksAnswered = new LongAdder();
  final LongAdder coverageChecksSkipped = new LongAdder();
  final LongAdder quantifierEliminations = new LongAdder();
  final LongAdder failedQuantifierEliminations = new LongAdder();
  final LongAdder conditionsWithExistentials = new LongAdder();
  final LongAdder preconditionsReceived = new LongAdder();
  final LongAdder preconditionsCovered = new LongAdder();
  final LongAdder violationConditionsReceived = new LongAdder();
  final LongAdder violationConditionsCovered = new LongAdder();
  final LongAdder postconditionsSent = new LongAdder();
  final LongAdder violationConditionsSent = new LongAdder();
  final LongAdder contextSwitches = new LongAdder();
  final LongAdder stolenBlocks = new LongAdder();

  /** Where the analysis found an alarm. */
  enum AlarmSite {
    /** A precondition reaches a target location inside its block. */
    TARGET("target location inside a block"),
    /** A precondition reaches a violation condition stored in a block other than the root. */
    FORWARD_MEETING("precondition meets violation condition"),
    /** A violation condition meets a precondition stored in a block other than the root. */
    BACKWARD_MEETING("violation condition meets precondition"),
    /** The two directions meet in the root block, where distributed summary synthesis would. */
    ROOT("root block");

    private final String description;

    AlarmSite(String pDescription) {
      description = pDescription;
    }

    @Override
    public String toString() {
      return description;
    }
  }

  private final AtomicReference<@Nullable AlarmSite> alarmSite = new AtomicReference<>();

  private volatile ProofTracker.@Nullable Proof proof;
  private volatile String decomposition = "none";
  private volatile int blocks;
  private volatile int relevantBlocks;
  private volatile int targetLocations;

  void setProof(ProofTracker.Proof pProof) {
    proof = pProof;
  }

  Optional<ProofTracker.Proof> proof() {
    return Optional.ofNullable(proof);
  }

  /** Records where the first alarm was found; later alarms do not change the verdict. */
  void recordAlarmSite(AlarmSite pSite) {
    alarmSite.compareAndSet(null, pSite);
  }

  void setDecomposition(String pDecomposition) {
    decomposition = pDecomposition;
  }

  void setBlockCounts(int pBlocks, int pRelevantBlocks, int pTargetLocations) {
    blocks = pBlocks;
    relevantBlocks = pRelevantBlocks;
    targetLocations = pTargetLocations;
  }

  @Override
  public void printStatistics(PrintStream pOut, Result pResult, UnmodifiableReachedSet pReached) {
    StatisticsWriter.writingStatisticsTo(pOut)
        .put("Decomposition", decomposition)
        .put("Number of blocks", blocks)
        .put("Number of blocks that can reach a target", relevantBlocks)
        .put("Number of target locations", targetLocations)
        .put("Number of initialized blocks", initializedBlocks.sum())
        .put("Number of encoded blocks", encodedBlocks.sum())
        .put("Number of static memory objects", staticBases.sum())
        .put("Number of blocks that allocate memory", allocatingBlocks.sum())
        .putIf(proof != null, "Proof", String.valueOf(proof))
        .putIf(alarmSite.get() != null, "Alarm site", String.valueOf(alarmSite.get()))
        .put(decompositionTime)
        .put(targetLocationTime)
        .put(encodingTime.title, encodingTime)
        .put(projectionTime.title, projectionTime)
        .put(quantifierEliminationTime.title, quantifierEliminationTime)
        .put(coverageTime.title, coverageTime)
        .put(satisfiabilityTime.title, satisfiabilityTime)
        .put(renamingTime.title, renamingTime)
        .put(quantifyingTime.title, quantifyingTime)
        .put(serializationTime.title, serializationTime)
        .put("Number of satisfiability checks", satisfiabilityChecks.sum())
        .put("Number of coverage checks", coverageChecks.sum())
        .put("Number of coverage checks answered from the cache", coverageChecksAnswered.sum())
        .put("Number of coverage checks skipped as unpromising", coverageChecksSkipped.sum())
        .put("Number of quantifier eliminations", quantifierEliminations.sum())
        .put("Number of failed quantifier eliminations", failedQuantifierEliminations.sum())
        .put("Number of conditions with private variables", conditionsWithExistentials.sum())
        .put("Number of received preconditions", preconditionsReceived.sum())
        .put("Number of covered preconditions", preconditionsCovered.sum())
        .put("Number of received violation conditions", violationConditionsReceived.sum())
        .put("Number of covered violation conditions", violationConditionsCovered.sum())
        .put("Number of sent postconditions", postconditionsSent.sum())
        .put("Number of sent violation conditions", violationConditionsSent.sum())
        .put("Number of moves of a block to another solver context", contextSwitches.sum())
        .put("Number of blocks stolen by another thread", stolenBlocks.sum());
  }

  /** Sums up the wall time of intervals measured by any number of threads. */
  static final class SharedTimer {
    private final String title;
    private final LongAdder nanos = new LongAdder();
    private final LongAdder intervals = new LongAdder();

    private SharedTimer(String pTitle) {
      title = pTitle;
    }

    /** Starts an interval and returns its start, which {@link #stop} takes. */
    long start() {
      return System.nanoTime();
    }

    void stop(long pStart) {
      nanos.add(System.nanoTime() - pStart);
      intervals.increment();
    }

    @Override
    public String toString() {
      return TimeSpan.ofNanos(nanos.sum()).formatAs(TimeUnit.SECONDS)
          + " (in "
          + intervals.sum()
          + " intervals)";
    }
  }

  @Override
  public String getName() {
    return "Symbolic Block Execution";
  }
}
