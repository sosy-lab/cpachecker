// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0


extern void abort(void);

void reach_error(void) {}
void __VERIFIER_error(void) {}

void __VERIFIER_assert(int cond) {
  if (!cond) {
    // Calls the error functions of both unreach-call variants (SV-COMP and CPAchecker tests).
    ERROR: { reach_error(); __VERIFIER_error(); abort(); }
  }
}


extern long __VERIFIER_nondet_long(void);


// LP64 version
int main() {
  long long_var = __VERIFIER_nondet_long();

  if (long_var <= -9000000000000000000LL) { // Prevents underflow and restricts long_var from -9000000000000000000LL to long max
    return 0;
  }
  long_var--;

  if (long_var >= 9000000000000000000LL) {
    return 0;
  }

  __VERIFIER_assert(long_var != -9000000000000000001LL); // Safe
 	
  __VERIFIER_assert(long_var != -9000000000000000000LL); // Fails -> long_var == -9000000000000000000

  return 0;
}