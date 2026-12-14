// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0


// Declarations from <stdlib.h>, such that no preprocessor is needed
// (size_t is defined as the type of sizeof, because this program is used for ILP32 and LP64)
typedef __typeof__(sizeof(int)) size_t;

extern void *malloc(size_t size);
extern void free(void *ptr);


int fooPlus(int a, int b) {
  return a + b;
}


int fooMul(int a, int b) {
  return a * b;
}


int bar() {
  return 123;
}


int revBar() {
  return 321;
}


// Returns the pointer to function fooPlus() for selector being 1, function pointer fooMul() for selector being 0, and NULL else
int (*returnFunctionDependingOnInput(int selector))(int, int) {
    if (selector == 1) {
        return &fooPlus;
    } else if (selector == 0) {
        return fooMul;
    } else {
        return 0;
    }
}


// Returns result of the given function with the 2 arguments applied in the same order as they are given here
int useTwoArgFunctionPointerGiven(int arg1, int arg2, int (*func)(int, int)) {
  return func(arg1, arg2);
}


// Returns result of the function chosen with funSelector being applied on returnFunctionDependingOnInput() with the 2 arguments applied in the same order as they are given here
int getAndUseTwoArgFunctionPointerGiven(int arg1, int arg2, int funSelector) {
  return returnFunctionDependingOnInput(funSelector)(arg1, arg2);
}


// Returns result of the given function
int useNoArgFunctionPointerGiven(int (*func)()) {
  return func();
}


// This program tests basic function pointer usage with explicit and implicit &,
// as well as the pointers being used in functions and returned from functions to establish correct usage of function pointers.
// It is unsafe for ReachSafety/MemSafety/Memcleanup in ILP32 and LP64.
int main() {
  int* dummyMemory = malloc(sizeof(int)); // Only used to cause a memory leak
  int oneCorrect = 0;

  // Start with testing giving function pointers to functions and executing the function behind the pointer in a called function
  // Function pointers without arguments
  int (*barFunctionPtrNoAddressOp)() = bar;
  oneCorrect = oneCorrect || (useNoArgFunctionPointerGiven(barFunctionPtrNoAddressOp) != 123);

  int (*barFunctionPtrWithAddressOp)();
  barFunctionPtrWithAddressOp = &revBar;
  oneCorrect = oneCorrect || (useNoArgFunctionPointerGiven(barFunctionPtrWithAddressOp) != 321);

  oneCorrect = oneCorrect || (barFunctionPtrNoAddressOp() != 123); // barFunctionPtrNoAddressOp is still working and pointing to the correct function
  oneCorrect = oneCorrect || (barFunctionPtrWithAddressOp() != 321); // barFunctionPtrWithAddressOp is still working and pointing to the correct function


  // Function pointers with simple arguments
  int (*fooFunctionPtrNoAddressOp)(int,int);
  fooFunctionPtrNoAddressOp = fooPlus;
  int (*fooFunctionPtrWithAddressOp)(int,int) = &fooMul;

  oneCorrect = oneCorrect || (useTwoArgFunctionPointerGiven(1, 3, fooFunctionPtrNoAddressOp) != 4);
  oneCorrect = oneCorrect || (useTwoArgFunctionPointerGiven(1, 3, fooFunctionPtrWithAddressOp) != 3);

  oneCorrect = oneCorrect || (fooFunctionPtrNoAddressOp(1, 3) != 4); // fooFunctionPtrNoAddressOp is still working and pointing to the correct function
  oneCorrect = oneCorrect || (fooFunctionPtrWithAddressOp(1, 3) != 3); // fooFunctionPtrWithAddressOp is still working and pointing to the correct function


  // Test creation and return of function pointers in methods.
  // We override the existing ones, but in reverse!
  fooFunctionPtrNoAddressOp = returnFunctionDependingOnInput(0); // fooFunctionPtrNoAddressOp is assigned fooMult()!
  oneCorrect = oneCorrect || (fooFunctionPtrNoAddressOp(1, 3) != 3);
  fooFunctionPtrWithAddressOp = returnFunctionDependingOnInput(1); // fooFunctionPtrWithAddressOp is assigned fooPlus()!
  oneCorrect = oneCorrect || (fooFunctionPtrWithAddressOp(1, 3) != 4);

  oneCorrect = oneCorrect || (useTwoArgFunctionPointerGiven(1, 3, fooFunctionPtrNoAddressOp) != 3);
  oneCorrect = oneCorrect || (useTwoArgFunctionPointerGiven(1, 3, fooFunctionPtrWithAddressOp) != 4);


  // Test creation and execution of function pointers in methods.
  oneCorrect = oneCorrect || (getAndUseTwoArgFunctionPointerGiven(2, 4, 0) != 8); // fooMult(2, 4)
  oneCorrect = oneCorrect || (getAndUseTwoArgFunctionPointerGiven(3, 6, 1) != 9); // fooPlus(3, 6)

  // useTwoArgFunctionPointerGiven(1, 1, fooFunctionPtrNoAddressOp) = 1 -> fooPlus(2,4) = 6
  oneCorrect = oneCorrect || (getAndUseTwoArgFunctionPointerGiven(2, 4, useTwoArgFunctionPointerGiven(1, 1, fooFunctionPtrNoAddressOp)) != 6);

  // useTwoArgFunctionPointerGiven(0, 0, fooFunctionPtrWithAddressOp) = 0 -> fooMult(3,6) = 18
  oneCorrect = oneCorrect || (getAndUseTwoArgFunctionPointerGiven(3, 6, useTwoArgFunctionPointerGiven(0, 0, fooFunctionPtrWithAddressOp)) != 18);

  if (!oneCorrect) {
    goto ERROR; // Only reached if none of the checks is correct
  }

  free(dummyMemory);
  return 0;

  ERROR: // Unsafe for MemSafety/MemCleanup as well due to not freeing the malloced pointer
  return 1;
}
