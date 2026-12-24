// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.MultimapBuilder;
import com.google.common.collect.SetMultimap;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.ast.AAstNode.AAstNodeRepresentation;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpression.BinaryOperator;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpressionBuilder;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.model.AssumeEdge;
import org.sosy_lab.cpachecker.cfa.model.BlankEdge;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.model.FunctionCallEdge;
import org.sosy_lab.cpachecker.cfa.model.FunctionReturnEdge;
import org.sosy_lab.cpachecker.cfa.model.FunctionSummaryEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CAssumeEdge;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.BlockOrigin;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ContextSwitch;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.GhostUpdate;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.SequentializedPartialOrderReductionInstrumentation;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ThreadClause;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqDeclarationBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqExpressionBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.CFAEdgeForThread;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.ast.ASTElement;
import org.sosy_lab.cpachecker.util.ast.AstCfaRelation;
import org.sosy_lab.cpachecker.util.ast.IfElement;
import org.sosy_lab.cpachecker.util.cwriter.export.CConditionalExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExpressionWrapper;
import org.sosy_lab.cpachecker.util.cwriter.export.CLogicalOrExpression;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantEntry.InvariantRecordType;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.LocationRecord;

/**
 * Translates the partial order reduction of a sequentialization, see {@link
 * SequentializedPartialOrderReductionInstrumentation}, into ghost variables, ghost updates and
 * location invariants for the concurrent input program.
 *
 * <p>The sequentialization simulates the scheduler, but a validator explores the interleavings of
 * the input program itself. So the ghost variable {@link #NEXT_THREAD_NAME} names the thread that
 * the reduction forces to execute next, or is {@link #THREAD_WILDCARD_VALUE} if any thread may:
 *
 * <ul>
 *   <li>The statement that ends a clause of thread {@code i} atomically sets it to {@code i} if the
 *       reduction forces {@code i} to continue, and to {@link #THREAD_WILDCARD_VALUE} otherwise.
 *       The same ghost update also updates the ghost variables of the reduction.
 *   <li>A location invariant at the first statement of each clause of thread {@code j} asserts that
 *       {@link #NEXT_THREAD_NAME} is {@link #THREAD_WILDCARD_VALUE} or {@code j}.
 * </ul>
 *
 * <p>The invariants only hold in the executions that the reduction keeps, so they are meant to be
 * assumed as part of the step of the thread that executes the statement at their location, and not
 * in every state in which some thread is at their location, because other threads wait there while
 * the forced thread continues.
 *
 * <p>Whenever the witness cannot express the reduction exactly, e.g. at a location that several
 * threads execute or whose statement is not executed in one atomic step, it falls back to a weaker
 * reduction: {@link #NEXT_THREAD_NAME} is set to {@link #THREAD_WILDCARD_VALUE}, and the ghost
 * variables of the reduction keep their previous value. A thread is never forced to continue into a
 * clause that can end without a ghost update, because it would stay forced afterwards.
 */
final class SequentializedPartialOrderReductionToWitness {

  /**
   * The name of the ghost variable that names the thread that the partial order reduction forces to
   * execute next.
   */
  static final String NEXT_THREAD_NAME = "__MPOR__next_thread";

  /** The value of {@link #NEXT_THREAD_NAME} if the reduction allows any thread to execute next. */
  static final int THREAD_WILDCARD_VALUE = -1;

  private static final CIntegerLiteralExpression THREAD_WILDCARD_LITERAL =
      SeqExpressionBuilder.buildIntegerLiteralExpression(THREAD_WILDCARD_VALUE);

  private static final CVariableDeclaration NEXT_THREAD_DECLARATION =
      SeqDeclarationBuilder.buildVariableDeclaration(
          true,
          CNumericTypes.INT,
          NEXT_THREAD_NAME,
          new CInitializerExpression(FileLocation.DUMMY, THREAD_WILDCARD_LITERAL));

  private static final CIdExpression NEXT_THREAD_VARIABLE =
      SeqExpressionBuilder.buildIdExpression(NEXT_THREAD_DECLARATION);

  private static final CExportExpression THREAD_WILDCARD_EXPRESSION =
      new CExpressionWrapper(THREAD_WILDCARD_LITERAL);

