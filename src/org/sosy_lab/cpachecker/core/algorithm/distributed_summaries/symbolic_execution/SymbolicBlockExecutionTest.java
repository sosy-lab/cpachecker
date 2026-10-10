// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import static com.google.common.truth.Truth.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.cpachecker.util.test.IntegrationTestRunner;
import org.sosy_lab.cpachecker.util.test.IntegrationTestRunner.IntegrationTestResult;
import org.sosy_lab.cpachecker.util.test.TestUtils;

public class SymbolicBlockExecutionTest {

  private static final String PROGRAMS = "test/programs/simple/block_analysis/";

  private static final String CALLS =
      """
      extern void reach_error(void);
      extern int __VERIFIER_nondet_int(void);
      int inc(int a) { return a + 1; }
      int main(void) {
        int x = __VERIFIER_nondet_int();
        int y = inc(x);
        int z = inc(y);
        if (CONDITION) {
          reach_error();
        }
        return 0;
      }
      """;

  /** The forward exploration never ends, but no state can reach the target location. */
  private static final String BACKWARD_PROOF =
      """
      extern int __VERIFIER_nondet_int(void);
      extern void reach_error(void);
      int main(void) {
        int i = 0;
        while (__VERIFIER_nondet_int()) {
          i++;
        }
        if (i * 2 == 1) {
          reach_error();
        }
        return 0;
      }
      """;

  /**
   * The forward exploration ends quickly, but the backward exploration runs through a loop that is
   * not reachable and lowers the value of {@code x} in every iteration.
   */
  private static final String FORWARD_PROOF =
      """
      extern int __VERIFIER_nondet_int(void);
      extern void reach_error(void);
      int main(void) {
        int x = 0;
        int c = 0;
        if (c) {
          while (__VERIFIER_nondet_int()) {
            x++;
          }
        }
        if (x == -5) {
          reach_error();
        }
        return 0;
      }
      """;

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  private static Configuration configuration(int pThreads) throws Exception {
    return configuration(pThreads, true);
  }

  private static Configuration configuration(int pThreads, boolean pSubtractKnownStates)
      throws Exception {
    return configuration(pThreads, pSubtractKnownStates, false);
  }

  private static Configuration configuration(
      int pThreads, boolean pSubtractKnownStates, boolean pAlwaysPropagateViolationConditions)
      throws Exception {
    return TestUtils.configurationForTest()
        .loadFromFile("config/dss-symbolic-block-execution.properties")
        .setOption("analysis.machineModel", "Linux64")
        .setOption("specification", "config/specification/sv-comp-reachability.spc")
        .setOption("symbolicBlockExecution.threads", Integer.toString(pThreads))
        .setOption(
            "symbolicBlockExecution.subtractKnownStates", Boolean.toString(pSubtractKnownStates))
        .setOption(
            "symbolicBlockExecution.alwaysPropagateViolationConditions",
            Boolean.toString(pAlwaysPropagateViolationConditions))
        .setOption("limits.time.wall", "60s")
        .build();
  }

  private IntegrationTestResult runProgram(String pProgram, int pThreads) throws Exception {
    return runProgram(pProgram, pThreads, configuration(pThreads));
  }

  private IntegrationTestResult runProgram(
      String pProgram, int pThreads, Configuration pConfiguration) throws Exception {
    Path program = tempFolder.getRoot().toPath().resolve("program" + pThreads + ".c");
    Files.writeString(program, pProgram);
    return IntegrationTestRunner.run(pConfiguration, program.toString());
  }

  @Test
  public void boundedLoopIsSafe() throws Exception {
    IntegrationTestRunner.run(configuration(0), PROGRAMS + "count_safe.c").assertIsSafe();
  }

  @Test
  public void boundedLoopIsUnsafe() throws Exception {
    IntegrationTestRunner.run(configuration(0), PROGRAMS + "count_unsafe.c").assertIsUnsafe();
  }

  @Test
  public void violationAfterGotoIntoLoopIsFound() throws Exception {
    IntegrationTestRunner.run(configuration(0), PROGRAMS + "complex_loop_unsafe.c")
        .assertIsUnsafe();
  }

  @Test
  public void withoutSubtractingKnownStates() throws Exception {
    IntegrationTestRunner.run(configuration(0, false), PROGRAMS + "count_safe.c").assertIsSafe();
    IntegrationTestRunner.run(configuration(0, false), PROGRAMS + "count_unsafe.c")
        .assertIsUnsafe();
  }

  /**
   * A block that already has a precondition sends the preimage of a violation condition on anyway,
   * which must not change a verdict: the preimage describes the same states that the block would
   * otherwise only check its own preconditions against.
   */
  @Test
  public void alwaysPropagatingViolationConditionsAgrees() throws Exception {
    for (int threads : new int[] {0, 2}) {
      Configuration configuration = configuration(threads, true, true);
      IntegrationTestRunner.run(configuration, PROGRAMS + "count_safe.c").assertIsSafe();
      IntegrationTestRunner.run(configuration, PROGRAMS + "count_unsafe.c").assertIsUnsafe();
      runProgram(CALLS.replace("CONDITION", "z == x + 2 && x == 7"), threads, configuration)
          .assertIsUnsafe();
      runProgram(BACKWARD_PROOF, threads, configuration).assertIsSafe();
      runProgram(FORWARD_PROOF, threads, configuration).assertIsSafe();
    }
  }

