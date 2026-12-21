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
import com.google.common.collect.Table.Cell;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpressionAssignmentStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CParameterDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.core.algorithm.mpor.MPOROptions;
import org.sosy_lab.cpachecker.core.algorithm.mpor.pointer_aliasing.SeqMemoryReachType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.BlockOrigin;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ContextSwitch;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.GhostUpdate;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.SequentializedPartialOrderReductionInstrumentation;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ThreadClause;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqInstrumentation;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqInstrumentationWithConflictCondition;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqThreadStatement;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqThreadStatementBlock;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqThreadStatementClause;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqThreadStatementClauseUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.SeqThreadStatementUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorDeclarationBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorUtil.SeqMemoryAccessReachTypePair;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorVariables;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorVariables.SeqDenseBitVector;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorVariables.SeqSparseBitVector;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.strings.SeqNameUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.substitution.LocalVariableDeclarationSubstitute;
import org.sosy_lab.cpachecker.core.algorithm.mpor.substitution.MPORSubstitution;
import org.sosy_lab.cpachecker.core.algorithm.mpor.substitution.SubstituteEdge;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.CFAEdgeForThread;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.MPORThread;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.SeqCallContext;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExpressionWrapper;
import org.sosy_lab.cpachecker.util.cwriter.export.CStatementWrapper;

/** Builds the {@link SequentializationMapping} back to the input program of a sequentialization. */
public class SequentializationMappingBuilder {

  public static SequentializationMapping buildMapping(
      MPOROptions pOptions, SequentializationFields pFields) throws UnrecognizedCodeException {

    return new SequentializationMapping(
        buildOriginalDeclarations(pFields),
        buildBlockOrigins(pFields),
        buildThreadIdByCreationEdge(pFields),
        buildExecuteUntilConflictInstrumentation(pOptions, pFields));
  }

  /** Substitutes that stand for input program variables with different names are left out. */
  private static ImmutableMap<CSimpleDeclaration, CSimpleDeclaration> buildOriginalDeclarations(
      SequentializationFields pFields) {

    Map<CSimpleDeclaration, CSimpleDeclaration> rDeclarations = new LinkedHashMap<>();
    Set<CSimpleDeclaration> ambiguous = new LinkedHashSet<>();
    for (MPORSubstitution substitution : pFields.substitutions) {
      for (Entry<CVariableDeclaration, CIdExpression> entry :
          substitution.getGlobalVariableSubstitutes()) {
        put(rDeclarations, ambiguous, entry.getValue(), entry.getKey());
      }
      for (Cell<SeqCallContext, CVariableDeclaration, LocalVariableDeclarationSubstitute> cell :
          substitution.getLocalVariableSubstituteTable().cellSet()) {
        put(rDeclarations, ambiguous, cell.getValue().idExpression(), cell.getColumnKey());
      }
      for (Cell<SeqCallContext, CParameterDeclaration, ImmutableList<CIdExpression>> cell :
          substitution.getParameterSubstitutes().cellSet()) {
        for (CIdExpression idExpression : cell.getValue()) {
          put(rDeclarations, ambiguous, idExpression, cell.getColumnKey());
        }
      }
      for (Entry<CParameterDeclaration, CIdExpression> entry :
          substitution.getMainFunctionArgSubstitutes().entrySet()) {
        put(rDeclarations, ambiguous, entry.getValue(), entry.getKey());
      }
      for (Cell<SeqCallContext, CParameterDeclaration, CIdExpression> cell :
          substitution.getStartRoutineArgSubstitutes().cellSet()) {
        put(rDeclarations, ambiguous, cell.getValue(), cell.getColumnKey());
      }
    }
    rDeclarations.keySet().removeAll(ambiguous);
    return ImmutableMap.copyOf(rDeclarations);
  }

