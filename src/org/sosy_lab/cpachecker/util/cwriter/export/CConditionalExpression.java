// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.cwriter.export;

import org.sosy_lab.cpachecker.cfa.ast.AAstNode.AAstNodeRepresentation;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;

/**
 * A conditional expression in C, i.e. the ternary operator. Example: {@code (condition ?
 * expression1 : expression2)}
 *
 * <p>The expression is enclosed in parentheses, so that it can be an operand of any other
 * expression. Its operands are not, because every other expression binds more tightly than the
 * conditional operator.
 *
 * @param condition the expression that is evaluated first
 * @param thenExpression the value of the expression if {@code condition} is not {@code 0}
 * @param elseExpression the value of the expression if {@code condition} is {@code 0}
 */
public record CConditionalExpression(
    CExportExpression condition, CExportExpression thenExpression, CExportExpression elseExpression)
    implements CExportExpression {

  @Override
  public String toASTString(AAstNodeRepresentation pAAstNodeRepresentation)
      throws UnrecognizedCodeException {

    return "("
        + condition.toASTString(pAAstNodeRepresentation)
        + " ? "
        + thenExpression.toASTString(pAAstNodeRepresentation)
        + " : "
        + elseExpression.toASTString(pAAstNodeRepresentation)
        + ")";
  }
}
