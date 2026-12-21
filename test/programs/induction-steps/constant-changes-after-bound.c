// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// x is 0 at the first visits of the loop head and becomes 1 later, so an
// induction step that keeps x = 0 must not prove the program.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "constant-changes-after-bound.c", 14, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int main() {
  int x = 0;
  int z = 0;
  int i = 0;
  while (__VERIFIER_nondet_int()) {
    if (z == 1) {
      reach_error();
    }
    z = x;
    if (i == 2) {
      x = 1;
    }
    i++;
  }
  return 0;
}
