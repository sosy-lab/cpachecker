// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The counterexample must not contain values of other variables for the memory
// behind the null pointer.

extern void abort(void);
extern int __VERIFIER_nondet_int(void);
void reach_error(void) {}

struct node {
  int value;
  struct node *next;
};

int main(void) {
  struct node *n = 0;
  struct node *m;
  int a = 1;
  m = n;
  if (m == 0) {
    a = 2;
  }
  m = n;
  if (a == 2 && __VERIFIER_nondet_int() == 5) {
    reach_error();
    abort();
  }
  return 0;
}
