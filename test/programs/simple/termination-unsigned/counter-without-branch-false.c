// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern int __VERIFIER_nondet_int(void);

// The unsigned counter wraps around, but no branch depends on it
int main(void) {
  int x = __VERIFIER_nondet_int();
  unsigned int counter = 0;
  while (x > 0) {
    counter = counter + 1;
  }
  return 0;
}
