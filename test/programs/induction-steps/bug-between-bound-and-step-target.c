// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The bug needs six arrivals at the loop head. With k = 3, the base case
// ends at arrival five, and a step must start from the second arrival to
// report the bug with a counter of k.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "bug-between-bound-and-step-target.c", 15, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int main() {
  int i = 0;
  while (__VERIFIER_nondet_int()) {
    if (i == 5) {
      reach_error();
    }
    if (i < 10) {
      i++;
    }
  }
  return 0;
}
