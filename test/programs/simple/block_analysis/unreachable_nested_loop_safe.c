// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// Like unreachable_loop_violation_condition_safe.c, but the unreachable loop spans several blocks
// because it contains another loop. Resetting only the own precondition of a self-loop block does
// not stop it from unrolling the violation condition forever.

extern void abort(void);
extern void __assert_fail(const char *, const char *, unsigned int, const char *) __attribute__ ((__nothrow__ , __leaf__)) __attribute__ ((__noreturn__));
void reach_error() { __assert_fail("0", "unreachable_nested_loop_safe.c", 3, "reach_error"); }

int rounds = 4;

int main() {
  int counter = 0;
  while (counter < 4) {
  }
  int i = 0;
  while (i < rounds - 1) {
    int j = 0;
    while (j < rounds) {
      j++;
    }
    i++;
  }
  if (counter != 4) {
    reach_error();
    abort();
  }
  return 0;
}
