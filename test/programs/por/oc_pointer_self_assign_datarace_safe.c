// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

// p = p->next reads the field through the value of p before the assignment, so main never reaches
// the node of the worker.

#include <pthread.h>
#include <stdlib.h>

struct node {
  int data;
  struct node *next;
};

void *worker(void *arg) {
  struct node *own = malloc(sizeof(struct node));
  if (own == 0) {
    return 0;
  }
  own->data = 1;
  own->next = 0;
  return 0;
}

int main() {
  pthread_t t;
  pthread_create(&t, 0, worker, 0);
  struct node *p = malloc(sizeof(struct node));
  if (p == 0) {
    return 0;
  }
  p->data = 0;
  p->next = 0;
  p = p->next;
  if (p != 0) {
    p->data = 2;
  }
  pthread_join(t, 0);
  return 0;
}
