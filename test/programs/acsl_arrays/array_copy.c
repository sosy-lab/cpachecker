// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

extern unsigned __VERIFIER_nondet_int();
extern void __VERIFIER_assume(int);

int main() {
    int size = 1000000;
    int s[size];
    int d[size];


    for (int i = 0; i < size; i++) {
        d[i] = s[i];
    }

    if (d[size-10] != s[size-10]) {
        ERROR: return 1;
    }
    return 0;
}