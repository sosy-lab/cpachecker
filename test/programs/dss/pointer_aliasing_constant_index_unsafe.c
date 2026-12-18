// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
//
// The unsafe counterpart of pointer_aliasing_constant_index_safe.c: the element
// written with a constant index is the one the later block rejects.

extern void abort(void);
extern void __assert_fail(const char *, const char *, unsigned int, const char *)
    __attribute__((__nothrow__, __leaf__)) __attribute__((__noreturn__));
void reach_error() {
  __assert_fail("0", "pointer_aliasing_constant_index_unsafe.c", 3, "reach_error");
}
extern int __VERIFIER_nondet_int(void);

struct buffer {
  int len;
  unsigned char data[4];
};

int main(void) {
  struct buffer b;
  struct buffer *p = &b;

  p->data[0] = 7;
  p->len = 1;

  if (__VERIFIER_nondet_int()) {
    if (b.data[0] == 7) {
      ERROR: { reach_error(); abort(); }
    }
  }
  return 0;
}
