// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import java.util.Optional;
import org.sosy_lab.cpachecker.cfa.ast.c.CAssignment;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCall;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCallAssignmentStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.model.AssumeEdge;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CDeclarationEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CReturnStatementEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CStatementEdge;
import org.sosy_lab.cpachecker.cfa.types.c.CType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.pthreads.PthreadFunctionType;

/**
 * The types of statements of the input program at which {@link
 * SequentializedPartialOrderReductionToWitness} can place ghost updates. This is only used to
 * configure the export of the partial order reduction of a sequentialization, see {@link
 * SequentializedARGToWitness}. It is no restriction of the witness format, which allows ghost
 * updates at any statement.
 */
enum SequentializedGhostUpdateStatementType {
  /**
   * An assignment to a non-atomic variable, including declarations with an initializer and
   * assignments of the result of a function call that is not one of the calls below.
   */
  ASSIGNMENT,
  /** Like {@link #ASSIGNMENT}, but for a variable with an {@code _Atomic} type. */
  ATOMIC_ASSIGNMENT,
  /** An increment or decrement, e.g. {@code x++;}. */
  INCREMENT_OR_DECREMENT,
  /** A declaration without an initializer. */
  DECLARATION,
  IF,
  RETURN,
  PTHREAD_COND_WAIT(PthreadFunctionType.PTHREAD_COND_WAIT),
  PTHREAD_CREATE(PthreadFunctionType.PTHREAD_CREATE),
  PTHREAD_JOIN(PthreadFunctionType.PTHREAD_JOIN),
  PTHREAD_MUTEX_LOCK(PthreadFunctionType.PTHREAD_MUTEX_LOCK),
  PTHREAD_MUTEX_UNLOCK(PthreadFunctionType.PTHREAD_MUTEX_UNLOCK),
  PTHREAD_RWLOCK_RDLOCK(PthreadFunctionType.PTHREAD_RWLOCK_RDLOCK),
  PTHREAD_RWLOCK_UNLOCK(PthreadFunctionType.PTHREAD_RWLOCK_UNLOCK),
  PTHREAD_RWLOCK_WRLOCK(PthreadFunctionType.PTHREAD_RWLOCK_WRLOCK),
  VERIFIER_ATOMIC_BEGIN(PthreadFunctionType.VERIFIER_ATOMIC_BEGIN),
  VERIFIER_ATOMIC_END(PthreadFunctionType.VERIFIER_ATOMIC_END),
  /**
   * Any other function call, e.g. {@code abort();}, or a call of one of the functions above whose
   * result is assigned, e.g. {@code r = pthread_create(...);}.
   */
  OTHER_FUNCTION_CALL,
  /** Any statement that has none of the other types. */
  OTHER;

  /** The function that statements of this type call, if this type is for a specific function. */
  private final Optional<PthreadFunctionType> calledFunction;

  SequentializedGhostUpdateStatementType() {
    calledFunction = Optional.empty();
  }

  SequentializedGhostUpdateStatementType(PthreadFunctionType pCalledFunction) {
    calledFunction = Optional.of(pCalledFunction);
  }

  /** Returns the type of the statement that {@code pEdge} belongs to. */
  static SequentializedGhostUpdateStatementType of(CFAEdge pEdge) {
    return switch (pEdge) {
      case AssumeEdge ignored -> IF;
      case CReturnStatementEdge ignored -> RETURN;
      case CDeclarationEdge declarationEdge -> ofDeclaration(declarationEdge);
      case CStatementEdge statementEdge -> ofStatement(statementEdge);
      default -> OTHER;
    };
  }

  private static SequentializedGhostUpdateStatementType ofDeclaration(CDeclarationEdge pEdge) {
    // global variables may have an initializer that the input program does not contain
    if (pEdge.getDeclaration() instanceof CVariableDeclaration variable
        && !variable.isGlobal()
        && variable.getInitializer() != null) {
      return ofAssignment(pEdge, variable.getType());
    }
    return DECLARATION;
  }

  private static SequentializedGhostUpdateStatementType ofStatement(CStatementEdge pEdge) {
    CStatement statement = pEdge.getStatement();
    if (statement instanceof CFunctionCall call) {
      Optional<SequentializedGhostUpdateStatementType> function = ofCalledFunction(call);
      if (!(call instanceof CFunctionCallAssignmentStatement)) {
        return function.orElse(OTHER_FUNCTION_CALL);
      }
      if (function.isPresent()) {
        return OTHER_FUNCTION_CALL;
      }
    }
    if (statement instanceof CAssignment assignment) {
      return ofAssignment(pEdge, assignment.getLeftHandSide().getExpressionType());
    }
    return isIncrementOrDecrement(pEdge) ? INCREMENT_OR_DECREMENT : OTHER;
  }

  private static SequentializedGhostUpdateStatementType ofAssignment(
      CFAEdge pEdge, CType pAssignedType) {
    if (isIncrementOrDecrement(pEdge)) {
      return INCREMENT_OR_DECREMENT;
    }
    return pAssignedType.getCanonicalType().isAtomic() ? ATOMIC_ASSIGNMENT : ASSIGNMENT;
  }

  /** The CFA represents {@code x++;} by assignments, so only the source code tells them apart. */
  private static boolean isIncrementOrDecrement(CFAEdge pEdge) {
    return pEdge.getRawStatement().contains("++") || pEdge.getRawStatement().contains("--");
  }

  private static Optional<SequentializedGhostUpdateStatementType> ofCalledFunction(
      CFunctionCall pCall) {
    if (pCall.getFunctionCallExpression().getFunctionNameExpression() instanceof CIdExpression id) {
      for (SequentializedGhostUpdateStatementType type : values()) {
        if (type.calledFunction.isPresent()
            && type.calledFunction.orElseThrow().name.equals(id.getName())) {
          return Optional.of(type);
        }
      }
    }
    return Optional.empty();
  }
}
