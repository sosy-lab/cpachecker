// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// p = p->next reads the field through the value of p before the assignment.

#include <pthread.h>
#include <stdlib.h>

extern void reach_error(void);
extern void abort(void);

struct node {
  int data;
  struct node *next;
};

void *worker(void *arg) {
  return 0;
}

int main() {
  pthread_t t;
  pthread_create(&t, 0, worker, 0);
  struct node *p = malloc(sizeof(struct node));
  if (p == 0) {
    return 0;
  }
  p->next = 0;
  p = p->next;
  if (p != 0) { ERROR: { reach_error(); abort(); } }
  return 0;
}
