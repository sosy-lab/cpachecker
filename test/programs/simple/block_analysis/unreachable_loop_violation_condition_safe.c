// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The first loop never terminates, so the second loop is unreachable. DSS learns this only after
// refining counter < 4, which makes the block that leaves the first loop report an unreachable
// block end. The second loop is its own predecessor and never receives a summary. It used to
// explore every violation condition it sent to itself speculatively and send it back extended by
// one more iteration (rounds is unknown there), forever.

extern void abort(void);
extern void __assert_fail(const char *, const char *, unsigned int, const char *) __attribute__ ((__nothrow__ , __leaf__)) __attribute__ ((__noreturn__));
void reach_error() { __assert_fail("0", "unreachable_loop_violation_condition_safe.c", 3, "reach_error"); }

int rounds = 4;

int main() {
  int counter = 0;
  while (counter < 4) {
  }
  int i = 0;
  while (i < rounds - 1) {
    i++;
  }
  if (counter != 4) {
    reach_error();
    abort();
  }
  return 0;
}
