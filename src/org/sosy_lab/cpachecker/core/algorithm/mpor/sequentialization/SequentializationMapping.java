// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.Optional;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializer;
import org.sosy_lab.cpachecker.cfa.ast.c.CSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.types.c.CType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.MPORUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.CFAEdgeForThread;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;

/**
 * Information that relates elements of a sequentialized program to the concurrent input program it
 * was created from.
 *
 * <p>The sequentialization is created as C code and parsed again, so only names survive that
 * transformation unchanged. Everything here is therefore keyed by a name of the output program and
 * holds the elements of the input program themselves, which is what keeps their source locations.
 */
public final class SequentializationMapping {

  /**
   * Maps declarations of substituted variables in the sequentialization to the declaration of the
   * input program variable.
   *
   * <p>This is intentionally private because callers should not depend on the exact representation
   * of the mapping. Variables of the sequentialization that have no counterpart in the input
   * program, e.g. program counters, are absent.
   */
  private final ImmutableMap<CSimpleDeclaration, CSimpleDeclaration>
      substituteToOriginalDeclarations;

  /**
   * Maps the name of the label that precedes a block of statements in the sequentialization to the
   * input program elements the block simulates.
   */
  private final ImmutableMap<String, BlockOrigin> blockOriginsByLabel;

  /**
   * Maps the {@link CFAEdgeForThread} of the input program that creates a thread, e.g. a {@code
   * pthread_create} call, to the ID of the created thread.
   *
   * <p>The main thread is created by no edge and hence absent, and so is an edge that creates
   * several threads, because which of them an execution of the edge creates cannot be told apart.
   */
  private final ImmutableMap<CFAEdgeForThread, Integer> threadIdByCreationEdge;

  /**
   * The instrumentation of the partial order reduction of the sequentialization, or empty if it
   * does not use one that can be exported.
   */
  private final Optional<SequentializedPartialOrderReductionInstrumentation>
      partialOrderReductionInstrumentation;

  public SequentializationMapping(
      ImmutableMap<CSimpleDeclaration, CSimpleDeclaration> pSubstituteToOriginalDeclarations,
      ImmutableMap<String, BlockOrigin> pBlockOriginsByLabel,
      ImmutableMap<CFAEdgeForThread, Integer> pThreadIdByCreationEdge,
      Optional<SequentializedPartialOrderReductionInstrumentation>
          pPartialOrderReductionInstrumentation) {

    substituteToOriginalDeclarations = pSubstituteToOriginalDeclarations;
    blockOriginsByLabel = pBlockOriginsByLabel;
    threadIdByCreationEdge = pThreadIdByCreationEdge;
    partialOrderReductionInstrumentation = pPartialOrderReductionInstrumentation;
  }

  public ImmutableMap<String, BlockOrigin> blockOriginsByLabel() {
    return blockOriginsByLabel;
  }

  public ImmutableMap<CFAEdgeForThread, Integer> threadIdByCreationEdge() {
    return threadIdByCreationEdge;
  }

  public Optional<SequentializedPartialOrderReductionInstrumentation>
      partialOrderReductionInstrumentation() {
    return partialOrderReductionInstrumentation;
  }

  /**
   * Returns the value in the internal substitute-to-original mapping for the fuzzy key {@code
   * pSubstitute}, but without checking whether the variable is global, {@link CInitializer} and
   * {@link CType}, because of all of these an be changed by the sequentialization.
   */
  public Optional<CSimpleDeclaration> getOriginalDeclarationBySubstitute(
      CSimpleDeclaration pSubstitute) {

    CVariableDeclaration substitute = MPORUtil.convertToVariableDeclaration(pSubstitute);
    for (var entry : substituteToOriginalDeclarations.entrySet()) {
      CVariableDeclaration key = MPORUtil.convertToVariableDeclaration(entry.getKey());
      if (key.getName().equals(substitute.getName())
          && key.getOrigName().equals(substitute.getOrigName())
          && key.getQualifiedName().equals(substitute.getQualifiedName())
          && key.hasThreadLocalStorage() == substitute.hasThreadLocalStorage()
          && key.getCStorageClass().equals(substitute.getCStorageClass())) {
        return Optional.of(entry.getValue());
      }
    }
    return Optional.empty();
  }

