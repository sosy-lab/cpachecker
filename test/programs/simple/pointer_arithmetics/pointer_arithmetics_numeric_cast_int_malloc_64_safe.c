// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// Declarations from <stdlib.h> and <stdint.h> (LP64), such that no preprocessor is needed
typedef unsigned long size_t;
typedef long intptr_t;
typedef unsigned long uintptr_t;

extern void *malloc(size_t size);
extern void free(void *ptr);

extern void abort(void);

void reach_error(void) {}
void __VERIFIER_error(void) {}

void __VERIFIER_assert(int cond) {
  if (!cond) {
    // Calls the error functions of both unreach-call variants (SV-COMP and CPAchecker tests).
    ERROR: { reach_error(); __VERIFIER_error(); abort(); }
  }
}

// Safe for reach- and memsafety
// This tests addresses cast to numbers, manipulated, and compared and/or cast to pointers and compared.
// Does not go out-of-bounds except for +1 object of the original memory.
// No operation overflows in this program!
int main() {
  // Sanity check that we use the correct byte sizes (int pointer in 64 bits is 8 bytes)
  __VERIFIER_assert(sizeof(int *) == 8);

  int memory_size = 10;
  int *ptr = malloc(memory_size*sizeof(int));
  if (ptr == 0) {
    return 0;
  }

  int *otherPtr = malloc(memory_size*sizeof(int));
  if (otherPtr == 0) {
    free(ptr);
    return 0;
  }

  // Ensure 32 bit size of int
  __VERIFIER_assert(sizeof(int) == 4);

  intptr_t intPtr = (intptr_t) ptr;
  uintptr_t uintPtr = (uintptr_t) ptr;
  long long llPtr = (long long) ptr;
  unsigned long ulPtr = (unsigned long) ptr;

  for (int i = 0; i < memory_size; i++) {
    __VERIFIER_assert((int *) intPtr == ptr);
    __VERIFIER_assert((int *) uintPtr == ptr);
    __VERIFIER_assert((int *) llPtr == ptr);
    __VERIFIER_assert((int *) ulPtr == ptr);
    __VERIFIER_assert(intPtr == (intptr_t) ptr);
    __VERIFIER_assert(uintPtr == (uintptr_t) ptr);
    __VERIFIER_assert(llPtr == (long long) ptr);
    __VERIFIER_assert(ulPtr == (unsigned long) ptr);

    *(int *) intPtr = i;
    *otherPtr = i + 1;

    ptr++;
    otherPtr++;
    intPtr = intPtr + 4;
    uintPtr = uintPtr + 4;
    llPtr = llPtr + 4;
    ulPtr = ulPtr + 4;
  }

  for (int i = memory_size - 1; i >= 0; i--) {
    __VERIFIER_assert(ptr == ptr);

    __VERIFIER_assert(otherPtr == otherPtr);

    // Check that the cast values are consistent before decrements
    __VERIFIER_assert((int *) intPtr == ptr);
    __VERIFIER_assert((int *) uintPtr == ptr);
    __VERIFIER_assert((int *) llPtr == ptr);
    __VERIFIER_assert((int *) ulPtr == ptr);
    __VERIFIER_assert(intPtr == (intptr_t) ptr);
    __VERIFIER_assert(uintPtr == (uintptr_t) ptr);
    __VERIFIER_assert(llPtr == (long long) ptr);
    __VERIFIER_assert(ulPtr == (unsigned long) ptr);

    // TODO: find out whether this can be negative and add appropriate tests
    // intptr_t intPtr_before_dec = intPtr;
    uintptr_t uintPtr_before_dec = uintPtr;
    long long llPtr_before_dec = llPtr;
    unsigned long ulPtr_before_dec = ulPtr;

    ptr--;
    otherPtr--;
    intPtr = intPtr - 4;
    uintPtr = uintPtr - 4;
    llPtr = llPtr - 4;
    ulPtr = ulPtr - 4;

    // Check that the cast values are consistent after decrements
    // Decrementing an integer pointer is equal to subtracting 4 bytes from its address
    __VERIFIER_assert(intPtr == (intptr_t) ptr);
    __VERIFIER_assert(uintPtr == (uintptr_t) ptr);
    __VERIFIER_assert(llPtr == (long long) ptr);
    __VERIFIER_assert(ulPtr == (unsigned long) ptr);

    __VERIFIER_assert((int *) intPtr == ptr);
    __VERIFIER_assert((int *) uintPtr == ptr);
    __VERIFIER_assert((int *) llPtr == ptr);
    __VERIFIER_assert((int *) ulPtr == ptr);

    __VERIFIER_assert(*(int *) intPtr == i);
    __VERIFIER_assert(*(int *) uintPtr == i);
    __VERIFIER_assert(*(int *) llPtr == i);
    __VERIFIER_assert(*(int *) ulPtr == i);

    // Distance to itself
    __VERIFIER_assert(intPtr - intPtr == 0);
    __VERIFIER_assert(uintPtr - uintPtr == 0);
    __VERIFIER_assert(llPtr - llPtr == 0);
    __VERIFIER_assert(ulPtr - ulPtr == 0);

    // Distance to before dec
    __VERIFIER_assert(uintPtr_before_dec - uintPtr == 4);
    __VERIFIER_assert(llPtr - llPtr_before_dec == -4);
    __VERIFIER_assert(ulPtr - ulPtr_before_dec == -4);

    // intptr_t can be negative (i think), but long long can fit the entire pointer in its positive range, hence they are NEVER negative!
    __VERIFIER_assert(uintPtr_before_dec > uintPtr);
    __VERIFIER_assert(ulPtr_before_dec > ulPtr);
    __VERIFIER_assert(llPtr_before_dec > llPtr);

    __VERIFIER_assert(uintPtr_before_dec >= uintPtr);
    __VERIFIER_assert(ulPtr_before_dec >= ulPtr);
    __VERIFIER_assert(llPtr_before_dec >= llPtr);

    __VERIFIER_assert( !(uintPtr_before_dec < uintPtr));
    __VERIFIER_assert(!(ulPtr_before_dec < ulPtr));
    __VERIFIER_assert(!(llPtr_before_dec < llPtr));

    __VERIFIER_assert(!(uintPtr_before_dec <= uintPtr));
    __VERIFIER_assert(!(ulPtr_before_dec <= ulPtr));
    __VERIFIER_assert(!(llPtr_before_dec <= llPtr));

    __VERIFIER_assert(uintPtr_before_dec != uintPtr);
    __VERIFIER_assert(ulPtr_before_dec != ulPtr);
    __VERIFIER_assert(llPtr_before_dec != llPtr);

    __VERIFIER_assert(!(uintPtr + 1 < uintPtr));
    __VERIFIER_assert(!(ulPtr + 1 < ulPtr));
    __VERIFIER_assert(!(llPtr + 1 < llPtr));

    __VERIFIER_assert(uintPtr + 1 >= uintPtr);
    __VERIFIER_assert(ulPtr + 1 >= ulPtr);
    __VERIFIER_assert(llPtr + 1 >= llPtr);

    __VERIFIER_assert(uintPtr + 1 > uintPtr);
    __VERIFIER_assert(ulPtr + 1 > ulPtr);
    __VERIFIER_assert(llPtr + 1 > llPtr);

    __VERIFIER_assert(intPtr <= intPtr);
    __VERIFIER_assert(uintPtr <= uintPtr);
    __VERIFIER_assert(llPtr <= llPtr);
    __VERIFIER_assert(ulPtr <= ulPtr);

    __VERIFIER_assert(intPtr >= (intptr_t) ptr);
    __VERIFIER_assert(uintPtr >= (uintptr_t) ptr);
    __VERIFIER_assert(llPtr >= (long long) ptr);
    __VERIFIER_assert(ulPtr >= (unsigned long) ptr);

    __VERIFIER_assert(!(intPtr != (intptr_t) ptr));
    __VERIFIER_assert(!(uintPtr != (uintptr_t) ptr));
    __VERIFIER_assert(!(llPtr != (long long) ptr));
    __VERIFIER_assert(!(ulPtr != (unsigned long) ptr));
  }

  int * ptrPlusOne = 1 + ptr;
  int * ptrPlusNine = ptr + 9;
  int * ptrPlusTen = ptr + 10; // Defined and valid according to C11 standard §6.5.6.8 

  // Transform to unsigned long, increment by hand (size is depending on 32/64 bit!) and back
  ulPtr = (unsigned long) ptr;

  __VERIFIER_assert((ulPtr + 4) == (unsigned long) ptrPlusOne);

  __VERIFIER_assert((ulPtr + 1) != (unsigned long) ptrPlusOne);

  __VERIFIER_assert((ulPtr + 1) != (unsigned long) ptr);
  __VERIFIER_assert((ulPtr - 1) != (unsigned long) ptr);

  __VERIFIER_assert((ulPtr + 2) != (unsigned long) ptrPlusOne);

  __VERIFIER_assert((ulPtr + 2) != (unsigned long) ptr);
  __VERIFIER_assert((ulPtr - 2) != (unsigned long) ptr);

  __VERIFIER_assert((ulPtr + 3) != (unsigned long) ptrPlusOne);

  __VERIFIER_assert((ulPtr + 3) != (unsigned long) ptr);
  __VERIFIER_assert((ulPtr - 3) != (unsigned long) ptr);


  int * ptrPlusOneIntButByHand = (int *) (ulPtr + 4);
  __VERIFIER_assert(ptrPlusOneIntButByHand == ptrPlusOne);

  int * ptrPlusOneByteButByHand = (int *) (ulPtr + 1);
  __VERIFIER_assert(ptrPlusOneByteButByHand != ptr);
  __VERIFIER_assert(ptrPlusOneByteButByHand != ptrPlusOne);
  __VERIFIER_assert(ptrPlusOneByteButByHand != (ptr + 2));
  __VERIFIER_assert(ptrPlusOneByteButByHand != (ptr + 3));


  int * ptrPlusTwoByteButByHand = (int *) (ulPtr + 2);
  __VERIFIER_assert(ptrPlusTwoByteButByHand != ptr);
  __VERIFIER_assert(ptrPlusTwoByteButByHand != ptrPlusOne);
  __VERIFIER_assert(ptrPlusTwoByteButByHand != (ptr + 2));
  __VERIFIER_assert(ptrPlusTwoByteButByHand != (ptr + 3));

  int * ptrPlusThreeByteButByHand = (int *) (ulPtr + 3);
  __VERIFIER_assert(ptrPlusThreeByteButByHand != ptr);
  __VERIFIER_assert(ptrPlusThreeByteButByHand != ptrPlusOne);
  __VERIFIER_assert(ptrPlusThreeByteButByHand != (ptr + 2));
  __VERIFIER_assert(ptrPlusThreeByteButByHand != (ptr + 3));


  int * ptrMinusOneByteButByHand = (int *) (ulPtr - 1);
  __VERIFIER_assert(ptrMinusOneByteButByHand != ptr);
  __VERIFIER_assert(ptrMinusOneByteButByHand != ptrPlusOne);
  __VERIFIER_assert(ptrMinusOneByteButByHand != (ptr + 2));
  __VERIFIER_assert(ptrMinusOneByteButByHand != (ptr + 3));

  __VERIFIER_assert(ulPtr != 0); // We know this is impossible due to ptr not being null
  
  __VERIFIER_assert((ulPtr + 4) != 1); // impossible to reach as ptr can not be 0

  __VERIFIER_assert((ulPtr + 4) != 4); // impossible to reach as ptr can not be 0 (ptr can theoretically start 1 byte in, so at "4", so the minimum value of ulPtr + 4 is 8)

  // Test the same with types guaranteed to hold all (void) pointers
  intPtr = (intptr_t) ptr;

  __VERIFIER_assert((intPtr + 4) == (intptr_t) ptrPlusOne);
  __VERIFIER_assert((int *)(intPtr + 4) == ptrPlusOne);

  __VERIFIER_assert((intPtr + (9*4)) == (intptr_t) ptrPlusNine);
  __VERIFIER_assert((int *)(intPtr + (9*4)) == ptrPlusNine);

  __VERIFIER_assert((intPtr + (10*4)) == (intptr_t) ptrPlusTen);
  __VERIFIER_assert((int *)(intPtr + (10*4)) == ptrPlusTen);

  uintPtr = (uintptr_t) ptr;

  __VERIFIER_assert((uintPtr + 4) == (uintptr_t) ptrPlusOne);
  __VERIFIER_assert((int *)(uintPtr + 4) == ptrPlusOne);

  __VERIFIER_assert((uintPtr + (9*4)) == (uintptr_t) ptrPlusNine);
  __VERIFIER_assert((int *)(uintPtr + (9*4)) == ptrPlusNine);

  __VERIFIER_assert((uintPtr + (10*4)) == (uintptr_t) ptrPlusTen);
  __VERIFIER_assert((int *)(uintPtr + (10*4)) == ptrPlusTen);

  __VERIFIER_assert((int *)(uintPtr + 8) == (int *)(intPtr + 8));


  // Check some pointers (generated out of the 2 originals) for value consistency
  __VERIFIER_assert(*(int *)(uintPtr + 8) == *(int *)(intPtr + 16) - 2);
    __VERIFIER_assert(*(int *)(uintPtr + 8) == 2);
    __VERIFIER_assert(*(int *)(uintPtr + 8) == *otherPtr + 1);
    __VERIFIER_assert(*(int *)(ulPtr + 4) == 1);
  

  free((int *)uintPtr); // initial pointer, so this is safe
  free((int *)(unsigned long)otherPtr);
  return 0; // Also memory unsafe due to not being freed in case of assertion failure
}