  /**
   * Records that {@code pSubstitute} stands for {@code pOriginal}. A variable of the input program
   * can have several substitutes, e.g. one per call context, and several declarations, e.g. {@code
   * int x; int x = 1;}, which all agree on its name. Substitutes that would disagree are collected
   * in {@code pAmbiguous} instead.
   */
  private static void put(
      Map<CSimpleDeclaration, CSimpleDeclaration> pDeclarations,
      Set<CSimpleDeclaration> pAmbiguous,
      CIdExpression pSubstitute,
      CSimpleDeclaration pOriginal) {

    CSimpleDeclaration substituteDeclaration = Objects.requireNonNull(pSubstitute.getDeclaration());
    CSimpleDeclaration existing = pDeclarations.get(substituteDeclaration);
    if (existing != null && !existing.getName().equals(pOriginal.getName())) {
      pAmbiguous.add(substituteDeclaration);
    }
    pDeclarations.put(substituteDeclaration, pOriginal);
  }

  /**
   * Maps the label of every block of statements in the output program to the input program elements
   * that the block simulates. Blocks that simulate no input program edge are absent.
   */
  private static ImmutableMap<String, BlockOrigin> buildBlockOrigins(
      SequentializationFields pFields) {

    ImmutableMap.Builder<String, BlockOrigin> rBlockOrigins = ImmutableMap.builder();
    for (Entry<MPORThread, SeqThreadStatementClause> entry : pFields.clauses.entries()) {
      int threadId = entry.getKey().id();
      for (SeqThreadStatementBlock block : entry.getValue().getBlocks()) {
        ImmutableList.Builder<CFAEdgeForThread> originalEdges = ImmutableList.builder();
        for (SeqThreadStatement statement : block.getStatements()) {
          // Use the first CFAEdgeForThread of the input program that this statement simulates.
          // A statement that merges several edges is represented by the first one. It is possible
          // that there is no edge at all (declarations of ghost variables), hence optional.
          Optional<CFAEdgeForThread> firstEdge =
              statement.data().getSubstituteEdges().stream()
                  .map(SubstituteEdge::getThreadEdge)
                  .filter(edge -> edge.cfaEdge.getFileLocation().isRealLocation())
                  .findFirst();
          if (firstEdge.isPresent()) {
            originalEdges.add(firstEdge.orElseThrow());
          }
        }
        rBlockOrigins.put(
            SeqNameUtil.buildThreadStatementBlockLabelName(threadId, block.getLabelNumber()),
            new BlockOrigin(threadId, originalEdges.build()));
      }
    }
    return rBlockOrigins.buildOrThrow();
  }

  /**
   * Maps {@link CFAEdgeForThread} to the unique thread id they create. Note that {@link
   * CFAEdgeForThread} considers the call context in which the thread is created.
   */
  private static ImmutableMap<CFAEdgeForThread, Integer> buildThreadIdByCreationEdge(
      SequentializationFields pFields) {

    ImmutableMap.Builder<CFAEdgeForThread, Integer> rCreationEdges = ImmutableMap.builder();
    for (MPORThread thread : pFields.threads) {
      thread
          .startRoutineCall()
          .ifPresent(threadEdge -> {
            rCreationEdges.put(threadEdge, thread.id());
          });
    }
    return rCreationEdges.buildOrThrow();
  }

  // executeThreadsUntilConflict ==================================================================