  public boolean isSubstituteToOriginalDeclarationsMapEmpty() {
    return substituteToOriginalDeclarations.isEmpty();
  }

  public ImmutableSet<String> getOriginalNames() {
    return substituteToOriginalDeclarations.values().stream()
        .map(CSimpleDeclaration::getName)
        .collect(ImmutableSet.toImmutableSet());
  }

  /**
   * The input program elements that one block of statements of the sequentialization simulates.
   *
   * @param threadId The ID of the thread that executes the block.
   * @param originalEdgeByStatement For each statement of the block, the {@link CFAEdgeForThread} of
   *     the input program it simulates. A block with two statements simulates the two assume edges
   *     of a branching.
   */
  public record BlockOrigin(
      int threadId, ImmutableList<CFAEdgeForThread> originalEdgeByStatement) {}

  /**
   * The instrumentation of the partial order reduction in the sequentialization. Currently, this is
   * the reduction {@code executeThreadsUntilConflict} (EUC).
   *
   * <p>A thread executes a <i>clause</i>, i.e. a sequence of statements, without a context switch.
   * For each thread and memory location, ghost variables tell whether a statement that accesses (or
   * writes) it is reachable from the current location of the thread. They are updated whenever the
   * thread finishes a clause, and only by the thread itself. Then EUC forces the thread to execute
   * its next clause as well, unless the next clause accesses a memory location that is accessed by
   * a reachable statement of another thread, i.e. unless it conflicts with another thread.
   *
   * <p>The reachable accesses of a thread can only shrink while it executes, so outdated values of
   * these ghost variables overapproximate the reachable accesses, i.e. they only prevent
   * reductions.
   *
   * @param ghostVariables the declarations of the ghost variables that track the reachable accesses
   *     of all threads. Their names do not occur in the input program, their types are primitive,
   *     and each has an initializer expression.
   * @param clausesByLabel maps the label of the first block of each clause, cf. {@link
   *     #blockOriginsByLabel()}, to the clause
   */
  public record SequentializedPartialOrderReductionInstrumentation(
      ImmutableList<CVariableDeclaration> ghostVariables,
      ImmutableMap<String, ThreadClause> clausesByLabel) {}

  /**
   * The statements that a thread executes without a context switch, starting at the first block of
   * the clause and following all {@code goto} statements.
   *
   * @param threadId the ID of the thread that executes the clause
   * @param contextSwitches the statements of the clause after which the thread may be switched,
   *     i.e. after which the clause ends
   */
  public record ThreadClause(int threadId, ImmutableList<ContextSwitch> contextSwitches) {}

  /**
   * A statement of the sequentialization that ends a clause, after which the thread may be
   * switched.
   *
   * @param originalEdge the edge of the input program that the statement simulates, empty if there
   *     is no single edge
   * @param targetLabel the label of the first block of the clause that the thread executes next,
   *     cf. {@link SequentializedPartialOrderReductionInstrumentation#clausesByLabel()}, empty if
   *     the thread terminates
   * @param continuationCondition an expression over the ghost variables, under which EUC forces the
   *     thread to execute the clause at {@code targetLabel} next, e.g. {@code 1} if it always does,
   *     or empty if EUC never forces it
   * @param ghostUpdates the updates of the ghost variables of the thread, in execution order. They
   *     only use constants.
   */
  public record ContextSwitch(
      Optional<CFAEdgeForThread> originalEdge,
      Optional<String> targetLabel,
      Optional<CExportExpression> continuationCondition,
      ImmutableList<GhostUpdate> ghostUpdates) {}

  /**
   * An update that assigns {@code value} to the ghost {@code variable}, cf. {@link
   * SequentializedPartialOrderReductionInstrumentation#ghostVariables()}.
   */
  public record GhostUpdate(CIdExpression variable, CExpression value) {}
}
