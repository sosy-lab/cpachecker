// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.predicate;

import com.google.common.collect.ImmutableList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView;
import org.sosy_lab.java_smt.api.BooleanFormula;

/**
 * Sorts formulas by a key that depends only on the formula, so that the order is the same in every
 * run. Keys are cached until {@link #clear()}.
 */
final class FormulaOrder {

  private final FormulaManagerView fmgr;
  private final Map<BooleanFormula, Integer> keys = new HashMap<>();

  FormulaOrder(FormulaManagerView pFmgr) {
    fmgr = pFmgr;
  }

  ImmutableList<BooleanFormula> sorted(Collection<BooleanFormula> pFormulas) {
    if (pFormulas.size() < 2) {
      return ImmutableList.copyOf(pFormulas);
    }
    return ImmutableList.sortedCopyOf(Comparator.comparingInt(this::keyOf), pFormulas);
  }

  private int keyOf(BooleanFormula pFormula) {
    return keys.computeIfAbsent(pFormula, f -> fmgr.dumpFormula(f).toString().hashCode());
  }

  /** Forgets the keys computed so far. */
  void clear() {
    keys.clear();
  }
}