  /**
   * Returns the instrumentation of the partial order reduction {@code executeThreadsUntilConflict}
   * (EUC), or an empty {@link Optional} if the sequentialization does not use it.
   *
   * <p>For each thread and memory location, the ghost variables of EUC tell whether a statement
   * that accesses (or writes) it is reachable from the current location of the thread. They are
   * updated whenever the thread finishes a clause, and only by the thread itself. Then EUC forces
   * the thread to execute its next clause as well, unless the next clause accesses a memory
   * location that is accessed by a reachable statement of another thread, i.e. unless it conflicts
   * with another thread.
   *
   * <p>The reachable accesses of a thread can only shrink while it executes, so outdated values of
   * these ghost variables overapproximate the reachable accesses, i.e. they only prevent
   * reductions.
   */
  private static Optional<SequentializedPartialOrderReductionInstrumentation>
      buildExecuteUntilConflictInstrumentation(
          MPOROptions pOptions, SequentializationFields pFields) throws UnrecognizedCodeException {

    // the reduction is only injected if there are other threads, see StatementInjector
    if (!pOptions.executeThreadsUntilConflict()
        || !pFields.isInputProgramConcurrent()
        || pFields.ghostElements.bitVectorVariables().isEmpty()) {
      return Optional.empty();
    }
    SeqBitVectorVariables bitVectorVariables =
        pFields.ghostElements.bitVectorVariables().orElseThrow();
    // the reduction only uses the bit vectors of reachable accesses, the others belong to other
    // partial order reductions
    ImmutableSet<String> reachableBitVectorNames =
        getReachableBitVectorNames(pOptions, pFields.threads, bitVectorVariables);

    ImmutableList.Builder<CVariableDeclaration> rGhostVariables = ImmutableList.builder();
    SeqBitVectorDeclarationBuilder declarationBuilder =
        new SeqBitVectorDeclarationBuilder(
            pOptions,
            bitVectorVariables,
            pFields.clauses,
            pFields.machineModel,
            pFields.pointerAliasingMap);
    for (CVariableDeclaration declaration :
        declarationBuilder.buildBitVectorDeclarationsByEncoding()) {
      if (reachableBitVectorNames.contains(declaration.getName())
          && declaration.getInitializer() instanceof CInitializerExpression) {
        rGhostVariables.add(declaration);
      }
    }

    ImmutableMap.Builder<String, ThreadClause> rClauses = ImmutableMap.builder();
    for (MPORThread thread : pFields.clauses.keySet()) {
      ImmutableList<SeqThreadStatementClause> clauses = pFields.clauses.get(thread);
      ImmutableMap<Integer, SeqThreadStatementClause> labelClauseMap =
          SeqThreadStatementClauseUtil.mapLabelNumberToClause(clauses);
      ImmutableMap<Integer, SeqThreadStatementBlock> labelBlockMap =
          SeqThreadStatementClauseUtil.mapLabelNumberToBlock(clauses);
      for (SeqThreadStatementClause clause : clauses) {
        ImmutableList.Builder<ContextSwitch> contextSwitches = ImmutableList.builder();
        for (SeqThreadStatement statement : getClauseStatements(clause, labelBlockMap)) {
          if (statement.targetPc().isPresent()) {
            contextSwitches.add(
                buildContextSwitch(thread, statement, labelClauseMap, reachableBitVectorNames));
          }
        }
        rClauses.put(
            buildFirstBlockLabel(thread, clause),
            new ThreadClause(thread.id(), contextSwitches.build()));
      }
    }
    return Optional.of(
        new SequentializedPartialOrderReductionInstrumentation(
            rGhostVariables.build(), rClauses.buildOrThrow()));
  }

  /**
   * Returns the statements of {@code pClause} that are executed without a context switch, i.e.
   * those of its first block and all that are reachable from them via {@code goto}, in the order in
   * which they are found.
   */
  private static ImmutableSet<SeqThreadStatement> getClauseStatements(
      SeqThreadStatementClause pClause,
      ImmutableMap<Integer, SeqThreadStatementBlock> pLabelBlockMap) {

    Set<SeqThreadStatement> rStatements = new LinkedHashSet<>();
    for (SeqThreadStatement statement : pClause.getFirstBlock().getStatements()) {
      if (rStatements.add(statement)) {
        SeqThreadStatementUtil.recursivelyFindTargetGotoStatements(
            rStatements, statement, pLabelBlockMap);
      }
    }
    return ImmutableSet.copyOf(rStatements);
  }

