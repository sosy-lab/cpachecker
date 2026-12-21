// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements;

import java.util.Objects;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportStatement;

/**
 * An instrumentation that is added to a {@link SeqThreadStatement}. Instrumentations that need
 * additional data extend this class, e.g. {@link SeqInstrumentationWithConflictCondition}.
 */
public class SeqInstrumentation {

  private final SeqInstrumentationType type;

  private final CExportStatement exportStatement;

  /**
   * Returns a new {@link SeqInstrumentation} instance.
   *
   * @param pType The {@link SeqInstrumentationType} of this instrumentation.
   * @param pExportStatement The {@link CExportStatement} that is exported in the sequentialization.
   */
  public SeqInstrumentation(SeqInstrumentationType pType, CExportStatement pExportStatement) {
    type = pType;
    exportStatement = pExportStatement;
  }

  public SeqInstrumentationType type() {
    return type;
  }

  public CExportStatement exportStatement() {
    return exportStatement;
  }

  @Override
  public int hashCode() {
    return Objects.hash(type, exportStatement);
  }

  @Override
  public boolean equals(@Nullable Object pOther) {
    return pOther instanceof SeqInstrumentation other
        && type.equals(other.type)
        && exportStatement.equals(other.exportStatement);
  }
}