  @Test
  public void workStealingAgreesOnSafeProgram() throws Exception {
    IntegrationTestRunner.run(configuration(2), PROGRAMS + "count_safe.c").assertIsSafe();
  }

  @Test
  public void workStealingAgreesOnUnsafeProgram() throws Exception {
    IntegrationTestRunner.run(configuration(2), PROGRAMS + "count_unsafe.c").assertIsUnsafe();
  }

  @Test
  public void callsAreSafe() throws Exception {
    runProgram(CALLS.replace("CONDITION", "z != x + 2"), 0).assertIsSafe();
  }

  @Test
  public void callsAreUnsafe() throws Exception {
    runProgram(CALLS.replace("CONDITION", "z == x + 2 && x == 7"), 0).assertIsUnsafe();
  }

  @Test
  public void exhaustedBackwardExplorationProvesSafety() throws Exception {
    for (int threads : new int[] {0, 2}) {
      IntegrationTestResult result = runProgram(BACKWARD_PROOF, threads);
      result.assertIsSafe();
      assertThat(result.log()).contains("the backward exploration is exhausted");
    }
  }

  /**
   * With lazy initialization, a block is encoded only once a condition reaches it. Neither the
   * verdicts nor the proofs may change: a block that was never initialized never sent anything, so
   * nothing waits for it.
   */
  @Test
  public void lazyInitializationKeepsVerdictsAndProofs() throws Exception {
    Configuration lazy =
        Configuration.builder()
            .copyFrom(configuration(2))
            .setOption("symbolicBlockExecution.lazyInitialization", "true")
            .build();
    IntegrationTestRunner.run(lazy, PROGRAMS + "count_safe.c").assertIsSafe();
    IntegrationTestRunner.run(lazy, PROGRAMS + "count_unsafe.c").assertIsUnsafe();
    IntegrationTestResult backward = runProgram(BACKWARD_PROOF, 2, lazy);
    backward.assertIsSafe();
    assertThat(backward.log()).contains("the backward exploration is exhausted");
    IntegrationTestResult forward = runProgram(FORWARD_PROOF, 2, lazy);
    forward.assertIsSafe();
    assertThat(forward.log()).contains("the forward exploration is exhausted");
  }

  /**
   * Target-directed order changes which block a thread takes next, not which conditions it
   * analyses, so the verdicts and the proofs have to stay the same.
   */
  @Test
  public void targetDirectedOrderKeepsVerdictsAndProofs() throws Exception {
    Configuration directed =
        Configuration.builder()
            .copyFrom(configuration(2))
            .setOption("symbolicBlockExecution.lazyInitialization", "true")
            .setOption("symbolicBlockExecution.targetDirectedOrder", "true")
            .build();
    IntegrationTestRunner.run(directed, PROGRAMS + "count_safe.c").assertIsSafe();
    IntegrationTestRunner.run(directed, PROGRAMS + "count_unsafe.c").assertIsUnsafe();
    IntegrationTestResult backward = runProgram(BACKWARD_PROOF, 2, directed);
    backward.assertIsSafe();
    assertThat(backward.log()).contains("the backward exploration is exhausted");
    IntegrationTestResult forward = runProgram(FORWARD_PROOF, 2, directed);
    forward.assertIsSafe();
    assertThat(forward.log()).contains("the forward exploration is exhausted");
  }

  /** Target-directed order without lazy initialization, i.e. with every block queued at once. */
  @Test
  public void targetDirectedOrderWorksWithEagerInitialization() throws Exception {
    Configuration directed =
        Configuration.builder()
            .copyFrom(configuration(2))
            .setOption("symbolicBlockExecution.targetDirectedOrder", "true")
            .build();
    IntegrationTestRunner.run(directed, PROGRAMS + "count_safe.c").assertIsSafe();
    IntegrationTestRunner.run(directed, PROGRAMS + "count_unsafe.c").assertIsUnsafe();
  }

  @Test
  public void exhaustedForwardExplorationProvesSafety() throws Exception {
    for (int threads : new int[] {0, 2}) {
      IntegrationTestResult result = runProgram(FORWARD_PROOF, threads);
      result.assertIsSafe();
      assertThat(result.log()).contains("the forward exploration is exhausted");
    }
  }

  /**
   * Every allocation in the loop gets its own object, also though the block of the loop body is
   * encoded only once.
   */
  private static final String ALLOCATIONS =
      """
      extern void reach_error(void);
      extern void *malloc(unsigned long);
      int main(void) {
        int *p[3];
        int i;
        for (i = 0; i < 3; i++) {
          p[i] = malloc(sizeof(int));
          if (p[i] == 0) {
            return 0;
          }
          *p[i] = i;
        }
        if (CONDITION) {
          reach_error();
        }
        return 0;
      }
      """;

