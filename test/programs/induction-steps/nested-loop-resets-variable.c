// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// Both loops set g to 0 before the check after the inner loop, so k-induction
// proves the program with k = 1, if the inner loop of an induction step does
// not forget g.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "nested-loop-resets-variable.c", 15, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int main() {
  int g = 0;
  while (__VERIFIER_nondet_int()) {
    g = 0;
    while (__VERIFIER_nondet_int()) {
      g = 0;
    }
    if (g == 3) {
      reach_error();
    }
    g = 0;
  }
  return 0;
}
