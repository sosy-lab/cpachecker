// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern void abort(void);
extern int __VERIFIER_nondet_int(void);
void reach_error(void) {}

typedef unsigned char small;
typedef unsigned int big;

int main(void) {
  const small s = 1;
  big b = 300;
  int c = __VERIFIER_nondet_int();
  // The common type of the operands is unsigned int, not the type of the last operand
  big result = c ? b : s;
  if (c && result != 300) {
    reach_error();
    abort();
  }
  return 0;
}
