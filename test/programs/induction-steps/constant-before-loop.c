// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// x is 0 before the loop and never changes. The property is not k-inductive
// without this, but holds from every induction step that keeps x = 0.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "constant-before-loop.c", 14, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int main() {
  int x = 0;
  int i = 0;
  while (__VERIFIER_nondet_int()) {
    if (x == 1) {
      reach_error();
    }
    i++;
  }
  return 0;
}
