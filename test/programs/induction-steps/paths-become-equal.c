// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The two paths differ before the loop and become equal in the first
// iteration, so the base case may cover one path by the other. The bug
// comes after several iterations.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "paths-become-equal.c", 15, "reach_error"); }
extern int __VERIFIER_nondet_int(void);

int main() {
  int y = 0;
  if (__VERIFIER_nondet_int()) {
    y = 5;
  }
  int c = 0;
  while (__VERIFIER_nondet_int()) {
    if (c == 4 && y == 0) {
      reach_error();
    }
    y = 0;
    c++;
  }
  return 0;
}
