// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern unsigned long __VERIFIER_nondet_ulong(void);
void reach_error() {}

struct list {
  int data;
  unsigned long length;
  unsigned long size;
  unsigned long item;
  int alloc;
};

int main() {
  struct list l = {0, __VERIFIER_nondet_ulong(), __VERIFIER_nondet_ulong(), __VERIFIER_nondet_ulong(), 0};
  if (l.length == 1 && l.size == 2 && l.item == 3) {
    reach_error();
  }
  return 0;
}