  private static ContextSwitch buildContextSwitch(
      MPORThread pThread,
      SeqThreadStatement pStatement,
      ImmutableMap<Integer, SeqThreadStatementClause> pLabelClauseMap,
      ImmutableSet<String> pReachableBitVectorNames) {

    // a statement simulates several edges only when returning from a function
    ImmutableSet<SubstituteEdge> substituteEdges = pStatement.data().getSubstituteEdges();
    Optional<CFAEdgeForThread> originalEdge =
        substituteEdges.size() == 1
            ? Optional.of(substituteEdges.iterator().next().getThreadEdge())
            : Optional.empty();

    Optional<String> targetLabel =
        pStatement.isTargetPcValid()
            ? Optional.of(
                buildFirstBlockLabel(
                    pThread,
                    Objects.requireNonNull(
                        pLabelClauseMap.get(pStatement.targetPc().orElseThrow()))))
            : Optional.empty();

    Optional<CExportExpression> continuationCondition = Optional.empty();
    ImmutableList.Builder<GhostUpdate> ghostUpdates = ImmutableList.builder();
    for (SeqInstrumentation instrumentation : pStatement.instrumentation()) {
      switch (instrumentation.type()) {
        case EXECUTE_UNTIL_CONFLICT_REDUCTION ->
            // without a conflict condition, the next statement accesses no memory location, so the
            // thread always continues
            continuationCondition =
                Optional.of(
                    instrumentation instanceof SeqInstrumentationWithConflictCondition withCondition
                        ? withCondition.conflictCondition().negate()
                        : new CExpressionWrapper(CIntegerLiteralExpression.ONE));
        case BIT_VECTOR_UPDATE -> {
          if (instrumentation.exportStatement() instanceof CStatementWrapper wrapper
              && wrapper.statement() instanceof CExpressionAssignmentStatement assignment
              && assignment.getLeftHandSide() instanceof CIdExpression variable
              && pReachableBitVectorNames.contains(variable.getName())) {
            ghostUpdates.add(new GhostUpdate(variable, assignment.getRightHandSide()));
          }
        }
        default -> {}
      }
    }
    return new ContextSwitch(
        originalEdge, targetLabel, continuationCondition, ghostUpdates.build());
  }

  private static String buildFirstBlockLabel(MPORThread pThread, SeqThreadStatementClause pClause) {
    return SeqNameUtil.buildThreadStatementBlockLabelName(
        pThread.id(), pClause.getFirstBlock().getLabelNumber());
  }

  /** Returns the names of the bit vectors that track the reachable accesses of each thread. */
  private static ImmutableSet<String> getReachableBitVectorNames(
      MPOROptions pOptions,
      ImmutableList<MPORThread> pThreads,
      SeqBitVectorVariables pBitVectorVariables) {

    ImmutableSet.Builder<String> rNames = ImmutableSet.builder();
    for (SeqMemoryAccessReachTypePair pair : SeqBitVectorUtil.getAccessReachTypePairs(pOptions)) {
      if (!pair.reachType().equals(SeqMemoryReachType.REACHABLE)) {
        continue;
      }
      if (pOptions.bitVectorEncoding().isSparse) {
        for (SeqSparseBitVector sparseBitVector :
            pBitVectorVariables.getSparseBitVectorByAccessType(pair.accessType()).values()) {
          for (MPORThread thread : pThreads) {
            sparseBitVector
                .tryGetVariableByReachTypeAndThread(SeqMemoryReachType.REACHABLE, thread)
                .ifPresent(variable -> rNames.add(variable.getName()));
          }
        }
      } else {
        for (SeqDenseBitVector denseBitVector :
            pBitVectorVariables.getDenseBitVectorsByAccessType(pair.accessType())) {
          denseBitVector.reachableVariable().ifPresent(variable -> rNames.add(variable.getName()));
        }
      }
    }
    return rNames.build();
  }
}