  /** The prefix of the variables that the CFA introduces, which the input program does not have. */
  private static final String CPACHECKER_TMP_VARIABLE_PREFIX = "__CPAchecker_TMP";

  /** The ghost variables, ghost updates and location invariants that express the reduction. */
  record GhostWitness(
      ImmutableList<GhostVariableRecord> ghostVariables,
      ImmutableList<GhostUpdateRecord> ghostUpdates,
      ImmutableList<InvariantEntry> invariants) {}

  /** A statement that ends a clause, together with the thread executing it. */
  private record ThreadContextSwitch(int threadId, ContextSwitch contextSwitch) {}

  private static final Comparator<LocationRecord> LOCATION_ORDER =
      Comparator.comparing(LocationRecord::getFileName)
          .thenComparing(LocationRecord::getLine)
          .thenComparingInt(location -> location.getColumn().orElse(0))
          .thenComparing(LocationRecord::getFunction, Comparator.nullsFirst(String::compareTo));

  private final SequentializationMapping mapping;

  private final SequentializedPartialOrderReductionInstrumentation instrumentation;

  private final AstCfaRelation astCfaRelation;

  private final CBinaryExpressionBuilder binaryExpressionBuilder;

  /** The types of statements that ghost updates are placed at. */
  private final ImmutableSet<SequentializedGhostUpdateStatementType> updateStatements;

  /**
   * The types of statements at which all ghost variables are updated. At all others in {@link
   * #updateStatements}, only {@link #NEXT_THREAD_NAME} is updated.
   */
  private final ImmutableSet<SequentializedGhostUpdateStatementType> multipleUpdateStatements;

  /** The IDs of the threads that execute a statement of a function, by the name of the function. */
  private final ImmutableSetMultimap<String, Integer> threadIdsByFunction;

  SequentializedPartialOrderReductionToWitness(
      SequentializationMapping pMapping,
      SequentializedPartialOrderReductionInstrumentation pInstrumentation,
      AstCfaRelation pAstCfaRelation,
      CBinaryExpressionBuilder pBinaryExpressionBuilder,
      ImmutableSet<SequentializedGhostUpdateStatementType> pUpdateStatements,
      ImmutableSet<SequentializedGhostUpdateStatementType> pMultipleUpdateStatements) {

    mapping = pMapping;
    instrumentation = pInstrumentation;
    astCfaRelation = pAstCfaRelation;
    binaryExpressionBuilder = pBinaryExpressionBuilder;
    updateStatements = pUpdateStatements;
    multipleUpdateStatements = pMultipleUpdateStatements;
    threadIdsByFunction = buildThreadIdsByFunction(pMapping);
  }

  GhostWitness buildGhostWitness() throws UnrecognizedCodeException {
    ImmutableList.Builder<GhostVariableRecord> ghostVariables = ImmutableList.builder();
    ghostVariables.add(toGhostVariableRecord(NEXT_THREAD_DECLARATION));
    for (CVariableDeclaration ghostVariable : instrumentation.ghostVariables()) {
      ghostVariables.add(toGhostVariableRecord(ghostVariable));
    }
    Map<ContextSwitch, Optional<LocationRecord>> updateLocations = buildUpdateLocations();
    ImmutableList.Builder<GhostUpdateRecord> ghostUpdates = ImmutableList.builder();
    for (Entry<LocationRecord, ImmutableMap<CIdExpression, CExportExpression>> entry :
        buildGhostUpdates(updateLocations).entrySet()) {
      ghostUpdates.add(new GhostUpdateRecord(entry.getKey(), toUpdateRecords(entry.getValue())));
    }
    return new GhostWitness(ghostVariables.build(), ghostUpdates.build(), buildInvariants());
  }

  // Ghost updates =================================================================================

  /** Returns the location of the ghost update of each context switch, if it can have one. */
  private Map<ContextSwitch, Optional<LocationRecord>> buildUpdateLocations() {
    Map<ContextSwitch, Optional<LocationRecord>> rUpdateLocations = new LinkedHashMap<>();
    for (ThreadClause clause : instrumentation.clausesByLabel().values()) {
      for (ContextSwitch contextSwitch : clause.contextSwitches()) {
        rUpdateLocations.computeIfAbsent(
            contextSwitch, c -> c.originalEdge().flatMap(edge -> updateLocation(edge.cfaEdge)));
      }
    }
    return rUpdateLocations;
  }

