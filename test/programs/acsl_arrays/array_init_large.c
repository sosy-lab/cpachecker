// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
extern void __assert_fail(const char *assertion, const char *file, unsigned int line, const char *function) __attribute__ ((__nothrow__ , __leaf__)) __attribute__ ((__noreturn__));
void reach_error() { __assert_fail("0", "array_init_large.c", 9, "reach_error"); }

int main() {
    int size = 1000000;

    int A[size];

    int i = 0;
    while (i < size) {
        A[i] = 42;
        i = i + 1;
    }

    if (A[size-10]!=42){
    ERROR: reach_error();
    }
    return 0;
}