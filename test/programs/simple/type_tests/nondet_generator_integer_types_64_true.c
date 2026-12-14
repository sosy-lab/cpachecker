// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0


// Definitions from <stdbool.h> and <stddef.h> (LP64), such that no preprocessor is needed
typedef _Bool bool;
enum { false = 0, true = 1 };
typedef unsigned long size_t;

extern void abort(void);

void reach_error(void) {}
void __VERIFIER_error(void) {}

void __VERIFIER_assert(int cond) {
  if (!cond) {
    // Calls the error functions of both unreach-call variants (SV-COMP and CPAchecker tests).
    ERROR: { reach_error(); __VERIFIER_error(); abort(); }
  }
}


// This file should be kept up to date with the SV-COMPs defined __VERIFIER_nondet_X() API!
// __VERIFIER_nondet_X() defined types according to SV-COMP 2026:
// bool, char, int, int128, float, double, loff_t, long, longlong, pchar, pthread_t, sector_t, 
// short, size_t, u32, uchar, uint, uint128, ulong, ulonglong, unsigned, ushort
// This program only tests numeric types. So pchar etc. are not tested!


extern bool __VERIFIER_nondet_bool(void);

extern char __VERIFIER_nondet_char(void);
extern unsigned char __VERIFIER_nondet_uchar(void);

extern short __VERIFIER_nondet_short(void);
extern unsigned short __VERIFIER_nondet_ushort(void);

extern int __VERIFIER_nondet_int(void);
extern unsigned int __VERIFIER_nondet_uint(void);
extern unsigned __VERIFIER_nondet_unsigned(void); // shorthand for unsigned int

// Can happen in the competition for example
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;
typedef unsigned long u64;
extern u8 __VERIFIER_nondet_u8(void);   // Legacy. Not explicitly listed, but sometimes used. Just a unsigned char for LP64.
extern u16 __VERIFIER_nondet_u16(void); // Legacy. Not explicitly listed, but sometimes used. Just a unsigned short for LP64.
extern u32 __VERIFIER_nondet_u32(void); // Legacy. Just a unsigned int for LP64.
extern u64 __VERIFIER_nondet_u64(void); // Legacy. Not explicitly listed, but sometimes used. Just a unsigned long for LP64.

extern size_t __VERIFIER_nondet_size_t(void); // Defined as unsigned and large enough to hold the return of the sizeof() function. At least 65535 big.

extern long __VERIFIER_nondet_long(void);
extern unsigned long __VERIFIER_nondet_ulong(void);

extern long long __VERIFIER_nondet_longlong(void);
extern unsigned long long __VERIFIER_nondet_ulonglong(void);

extern __int128 __VERIFIER_nondet_int128(void); // GCC extension. Only available on 64 bit systems before C23!
extern unsigned __int128 __VERIFIER_nondet_uint128(void); // GCC extension. Only available on 64 bit systems before C23!

extern float __VERIFIER_nondet_float(void);
extern double __VERIFIER_nondet_double(void);


// TODO: add test program that tests casting to correct range (essentially this program, but starting from a type thats larger.)