  /**
   * Returns the ghost updates at each location, ordered by location. The updates at a location are
   * the new values of the ghost variables, the first one is that of {@link #NEXT_THREAD_NAME}.
   */
  private ImmutableMap<LocationRecord, ImmutableMap<CIdExpression, CExportExpression>>
      buildGhostUpdates(Map<ContextSwitch, Optional<LocationRecord>> updateLocations) {

    ListMultimap<LocationRecord, ThreadContextSwitch> contextSwitchesByLocation =
        MultimapBuilder.treeKeys(LOCATION_ORDER).arrayListValues().build();
    for (ThreadClause clause : instrumentation.clausesByLabel().values()) {
      for (ContextSwitch contextSwitch : clause.contextSwitches()) {
        Objects.requireNonNull(updateLocations.get(contextSwitch))
            .ifPresent(l ->
                contextSwitchesByLocation.put(
                    l, new ThreadContextSwitch(clause.threadId(), contextSwitch)));
      }
    }

    // all simulated edges whose execution would perform the ghost update of a location
    SetMultimap<LocationRecord, CFAEdgeForThread> edgesByLocation = LinkedHashMultimap.create();
    for (BlockOrigin blockOrigin : mapping.blockOriginsByLabel().values()) {
      for (CFAEdgeForThread edge : blockOrigin.originalEdgeByStatement()) {
        updateLocation(edge.cfaEdge).ifPresent(l -> edgesByLocation.put(l, edge));
      }
    }

    ImmutableMap.Builder<LocationRecord, ImmutableMap<CIdExpression, CExportExpression>>
        rGhostUpdates = ImmutableMap.builder();
    for (LocationRecord location : contextSwitchesByLocation.keySet()) {
      List<ThreadContextSwitch> contextSwitches = contextSwitchesByLocation.get(location);
      rGhostUpdates.put(
          location,
          buildUpdatesAtLocation(
              location, contextSwitches, edgesByLocation.get(location), updateLocations));
    }
    return rGhostUpdates.buildOrThrow();
  }

  /**
   * Returns the ghost updates at {@code pLocation}, where the clauses of {@code pContextSwitches}
   * end. The updates are performed by every execution of the statement at {@code pLocation}, i.e.
   * by every edge in {@code pEdgesAtLocation}, so they may only claim what holds after each of
   * them. If the statement is an {@code if} statement, the updates depend on its condition, so that
   * they can tell apart its two branches.
   */
  private ImmutableMap<CIdExpression, CExportExpression> buildUpdatesAtLocation(
      LocationRecord pLocation,
      Collection<ThreadContextSwitch> pContextSwitches,
      Collection<CFAEdgeForThread> pEdgesAtLocation,
      Map<ContextSwitch, Optional<LocationRecord>> pUpdateLocations) {

    ImmutableSet<Integer> threadIds =
        transformedImmutableSetCopy(pContextSwitches, c -> Objects.requireNonNull(c).threadId());
    // the location must not tell apart several threads
    if (threadIds.size() != 1 || getThreadsExecuting(functionOf(pLocation)).size() != 1) {
      return noThreadUpdate();
    }
    int threadId = threadIds.iterator().next();
    ListMultimap<CFAEdgeForThread, ContextSwitch> contextSwitchesByEdge =
        MultimapBuilder.linkedHashKeys().arrayListValues().build();
    for (ThreadContextSwitch contextSwitch : pContextSwitches) {
      contextSwitchesByEdge.put(
          contextSwitch.contextSwitch().originalEdge().orElseThrow(),
          contextSwitch.contextSwitch());
    }
    // the edges of the input program that leave the location, e.g. the two branches of an if
    ImmutableSet<CFAEdge> edges =
        transformedImmutableSetCopy(pEdgesAtLocation, edge -> Objects.requireNonNull(edge).cfaEdge);

    if (edges.size() == 1) {
      Map<CIdExpression, CExportExpression> updates =
          buildUpdatesAfterEdge(
              threadId,
              edges.iterator().next(),
              pEdgesAtLocation,
              contextSwitchesByEdge,
              pUpdateLocations);
      return ImmutableMap.copyOf(updates);
    }
    Optional<CAssumeEdge> thenEdge = getExportableThenEdge(edges);
    if (thenEdge.isEmpty()) {
      return noThreadUpdate();
    }
    CAssumeEdge elseEdge =
        (CAssumeEdge)
            edges.stream()
                .filter(edge -> !edge.equals(thenEdge.orElseThrow()))
                .findAny()
                .orElseThrow();
    Map<CIdExpression, CExportExpression> thenUpdates =
        buildUpdatesAfterEdge(
            threadId,
            thenEdge.orElseThrow(),
            pEdgesAtLocation,
            contextSwitchesByEdge,
            pUpdateLocations);
    Map<CIdExpression, CExportExpression> elseUpdates =
        buildUpdatesAfterEdge(
            threadId, elseEdge, pEdgesAtLocation, contextSwitchesByEdge, pUpdateLocations);

    // a ghost variable that a branch does not update keeps its value there
    CExportExpression condition = new CExpressionWrapper(thenEdge.orElseThrow().getExpression());
    Set<CIdExpression> variables = new LinkedHashSet<>();
    variables.add(NEXT_THREAD_VARIABLE);
    variables.addAll(thenUpdates.keySet());
    variables.addAll(elseUpdates.keySet());
    ImmutableMap.Builder<CIdExpression, CExportExpression> rUpdates = ImmutableMap.builder();
    for (CIdExpression variable : variables) {
      CExportExpression unchanged = new CExpressionWrapper(variable);
      CExportExpression thenValue = thenUpdates.getOrDefault(variable, unchanged);
      CExportExpression elseValue = elseUpdates.getOrDefault(variable, unchanged);
      if (thenValue.equals(elseValue)) {
        if (!thenValue.equals(unchanged)) {
          rUpdates.put(variable, thenValue);
        }
      } else {
        rUpdates.put(variable, new CConditionalExpression(condition, thenValue, elseValue));
      }
    }
    return rUpdates.buildOrThrow();
  }

