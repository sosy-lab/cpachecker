// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern void *malloc(unsigned long size);
extern void free(void *ptr);
extern int __VERIFIER_nondet_int(void);

void leak(void) {
  int *p = malloc(sizeof(int));
}

void noLeak(void) {
  int *p = malloc(sizeof(int));
  free(p);
}

int main(void) {
  if (__VERIFIER_nondet_int()) {
    leak();
  } else {
    noLeak();
  }
  return 0;
}