// Safe for AssertionSafety only if all return the correct result
// This tests that an analysis sticks to the correct types of values in LP64
// If you have doubts about whether this program has signed under/overflows:
// you can check for signed overflows in GCC using the flag -ftrapv (the program stops if an overflow is detected)
int main() {
  
  // Bools
  // Notes: bools are just defined as 0 (false) and 1 (true). 
  // Hence every calculation is just performed as if there is these numbers.
  // Casting to bool (bool == _Bool) however work the following: 0 becomes false, all non 0 become true.
  __VERIFIER_assert(false + 1 == true);
  __VERIFIER_assert((bool) (true + 1) == true);
  __VERIFIER_assert(true != false);
  __VERIFIER_assert(false + false == false);
  __VERIFIER_assert(true + false == true);
  __VERIFIER_assert((bool) (true + true) == true);
  __VERIFIER_assert(true < 2);
  __VERIFIER_assert(true < 2);
  __VERIFIER_assert(false > -1);
  __VERIFIER_assert(false > -1);
  __VERIFIER_assert((bool) 2 < 2);
  __VERIFIER_assert((bool) 2 > -1);
  __VERIFIER_assert((bool) -1 < 2);
  __VERIFIER_assert((bool) -1 > -1);

  bool nondet_bool = __VERIFIER_nondet_bool();
  __VERIFIER_assert(nondet_bool == true || nondet_bool == false); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != 2); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != 127); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != 32767); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != 65535); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != 2147483647); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool < 2); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool != -2147483648); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_bool > -1); // Your analysis is unsound if this fails

  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert((bool) (__VERIFIER_nondet_bool() + 1) == true); // Either (bool) 1 == true or (bool) 2 == true
  __VERIFIER_assert(__VERIFIER_nondet_bool() != 2); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != 127); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != 32767); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != 65535); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != 2147483647); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() < 2); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() != -2147483648); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_bool() > -1); // Your analysis is unsound if this fails


  // Chars
  // Establish min and max of type char, as well as correct casting for it
  __VERIFIER_assert((char) -129 == 127);
  __VERIFIER_assert((char) 128 == -128);

  char nondet_char = __VERIFIER_nondet_char();
  __VERIFIER_assert(nondet_char != 128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_char != -129); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_char < 128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_char > -129); // Your analysis is unsound if this fails

  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_char() != 128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_char() != -129); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_char() < 128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_char() > -129); // Your analysis is unsound if this fails

  // Establish the max and min of unsigned chars and their casting
  __VERIFIER_assert(((unsigned char) (255 + 1)) == 0);
  __VERIFIER_assert(((unsigned char) (0 - 1)) == 255);

  unsigned char nondet_uchar = __VERIFIER_nondet_uchar();
  __VERIFIER_assert(nondet_uchar != 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uchar != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uchar < 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uchar > -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_uchar() != 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uchar() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uchar() < 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uchar() > -1); // Your analysis is unsound if this fails

  u8 nondet_u8 = __VERIFIER_nondet_u8();
  __VERIFIER_assert(nondet_u8 != 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u8 != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u8 < 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u8 > -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_u8() != 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u8() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u8() < 256); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u8() > -1); // Your analysis is unsound if this fails


  // Shorts
  // Establish min and max of type short, as well as correct casting for it
  __VERIFIER_assert((short) -32769 == 32767);
  __VERIFIER_assert((short) 32768 == -32768);

  short nondet_short = __VERIFIER_nondet_short();
  __VERIFIER_assert(nondet_short != 32768); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_short != -32769); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_short < 32768); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_short > -32769); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_short() != 32768); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_short() != -32769); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_short() < 32768); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_short() > -32769); // Your analysis is unsound if this fails

  // Establish min and max of unsigned short, as well as correct casting for it
  __VERIFIER_assert(((unsigned short) (65535 + 1)) == 0);
  __VERIFIER_assert(((unsigned short) (0 - 1)) == 65535);

  unsigned short nondet_ushort = __VERIFIER_nondet_ushort();
  __VERIFIER_assert(nondet_ushort != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ushort != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ushort < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ushort > -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_ushort() != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ushort() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ushort() < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ushort() > -1); // Your analysis is unsound if this fails

  size_t nondet_size_t = __VERIFIER_nondet_size_t();
  __VERIFIER_assert(nondet_size_t != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_size_t != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_size_t < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_size_t > -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_size_t() != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_size_t() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_size_t() < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_size_t() > -1); // Your analysis is unsound if this fails

  u16 nondet_u16 = __VERIFIER_nondet_u16();
  __VERIFIER_assert(nondet_u16 != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u16 != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u16 < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u16 > -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_u16() != 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u16() != -1); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u16() < 65536); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u16() > -1); // Your analysis is unsound if this fails


  // Integers
  // Establish min and max of type int, as well as correct casting for it
  __VERIFIER_assert((int) (-2147483649ll) != 2147483648ll);
  __VERIFIER_assert((int) (2147483648ll) != -2147483649ll);

  int nondet_int = __VERIFIER_nondet_int();
  __VERIFIER_assert(nondet_int != 2147483648ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_int != -2147483649ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_int < 2147483648ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_int > -2147483649ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_int() != 2147483648ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_int() != -2147483649ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_int() < 2147483648ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_int() > -2147483649ll); // Your analysis is unsound if this fails

  // Base tests for unsigned overflows to establish unsigned int min and max bounds
  __VERIFIER_assert(4294967295u + 1 == 0);
  __VERIFIER_assert(0u - 1 == 4294967295);
  __VERIFIER_assert(4294967295u + 1 == 0u);
  __VERIFIER_assert(0u - 1 == 4294967295u);
  __VERIFIER_assert(4294967295u + 1u == 0);
  __VERIFIER_assert(0 - 1u == 4294967295);
  __VERIFIER_assert(4294967295u + 1u == 0u);
  __VERIFIER_assert(0 - 1u == 4294967295u);

  unsigned int nondet_uint = __VERIFIER_nondet_uint();
  __VERIFIER_assert(nondet_uint != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uint != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uint < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_uint > -1ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_uint() != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uint() != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uint() < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_uint() > -1ll); // Your analysis is unsound if this fails

  unsigned nondet_unsigned = __VERIFIER_nondet_unsigned();
  __VERIFIER_assert(nondet_unsigned != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_unsigned != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_unsigned < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_unsigned > -1ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_unsigned() != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_unsigned() != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_unsigned() < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_unsigned() > -1ll); // Your analysis is unsound if this fails

  u32 nondet_u32 = __VERIFIER_nondet_u32();
  __VERIFIER_assert(nondet_u32 != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u32 != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u32 < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u32 > -1ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_u32() != 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u32() != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u32() < 4294967296ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u32() > -1ll); // Your analysis is unsound if this fails


  // Longs (in LP64 they are larger than int and ranges from -9223372036854775808 to 9223372036854775807)
  // We need 128 bit integers to compare them (or (unsigned) long long) with something thats larger/smaller
  // You can check for signed overflows in GCC using the flag -ftrapv (the program stops if an overflow is detected)
  // First, some base tests with consts
  long long longMax = 9223372036854775807l;
  long long longlongMax = 9223372036854775807ll;
  __VERIFIER_assert(longMax == longlongMax);
  __int128 longMaxAsInt128 = 9223372036854775807ll;
  long longMin = -9223372036854775807l - 1; // This does not underflow! The min value for long (and long long) for LP64 can not be expressed as const!
  long long longlongMin = -9223372036854775807ll - 1; // This does not underflow!
  __VERIFIER_assert(longMin < 0); // Proof that the - 1 does not cause underflow!
  __VERIFIER_assert(longMin == longlongMin);
  __VERIFIER_assert((long) (longMin - 1lu) == longMax); // We need to prevent signed overflows!
  __VERIFIER_assert(longMin == (long) (longMax + 1lu));
  __VERIFIER_assert((long long) (longlongMin - 1llu) == longlongMax);
  __VERIFIER_assert(longlongMin == (long long) (longlongMax + 1llu));
  __int128 longMinAsInt128 = -9223372036854775807ll - 1;
  __int128 ulongMaxAsInt128 = 18446744073709551615llu;
  __VERIFIER_assert(longMin == longMinAsInt128);
  __VERIFIER_assert(longMax == longMaxAsInt128);
  __VERIFIER_assert((long) (longMin - 1lu) != longMinAsInt128 - 1);
  __VERIFIER_assert((long) (longMax + 1lu) != longMaxAsInt128 + 1);
  __VERIFIER_assert(longMinAsInt128 < longMaxAsInt128);
  __VERIFIER_assert(longMinAsInt128 < 0);
  __VERIFIER_assert(ulongMaxAsInt128 > longMaxAsInt128);
  unsigned long ulongMax = 18446744073709551615lu;
  unsigned long long ulonglongMax = 18446744073709551615llu;
  __VERIFIER_assert(ulongMax == ulonglongMax);
  __VERIFIER_assert(ulongMax + 1 == 0);
  __VERIFIER_assert(ulongMax + 1 == 0);
  __VERIFIER_assert(ulongMax == 0lu - 1);
  __VERIFIER_assert(ulonglongMax == 0llu - 1);
  // You can't declare consts that are larger than (unsigned) long long
  __int128 longMaxPlusOneAsInt128 = longMaxAsInt128 + 1;
  __int128 longMinMinusOneAsInt128 = longMinAsInt128 - 1;
  __int128 ulongMaxPlusOneAsInt128 = ulongMaxAsInt128 + 1;
  __VERIFIER_assert(longMaxPlusOneAsInt128 > longMaxAsInt128);
  __VERIFIER_assert(longMinMinusOneAsInt128 < longMinAsInt128);
  __VERIFIER_assert(ulongMaxPlusOneAsInt128 > ulongMaxAsInt128);
  long long loeng = 9223372036854775807l;
  unsigned long long uloeng = -9223372036854775807ll - 1;
  unsigned long long uloengMax = 18446744073709551615lu;
  __VERIFIER_assert(longMaxPlusOneAsInt128 > loeng);
  __VERIFIER_assert(longMinMinusOneAsInt128 < uloeng);
  __VERIFIER_assert(ulongMaxPlusOneAsInt128 > uloengMax);


  long nondet_long = __VERIFIER_nondet_long();
  __VERIFIER_assert(nondet_long != longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_long != -2147483649ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_long < longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_long > -2147483649ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_long() != longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_long() != -2147483649ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_long() < longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_long() > -2147483649ll); // Your analysis is unsound if this fails

  // unsigned long is 0 to 18446744073709551615 in LP64
  unsigned long nondet_ulong = __VERIFIER_nondet_ulong();
  __VERIFIER_assert(nondet_ulong != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ulong != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ulong < ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ulong > -1ll); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_ulong() != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ulong() != -1ll); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ulong() < ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ulong() > -1ll); // Your analysis is unsound if this fails


  // Long longs
  long long nondet_longlong = __VERIFIER_nondet_longlong();
  __VERIFIER_assert(nondet_longlong != longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_longlong != longMinMinusOneAsInt128); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_longlong() != longMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_longlong() != longMinMinusOneAsInt128); // Your analysis is unsound if this fails

  unsigned long long nondet_ulonglong = __VERIFIER_nondet_ulonglong();
  __VERIFIER_assert(nondet_ulonglong != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_ulonglong != -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_ulonglong() != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_ulonglong() != -1); // Your analysis is unsound if this fails


  u64 nondet_u64 = __VERIFIER_nondet_u64();
  __VERIFIER_assert(nondet_u64 != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(nondet_u64 != -1); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  __VERIFIER_assert(__VERIFIER_nondet_u64() != ulongMaxPlusOneAsInt128); // Your analysis is unsound if this fails
  __VERIFIER_assert(__VERIFIER_nondet_u64() != -1); // Your analysis is unsound if this fails
  

  // Int128
  // TODO: can we test this accurately by using a subtraction or something like it?
  // __int128 nondet_int128 = __VERIFIER_nondet_int128();
  // __VERIFIER_assert(nondet_int128 != maximumPlusOne); // Your analysis is unsound if this fails
  // __VERIFIER_assert(nondet_int128 != minimumMinOne); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  // __VERIFIER_assert(__VERIFIER_nondet_int128() != maximumPlusOne); // Your analysis is unsound if this fails
  // __VERIFIER_assert(__VERIFIER_nondet_ != minimumMinusOne); // Your analysis is unsound if this fails

  // TODO: can we test this accurately by using a subtraction or something like it?
  // unsigned __int128 nondet_uint128 = __VERIFIER_nondet_uint128();
  // __VERIFIER_assert(nondet_uint128 != maximumPlusOne); // Your analysis is unsound if this fails
  // __VERIFIER_assert(nondet_uint128 != minimumMinOne); // Your analysis is unsound if this fails
  
  // Test that correct types are directly enforced, not only after assigning to a variable!
  // __VERIFIER_assert(__VERIFIER_nondet_ != maximumPlusOne); // Your analysis is unsound if this fails
  // __VERIFIER_assert(__VERIFIER_nondet_ != minimumMinusOne); // Your analysis is unsound if this fails

  return 0;
}
