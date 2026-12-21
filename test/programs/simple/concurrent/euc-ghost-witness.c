// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// The writer writes x before y, so the main thread reads x == 1 once it read y == 1.
// The partial order reduction executeThreadsUntilConflict lets the writer continue after
// x = 1 when the main thread can no longer read y, and two threads execute the same function,
// which a correctness witness for this program has to express without knowing the thread.

typedef unsigned long int pthread_t;
union pthread_attr_t { char __size[36]; long int __align; };
typedef union pthread_attr_t pthread_attr_t;
extern int pthread_create(pthread_t *__restrict __newthread,
    const pthread_attr_t *__restrict __attr,
    void *(*__start_routine)(void *), void *__restrict __arg);
extern void reach_error(void);

int x = 0;
int y = 0;
int z = 0;

void *writer(void *arg) {
  x = 1;
  y = 1;
  return 0;
}

void *shared(void *arg) {
  z = 1;
  return 0;
}

int main() {
  pthread_t t1;
  pthread_t t2;
  pthread_t t3;
  pthread_create(&t1, 0, writer, 0);
  pthread_create(&t2, 0, shared, 0);
  pthread_create(&t3, 0, shared, 0);
  int a = y;
  int b = x;
  if (a == 1) {
    if (b != 1) {
      reach_error();
    }
  }
  return 0;
}
