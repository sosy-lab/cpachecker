// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The bug needs three iterations of the outer loop, and the inner loop
// iterates three times in each of them. Every induction step thus abstracts
// the inner loop before the outer loop reaches the bug.

extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() { __assert_fail("0", "nested-loop-with-late-bug.c", 15, "reach_error"); }

int main() {
  int x = 0;
  while (x < 10) {
    int y = 0;
    while (y < 3) {
      y++;
    }
    x++;
    if (x == 3) {
      reach_error();
    }
  }
  return 0;
}
