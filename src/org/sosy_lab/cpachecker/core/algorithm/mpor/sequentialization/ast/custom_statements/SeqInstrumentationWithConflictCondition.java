// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements;

import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportStatement;

/**
 * A special case for a {@link SeqInstrumentation} whose {@link CExportStatement} evaluates a
 * conflict condition. The condition is kept so that the reduction can be exported. Since the
 * condition is part of the {@link CExportStatement} already, it does not need to be considered in
 * {@link #equals(Object)}.
 */
public final class SeqInstrumentationWithConflictCondition extends SeqInstrumentation {

  private final CExportExpression conflictCondition;

  /**
   * Returns a new {@link SeqInstrumentationWithConflictCondition} instance.
   *
   * @param pExportStatement The {@link CExportStatement} that is exported in the sequentialization.
   * @param pConflictCondition The condition under which the thread may stop executing, i.e. that
   *     its next statement conflicts with another thread.
   */
  public SeqInstrumentationWithConflictCondition(
      CExportStatement pExportStatement, CExportExpression pConflictCondition) {

    // hard-coded, because EUC is the only MPOR that has a condition inside the instrumentation
    super(SeqInstrumentationType.EXECUTE_UNTIL_CONFLICT_REDUCTION, pExportStatement);
    conflictCondition = pConflictCondition;
  }

  public CExportExpression conflictCondition() {
    return conflictCondition;
  }
}
