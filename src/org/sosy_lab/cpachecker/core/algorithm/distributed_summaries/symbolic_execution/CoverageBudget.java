// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

/**
 * How often a block still runs a coverage check that keeps failing.
 *
 * <p>A coverage check pays off where conditions repeat, which they do in the forward direction: a
 * loop sends the same postcondition again, and the check keeps the block from analyzing it twice.
 * In the backward direction they do not. Every violation condition is the preimage of the ones
 * before it, so it carries their existential variables as private variables on top of its own, and
 * conditions with hundreds of them are never a subset of each other. Measured on
 * elevator_spec1_product01: 59 of 92 preconditions were covered, and 0 of 15734 violation
 * conditions, whose conditions grew to over a thousand private variables. Each direction therefore
 * has a bound of its own, see {@link SymbolicBlockExecutionOptions#longestForwardCoveragePause()}
 * and {@link SymbolicBlockExecutionOptions#longestBackwardCoveragePause()}.
 *
 * <p>A check that only ever fails is pure cost, but which direction pays off depends on the
 * program, so the budget measures it instead of assuming it: after every failed check the block
 * skips as many checks as it has failed in a row, up to a configured bound, and one success makes
 * it check every condition again.
 *
 * <p><b>A pause costs verdicts, not only time.</b> A skipped check counts as "not covered", and it
 * is tempting to read that as costing exploration alone, because the pause is bounded and a
 * condition that would be covered is still recognized later. That argument holds for one condition
 * on its own and not for the analysis: a proof is the analysis running out of work, and a condition
 * that was covered but counted as new is propagated and regenerates the work behind it. Where
 * conditions arrive faster than one check in every pause retires them, there is always work left
 * and the analysis proves nothing. Measured on the SV-COMP set, a bound of 64 in the backward
 * direction turned 26 proofs into timeouts and won 3, and the tasks it lost were proved in one to
 * two seconds without it. The bound itself hardly matters: of 24 of those tasks, 17 are proved with
 * the checks on, and 5, 6 and 5 with a bound of 1, 4 and 64, because one skipped check already
 * propagates a condition that would have been retired. Both bounds are therefore 0 by default, see
 * {@link
 * SymbolicBlockExecutionOptions#longestForwardCoveragePause()} and {@link
 * SymbolicBlockExecutionOptions#longestBackwardCoveragePause()}.
 */
final class CoverageBudget {

  /**
   * The most checks a block skips in a row, so that it keeps noticing repeating conditions, see the
   * options above. With 0, nothing is skipped.
   */
  private final int longestPause;

  private int failuresInARow;
  private int skipsLeft;

  CoverageBudget(int pLongestPause) {
    longestPause = pLongestPause;
  }

  /** Whether the next condition is worth a check, which {@link #record} then answers for. */
  boolean allowsCheck() {
    if (skipsLeft > 0) {
      skipsLeft--;
      return false;
    }
    return true;
  }

  /** Takes the result of a check that {@link #allowsCheck} allowed. */
  void record(boolean pCovered) {
    if (pCovered) {
      failuresInARow = 0;
      skipsLeft = 0;
      return;
    }
    failuresInARow = Math.min(failuresInARow + 1, longestPause);
    skipsLeft = failuresInARow;
  }
}