  /**
   * Returns the new values of the ghost variables after the thread {@code pThreadId} executes
   * {@code pEdge}, by ghost variable. A ghost variable that is not in the result keeps its value.
   */
  private Map<CIdExpression, CExportExpression> buildUpdatesAfterEdge(
      int pThreadId,
      CFAEdge pEdge,
      Collection<CFAEdgeForThread> pEdgesAtLocation,
      ListMultimap<CFAEdgeForThread, ContextSwitch> pContextSwitchesByEdge,
      Map<ContextSwitch, Optional<LocationRecord>> pUpdateLocations) {

    ImmutableList<CFAEdgeForThread> threadEdges =
        pEdgesAtLocation.stream()
            .filter(edge -> edge.cfaEdge.equals(pEdge))
            .collect(toImmutableList());
    ImmutableList<ContextSwitch> contextSwitches =
        threadEdges.stream()
            .flatMap(edge -> pContextSwitchesByEdge.get(edge).stream())
            .collect(toImmutableList());
    Map<CIdExpression, CExportExpression> rUpdates = new LinkedHashMap<>();
    if (contextSwitches.isEmpty()) {
      // the thread continues its clause, so nothing changes
      return rUpdates;
    }
    if (!pContextSwitchesByEdge.keySet().containsAll(threadEdges)) {
      // the edge ends a clause only in some call contexts, e.g. a function that is called twice
      rUpdates.put(NEXT_THREAD_VARIABLE, THREAD_WILDCARD_EXPRESSION);
      return rUpdates;
    }
    ImmutableSet<CExportExpression> nextThreadValues =
        transformedImmutableSetCopy(
            contextSwitches,
            c -> nextThreadValue(pThreadId, Objects.requireNonNull(c), pUpdateLocations));
    rUpdates.put(
        NEXT_THREAD_VARIABLE,
        nextThreadValues.size() == 1
            ? nextThreadValues.iterator().next()
            : THREAD_WILDCARD_EXPRESSION);
    // otherwise the other ghost variables keep their previous value, which only makes the reduction
    // weaker
    if (multipleUpdateStatements.contains(SequentializedGhostUpdateStatementType.of(pEdge))) {
      rUpdates.putAll(getCommonGhostUpdates(contextSwitches));
    }
    return rUpdates;
  }

