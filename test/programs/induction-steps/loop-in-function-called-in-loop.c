// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// A loop in a function that a loop calls. Every path sets g to 0 before each
// check, so k-induction proves the program with a small k.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "loop-in-function-called-in-loop.c", 14, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int g = 0;

void f() {
  int j = 0;
  while (__VERIFIER_nondet_int()) {
    j++;
    g = 0;
  }
  if (g == 3) {
    reach_error();
  }
  g = 0;
}

int main() {
  while (__VERIFIER_nondet_int()) {
    g = 0;
    f();
    if (g != 0) {
      reach_error();
    }
  }
  f();
  return 0;
}
