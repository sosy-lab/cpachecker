// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
//
// The strings differ when they are compared and become equal only afterwards. The
// backward direction visits strcpy first, so knowledge that it makes the strings
// equal must not be used for the earlier comparison, or the violation is missed.
// Backward formula construction cannot encode strcpy yet and rejects it, which
// makes this an UNKNOWN rather than the expected FALSE.

extern void abort(void);
extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() {
  __assert_fail("0", "pointer_aliasing_strcpy_unsafe.c", 3, "reach_error");
}
extern int __VERIFIER_nondet_int(void);
extern int strcmp(const char *, const char *);
extern char *strcpy(char *, const char *);

int main(void) {
  char a[2];
  char b[2];
  a[0] = 'x';
  a[1] = 0;
  b[0] = 'y';
  b[1] = 0;

  int different = strcmp(a, b);
  strcpy(a, b);

  if (__VERIFIER_nondet_int()) {
    if (different != 0) {
      ERROR: { reach_error(); abort(); }
    }
  }
  return 0;
}