  /**
   * Returns the edge of the {@code then} branch if {@code pEdges} are the two branches of an {@code
   * if} statement, and its condition can be exported, i.e. it uses no variable that the input
   * program does not have.
   */
  private static Optional<CAssumeEdge> getExportableThenEdge(Set<CFAEdge> pEdges) {
    if (pEdges.size() != 2
        || !pEdges.stream().allMatch(edge -> edge instanceof CAssumeEdge)
        || pEdges.stream().map(CFAEdge::getPredecessor).distinct().count() != 1) {
      return Optional.empty();
    }
    Optional<CAssumeEdge> thenEdge =
        pEdges.stream()
            .map(CAssumeEdge.class::cast)
            .filter(CAssumeEdge::getTruthAssumption)
            .findAny();
    if (thenEdge.isEmpty()
        || CFAUtils.getIdExpressionsOfExpression(thenEdge.orElseThrow().getExpression())
            .anyMatch(id ->
                Objects.requireNonNull(id).getName().startsWith(CPACHECKER_TMP_VARIABLE_PREFIX))) {
      return Optional.empty();
    }
    return thenEdge;
  }

  /**
   * Returns the value that {@link #NEXT_THREAD_NAME} takes after the clause of {@code pThreadId}
   * ends with {@code pContextSwitch}.
   */
  private CExportExpression nextThreadValue(
      int pThreadId,
      ContextSwitch pContextSwitch,
      Map<ContextSwitch, Optional<LocationRecord>> pUpdateLocations) {

    if (pContextSwitch.continuationCondition().isEmpty()
        || pContextSwitch.targetLabel().isEmpty()) {
      return THREAD_WILDCARD_EXPRESSION;
    }
    // if the next clause can end without a ghost update, the thread would stay forced after it
    ThreadClause targetClause =
        Objects.requireNonNull(
            instrumentation.clausesByLabel().get(pContextSwitch.targetLabel().orElseThrow()));
    for (ContextSwitch targetContextSwitch : targetClause.contextSwitches()) {
      if (Objects.requireNonNull(pUpdateLocations.get(targetContextSwitch)).isEmpty()) {
        return THREAD_WILDCARD_EXPRESSION;
      }
    }
    CExportExpression condition = pContextSwitch.continuationCondition().orElseThrow();
    CExportExpression thread =
        new CExpressionWrapper(SeqExpressionBuilder.buildIntegerLiteralExpression(pThreadId));
    return condition.equals(new CExpressionWrapper(CIntegerLiteralExpression.ONE))
        ? thread
        : new CConditionalExpression(condition, thread, THREAD_WILDCARD_EXPRESSION);
  }

  /**
   * Returns the ghost updates of the reduction that all of {@code pContextSwitches} perform with
   * the same value, in the order of the first context switch.
   */
  private static Map<CIdExpression, CExportExpression> getCommonGhostUpdates(
      Collection<ContextSwitch> pContextSwitches) {

    Map<CIdExpression, CExportExpression> rCommon = null;
    for (ContextSwitch contextSwitch : pContextSwitches) {
      Map<CIdExpression, CExportExpression> updates = new LinkedHashMap<>();
      for (GhostUpdate update : contextSwitch.ghostUpdates()) {
        updates.put(update.variable(), new CExpressionWrapper(update.value()));
      }
      if (rCommon == null) {
        rCommon = updates;
      } else {
        rCommon.entrySet().retainAll(updates.entrySet());
      }
    }
    return Objects.requireNonNull(rCommon);
  }

  private static ImmutableMap<CIdExpression, CExportExpression> noThreadUpdate() {
    return ImmutableMap.of(NEXT_THREAD_VARIABLE, THREAD_WILDCARD_EXPRESSION);
  }

  /**
   * Returns the location of the statement that {@code pEdge} executes in one atomic step, to which
   * a ghost update can be attached, or an empty {@link Optional} if there is none.
   */
  private Optional<LocationRecord> updateLocation(CFAEdge pEdge) {
    if (!updateStatements.contains(SequentializedGhostUpdateStatementType.of(pEdge))) {
      return Optional.empty();
    }
    return atomicStatementLocation(pEdge)
        .map(location -> toLocationRecord(location, pEdge.getPredecessor()));
  }

