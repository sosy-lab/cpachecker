// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// Contains statements of the different types that the export of ghost updates distinguishes.
// This program is only parsed and never executed.

typedef _Atomic int atomic_int;
extern void __VERIFIER_atomic_begin(void);
extern int __VERIFIER_nondet_int(void);
extern int pthread_join(unsigned long t, void **r);
extern void abort(void);

atomic_int flag;
int x;

int main() {
  int y = 1;
  int z;
  x += 3;
  x = __VERIFIER_nondet_int();
  x++;
  flag = 4;
  __VERIFIER_atomic_begin();
  pthread_join(0, 0);
  x = pthread_join(1, 0);
  abort();
  return 0;
}
