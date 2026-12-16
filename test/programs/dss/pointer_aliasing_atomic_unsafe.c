// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
//
// An atomic builtin that returns the old value reads and writes its target on the
// same edge. The backward direction would have to encode these effects in reverse
// order, which it cannot do yet. It thus rejects the call, which makes this an
// UNKNOWN rather than the expected FALSE.

extern void abort(void);
extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() {
  __assert_fail("0", "pointer_aliasing_atomic_unsafe.c", 3, "reach_error");
}
extern int __VERIFIER_nondet_int(void);

int main(void) {
  int x = 5;
  int *p = &x;
  int old = __atomic_fetch_add(p, 1, 5);

  if (__VERIFIER_nondet_int()) {
    if (old == 5 && x == 6) {
      ERROR: { reach_error(); abort(); }
    }
  }
  return 0;
}