  /**
   * Returns the location of the statement that {@code pEdge} executes in one atomic step, or an
   * empty {@link Optional} if there is none. That is an expression statement or declaration that
   * consists of only {@code pEdge}, or an {@code if} statement whose condition is evaluated by
   * {@code pEdge} alone, i.e. without {@code &&}, {@code ||} or calls that the CFA splits into
   * several edges.
   *
   * <p>The statement is not looked up by the node it starts at, because the AST structure does not
   * know at which node a statement directly after a function call starts.
   */
  private Optional<FileLocation> atomicStatementLocation(CFAEdge pEdge) {
    if (!pEdge.getFileLocation().isRealLocation()
        || pEdge instanceof FunctionCallEdge
        || pEdge instanceof FunctionReturnEdge
        || pEdge instanceof FunctionSummaryEdge) {
      return Optional.empty();
    }

    if (pEdge instanceof AssumeEdge) {
      Optional<IfElement> ifElement = astCfaRelation.getIfStructureForConditionEdge(pEdge);
      if (ifElement.isEmpty()) {
        return Optional.empty();
      }
      ASTElement ifStatement = ifElement.orElseThrow().getCompleteElement();
      CFANode conditionNode = pEdge.getPredecessor();
      // the condition is evaluated in one step, and it is the first step of the if statement, e.g.
      // there is no call in the condition that is evaluated before
      if (!ifElement.orElseThrow().getConditionElement().edges().stream()
              .allMatch(
                  edge -> edge instanceof AssumeEdge && edge.getPredecessor().equals(conditionNode))
          || conditionNode.getEnteringEdges().anyMatch(ifStatement.edges()::contains)) {
        return Optional.empty();
      }
      return Optional.of(ifStatement.location());
    }

    FileLocation edgeLocation = pEdge.getFileLocation();
    Optional<ASTElement> statement =
        astCfaRelation.getTightestStatementForStarting(
            edgeLocation.getStartingLineInOrigin(),
            OptionalInt.of(edgeLocation.getStartColumnInLine()));
    if (statement.isEmpty()) {
      return Optional.empty();
    }
    FileLocation statementLocation = statement.orElseThrow().location();
    if (statementLocation.getStartingLineInOrigin() != edgeLocation.getStartingLineInOrigin()
        || statementLocation.getStartColumnInLine() != edgeLocation.getStartColumnInLine()
        || !statement.orElseThrow().edges().contains(pEdge)
        || !statement.orElseThrow().edges().stream()
            .filter(edge -> !(edge instanceof BlankEdge))
            .allMatch(pEdge::equals)) {
      return Optional.empty();
    }
    return Optional.of(statementLocation);
  }

  // Location invariants ===========================================================================

  /**
   * Returns a location invariant at the first statement of each clause, which asserts that the
   * reduction allows the threads that may execute it to do so.
   */
  private ImmutableList<InvariantEntry> buildInvariants() throws UnrecognizedCodeException {
    Set<LocationRecord> locations = new LinkedHashSet<>();
    for (Entry<String, ThreadClause> clause : instrumentation.clausesByLabel().entrySet()) {
      BlockOrigin firstBlock = mapping.blockOriginsByLabel().get(clause.getKey());
      if (firstBlock == null || firstBlock.originalEdgeByStatement().isEmpty()) {
        continue;
      }
      // all statements of the first block start at the same node, e.g. both branches of an if
      CFAEdge edge = firstBlock.originalEdgeByStatement().getFirst().cfaEdge;
      CFANode node = edge.getPredecessor();
      astCfaRelation
          .getStatementStartingAtNode(node)
          .or(() -> atomicStatementLocation(edge))
          .ifPresent(location -> locations.add(toLocationRecord(location, node)));
    }

    ImmutableList.Builder<InvariantEntry> rInvariants = ImmutableList.builder();
    for (LocationRecord location : ImmutableList.sortedCopyOf(LOCATION_ORDER, locations)) {
      rInvariants.add(
          new InvariantEntry(
              toCExpression(buildInvariant(getThreadsExecuting(functionOf(location)))),
              InvariantRecordType.LOCATION_INVARIANT.getKeyword(),
              YAMLWitnessExpressionType.C,
              location));
    }
    return rInvariants.build();
  }

