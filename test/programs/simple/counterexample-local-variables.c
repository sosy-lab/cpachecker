// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The counterexample check needs the values of variables with the same name in
// several functions and blocks.

extern void abort(void);
extern int __VERIFIER_nondet_int(void);
void reach_error(void) {}

struct pair {
  int a;
  int b[2];
};

int x = 0;

int first(int v) {
  int x = v;
  {
    int x = 3;
    v = v + x;
  }
  return v;
}

int second(int v) {
  int ret = v + 1;
  struct pair q;
  q.a = ret;
  q.b[1] = 2;
  return q.a + q.b[1];
}

int main(void) {
  int ret = __VERIFIER_nondet_int();
  int v = first(2);
  if (second(v) == 8 && ret == 5) {
    reach_error();
    abort();
  }
  return 0;
}
