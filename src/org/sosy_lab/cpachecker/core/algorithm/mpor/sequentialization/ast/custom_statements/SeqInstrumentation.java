// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements;

import static com.google.common.base.Preconditions.checkArgument;

import java.util.Optional;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportStatement;

/**
 * An instrumentation that is added to a {@link SeqThreadStatement}.
 *
 * @param type the type of the instrumentation
 * @param exportStatement the statement that is exported in the sequentialization
 * @param conflictCondition only for {@link
 *     SeqInstrumentationType#EXECUTE_UNTIL_CONFLICT_REDUCTION}: the condition under which the
 *     thread may stop executing, i.e. that its next statement conflicts with another thread. It is
 *     empty if the next statement accesses no memory location, in which case the thread always
 *     continues. It is kept so that the reduction can be exported together with the
 *     sequentialization, without parsing {@code exportStatement}.
 */
public record SeqInstrumentation(
    SeqInstrumentationType type,
    CExportStatement exportStatement,
    Optional<CExportExpression> conflictCondition) {

  public SeqInstrumentation {
    checkArgument(
        conflictCondition.isEmpty()
            || type.equals(SeqInstrumentationType.EXECUTE_UNTIL_CONFLICT_REDUCTION),
        "only %s can have a conflict condition",
        SeqInstrumentationType.EXECUTE_UNTIL_CONFLICT_REDUCTION);
  }

  public SeqInstrumentation(SeqInstrumentationType pType, CExportStatement pExportStatement) {
    this(pType, pExportStatement, Optional.empty());
  }
}
