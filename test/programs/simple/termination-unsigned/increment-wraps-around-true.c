// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern unsigned int __VERIFIER_nondet_uint(void);

// The loop ends, because x wraps around to 0
int main(void) {
  unsigned int x = __VERIFIER_nondet_uint();
  while (x != 0) {
    ++x;
  }
  return 0;
}