  /** A write through a pointer in one block is visible to the next block. */
  private static final String POINTER_TO_LOCAL =
      """
      extern void reach_error(void);
      extern int __VERIFIER_nondet_int(void);
      int main(void) {
        int x = 0;
        int *p = &x;
        if (__VERIFIER_nondet_int()) {
          *p = 5;
        } else {
          *p = 6;
        }
        if (CONDITION) {
          reach_error();
        }
        return 0;
      }
      """;

  @Test
  public void allocationsInLoopAreDistinct() throws Exception {
    runProgram(ALLOCATIONS.replace("CONDITION", "p[0] == p[1] || *p[0] != 0 || *p[2] != 2"), 0)
        .assertIsSafe();
    runProgram(ALLOCATIONS.replace("CONDITION", "*p[1] == 1"), 2).assertIsUnsafe();
  }

  @Test
  public void writesThroughPointersReachLaterBlocks() throws Exception {
    runProgram(POINTER_TO_LOCAL.replace("CONDITION", "x < 5"), 0).assertIsSafe();
    runProgram(POINTER_TO_LOCAL.replace("CONDITION", "x == 6"), 2).assertIsUnsafe();
  }

  /**
   * A function with branches called twice. A block that starts inside the function and contains the
   * returns to both call sites could return from the first call to the second call site.
   */
  private static final String TWO_CALLS =
      """
      extern void reach_error(void);
      int f(int a, int b) {
        int i = 0;
        if (a != b) {
          return 0;
        }
        if (i < a) {
          i++;
        }
        return i;
      }
      int main(void) {
        int x = f(1, 1);
        int y = f(1, 1);
        if (CONDITION) {
          reach_error();
        }
        return 0;
      }
      """;

  @Test
  public void callsReturnToTheirCallSite() throws Exception {
    runProgram(TWO_CALLS.replace("CONDITION", "x != y"), 0).assertIsSafe();
    runProgram(TWO_CALLS.replace("CONDITION", "x == 1 && y == 1"), 2).assertIsUnsafe();
  }

  /** A function used as a value is put in memory, which every block has to know in advance. */
  private static final String FUNCTION_POINTER =
      """
      extern void reach_error(void);
      extern int __VERIFIER_nondet_int(void);
      int inc(int x) { return x + 1; }
      int dec(int x) { return x - 1; }
      struct ops { int (*op)(int); };
      int main(void) {
        struct ops o;
        o.op = __VERIFIER_nondet_int() ? &inc : dec;
        int r = o.op(5);
        if (CONDITION) {
          reach_error();
        }
        return 0;
      }
      """;

  @Test
  public void functionPointersAreSupported() throws Exception {
    runProgram(FUNCTION_POINTER.replace("CONDITION", "r != 6 && r != 4"), 0).assertIsSafe();
    runProgram(FUNCTION_POINTER.replace("CONDITION", "r == 4"), 2).assertIsUnsafe();
  }

  /** memset repeats a byte over a struct, which Z3 used to reject as a bit vector of size zero. */
  private static final String MEMSET =
      """
      extern void reach_error(void);
      extern void *memset(void *s, int c, unsigned long n);
      extern void *malloc(unsigned long n);
      struct table { int count; char flag; long size; };
      int main(void) {
        struct table *t = malloc(sizeof(struct table));
        if (!t) {
          return 0;
        }
        memset(t, VALUE, sizeof(struct table));
        if (t->count != 0 || t->size != 0) {
          reach_error();
        }
        return 0;
      }
      """;

  @Test
  public void memsetIsSupported() throws Exception {
    runProgram(MEMSET.replace("VALUE", "'\\0'"), 0).assertIsSafe();
    runProgram(MEMSET.replace("VALUE", "1"), 2).assertIsUnsafe();
  }

  /**
   * A struct of pointers, written as a whole or field by field, and read byte by byte: the bytes
   * must see what the pointer fields hold.
   */
  private static final String BYTES_OF_POINTERS =
      """
      extern void reach_error(void);
      extern void *memset(void *, int, unsigned long);
      struct node { struct node *next; struct node *prev; };
      int main(void) {
        struct node n;
        WRITE
        unsigned char *b = (unsigned char *)&n;
        if (b[3] != 0) {
          reach_error();
        }
        return 0;
      }
      """;

  @Test
  public void bytesOfPointersAreKept() throws Exception {
    runProgram(BYTES_OF_POINTERS.replace("WRITE", "memset(&n, 0, sizeof(n));"), 0).assertIsSafe();
    runProgram(BYTES_OF_POINTERS.replace("WRITE", "n.next = 0; n.prev = 0;"), 2).assertIsSafe();
    runProgram(BYTES_OF_POINTERS.replace("WRITE", "memset(&n, 1, sizeof(n));"), 2).assertIsUnsafe();
  }

  @Test
  public void arraysAreSupported() throws Exception {
    IntegrationTestRunner.run(configuration(0), PROGRAMS + "simple_array_safe.c").assertIsSafe();
    IntegrationTestRunner.run(configuration(0), PROGRAMS + "simple_array_unsafe.c")
        .assertIsUnsafe();
  }
}