  /**
   * Returns the disjunction that {@link #NEXT_THREAD_NAME} is either {@link #THREAD_WILDCARD_VALUE}
   * or one of {@code pThreadIds}.
   */
  private CExportExpression buildInvariant(ImmutableSet<Integer> pThreadIds)
      throws UnrecognizedCodeException {

    ImmutableList.Builder<CExportExpression> disjuncts = ImmutableList.builder();
    disjuncts.add(buildNextThreadEquals(THREAD_WILDCARD_LITERAL));
    for (int threadId : pThreadIds) {
      disjuncts.add(
          buildNextThreadEquals(SeqExpressionBuilder.buildIntegerLiteralExpression(threadId)));
    }
    ImmutableList<CExportExpression> rDisjuncts = disjuncts.build();
    return rDisjuncts.size() == 1 ? rDisjuncts.getFirst() : new CLogicalOrExpression(rDisjuncts);
  }

  /** Returns the comparison of {@link #NEXT_THREAD_NAME} with {@code pValue}. */
  private CExportExpression buildNextThreadEquals(CIntegerLiteralExpression pValue)
      throws UnrecognizedCodeException {

    return new CExpressionWrapper(
        binaryExpressionBuilder.buildBinaryExpression(
            NEXT_THREAD_VARIABLE, pValue, BinaryOperator.EQUALS));
  }

  // Helpers =======================================================================================

  /**
   * Returns the IDs of all threads that execute a statement of the function {@code pFunctionName},
   * which are the only threads that can be at a location in it.
   */
  private ImmutableSet<Integer> getThreadsExecuting(String pFunctionName) {
    return threadIdsByFunction.get(pFunctionName);
  }

  private static ImmutableSetMultimap<String, Integer> buildThreadIdsByFunction(
      SequentializationMapping pMapping) {

    ImmutableSetMultimap.Builder<String, Integer> rThreadIds =
        ImmutableSetMultimap.<String, Integer>builder().orderValuesBy(Comparator.naturalOrder());
    for (BlockOrigin blockOrigin : pMapping.blockOriginsByLabel().values()) {
      for (CFAEdgeForThread edge : blockOrigin.originalEdgeByStatement()) {
        rThreadIds.put(
            edge.cfaEdge.getPredecessor().getFunction().getOrigName(), blockOrigin.threadId());
      }
    }
    return rThreadIds.build();
  }

  private static String functionOf(LocationRecord pLocation) {
    return pLocation.getFunction();
  }

  // Conversion to the witness format ==============================================================

  /** Returns the C expression of {@code pExpression} in terms of the input program. */
  private static String toCExpression(CExportExpression pExpression)
      throws UnrecognizedCodeException {

    return pExpression.toASTString(AAstNodeRepresentation.ORIGINAL_NAMES);
  }

  @VisibleForTesting
  static GhostVariableRecord toGhostVariableRecord(CVariableDeclaration pDeclaration) {
    return GhostVariableRecord.global(
        pDeclaration.getOrigName(),
        // the ghost code parser of Ultimate knows "unsigned short", but not "unsigned short int"
        pDeclaration.getType().toASTString("").trim().replace("short int", "short"),
        Objects.requireNonNull(pDeclaration.getInitializer())
            .toASTString(AAstNodeRepresentation.ORIGINAL_NAMES));
  }

  private static ImmutableList<GhostVariableUpdateRecord> toUpdateRecords(
      Map<CIdExpression, CExportExpression> pUpdates) throws UnrecognizedCodeException {

    ImmutableList.Builder<GhostVariableUpdateRecord> rRecords = ImmutableList.builder();
    for (Entry<CIdExpression, CExportExpression> update : pUpdates.entrySet()) {
      rRecords.add(
          GhostVariableUpdateRecord.cExpression(
              update.getKey().toASTString(AAstNodeRepresentation.ORIGINAL_NAMES),
              toCExpression(update.getValue())));
    }
    return rRecords.build();
  }

  private static LocationRecord toLocationRecord(FileLocation pLocation, CFANode pNode) {
    return LocationRecord.createLocationRecordAtStart(
        pLocation,
        pNode.getFunction().getFileLocation().getFileName().toString(),
        pNode.getFunction().getOrigName());
  }
}
