// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import static com.google.common.collect.ImmutableList.toImmutableList;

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
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.cpachecker.cfa.ast.AAstNode.AAstNodeRepresentation;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.model.AssumeEdge;
import org.sosy_lab.cpachecker.cfa.model.BlankEdge;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.model.FunctionCallEdge;
import org.sosy_lab.cpachecker.cfa.model.FunctionReturnEdge;
import org.sosy_lab.cpachecker.cfa.model.FunctionSummaryEdge;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.BlockOrigin;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ContextSwitch;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ExecuteUntilConflictInstrumentation;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.GhostUpdate;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.GhostVariable;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ThreadClause;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.CFAEdgeForThread;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.ast.ASTElement;
import org.sosy_lab.cpachecker.util.ast.AstCfaRelation;
import org.sosy_lab.cpachecker.util.ast.IfElement;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantEntry.InvariantRecordType;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.LocationRecord;

/**
 * Translates the partial order reduction {@code executeThreadsUntilConflict} (EUC) of a
 * sequentialization into ghost variables, ghost updates and location invariants for the concurrent
 * input program, see {@link ExecuteUntilConflictInstrumentation} for the reduction itself.
 *
 * <p>The sequentialization simulates the scheduler: after a thread finishes a clause, it either
 * continues or the next thread is chosen, and EUC only allows the latter if the next clause of the
 * thread conflicts with another thread. The witness has no scheduler, the validator explores the
 * interleavings itself. So instead, the ghost variable {@link #EUC_THREAD} names the thread that
 * EUC forces to execute next, or is {@link #NO_THREAD} if any thread may:
 *
 * <ul>
 *   <li>Atomically with the statement that ends a clause of thread {@code i}, i.e. after which the
 *       sequentialization may switch threads, a ghost update sets it to {@code i} if the next
 *       clause of {@code i} does not conflict with any other thread, and to {@link #NO_THREAD}
 *       otherwise. The same update also sets the ghost variables of the reachable memory accesses
 *       of {@code i}, which the conflict is computed from.
 *   <li>A location invariant at the first statement of each clause of thread {@code j} asserts that
 *       {@link #EUC_THREAD} is {@link #NO_THREAD} or {@code j}.
 * </ul>
 *
 * <p>The invariants hold in the executions that the sequentialization with EUC simulates, but not
 * in all executions of the input program, so they are meant to be assumed: a validator that assumes
 * them when a thread executes the statement at their location explores only the executions the
 * reduction keeps. They have to be assumed there, i.e. as part of the step of that thread, and not
 * in every state in which some thread is at their location, because other threads wait at the start
 * of their next clause while the forced thread continues.
 *
 * <p>A ghost update at an {@code if} statement depends on its condition, because the two branches
 * may end a clause differently or not at all. A location of the input program does not tell which
 * thread executes it, e.g. if several threads execute the same function, and a ghost update can
 * only be attached to locations whose statement is executed in one atomic step. Whenever the
 * witness cannot express the reduction exactly, it falls back to a weaker one: {@link #EUC_THREAD}
 * is set to {@link #NO_THREAD}, and the reachable accesses of a thread keep their previous value,
 * which overapproximates the current one because reachable accesses only shrink while a thread
 * executes. In particular, a ghost update never forces a thread to continue into a clause that
 * contains a statement ending it without a ghost update, because then the thread would stay forced
 * after that statement.
 */
final class ExecuteUntilConflictToWitness {

  /** The ghost variable that names the thread EUC forces to execute next. */
  static final String EUC_THREAD = "__MPOR__euc_thread";

  /** The value of {@link #EUC_THREAD} if EUC allows any thread to execute next. */
  static final int NO_THREAD = -1;

  private static final String EUC_THREAD_TYPE = "int";

  /** The prefix of the variables that the CFA introduces, which the input program does not have. */
  private static final String TEMPORARY_VARIABLE_PREFIX = "__CPAchecker_TMP";

  /** The ghost variables, ghost updates and location invariants that express the reduction. */
  record GhostWitness(
      ImmutableList<GhostVariableRecord> ghostVariables,
      ImmutableList<GhostUpdateRecord> ghostUpdates,
      ImmutableList<InvariantEntry> invariants,
      Statistics statistics) {}

  /**
   * How much of the reduction the witness expresses.
   *
   * @param contextSwitches the number of statements that end a clause
   * @param contextSwitchesWithGhostUpdate the number of them that have a ghost update
   * @param forcingGhostUpdates the number of ghost updates that may force a thread to continue
   * @param edgesWithoutGhostUpdate the input program edges simulated by the statements that end a
   *     clause but have no ghost update
   */
  record Statistics(
      int contextSwitches,
      int contextSwitchesWithGhostUpdate,
      int forcingGhostUpdates,
      ImmutableList<String> edgesWithoutGhostUpdate) {}

  /** A statement that ends a clause, together with the thread executing it. */
  private record ThreadContextSwitch(int threadId, ContextSwitch contextSwitch) {}

  private static final Comparator<LocationRecord> LOCATION_ORDER =
      Comparator.comparing(LocationRecord::getFileName)
          .thenComparing(LocationRecord::getLine)
          .thenComparingInt(location -> location.getColumn().orElse(0))
          .thenComparing(LocationRecord::getFunction, Comparator.nullsFirst(String::compareTo));

  private final SequentializationMapping mapping;

  private final ExecuteUntilConflictInstrumentation instrumentation;

  private final AstCfaRelation astCfaRelation;

  /** The IDs of the threads that execute a statement of a function, by the name of the function. */
  private final ImmutableSetMultimap<String, Integer> threadIdsByFunction;

  ExecuteUntilConflictToWitness(
      SequentializationMapping pMapping,
      ExecuteUntilConflictInstrumentation pInstrumentation,
      AstCfaRelation pAstCfaRelation) {

    mapping = pMapping;
    instrumentation = pInstrumentation;
    astCfaRelation = pAstCfaRelation;
    threadIdsByFunction = buildThreadIdsByFunction(pMapping);
  }

  GhostWitness buildGhostWitness() {
    ImmutableList.Builder<GhostVariableRecord> ghostVariables = ImmutableList.builder();
    ghostVariables.add(
        GhostVariableRecord.global(EUC_THREAD, EUC_THREAD_TYPE, String.valueOf(NO_THREAD)));
    for (GhostVariable ghostVariable : instrumentation.ghostVariables()) {
      ghostVariables.add(
          GhostVariableRecord.global(
              ghostVariable.name(), ghostVariable.type(), ghostVariable.initialValue()));
    }
    Map<ContextSwitch, Optional<LocationRecord>> updateLocations = buildUpdateLocations();
    ImmutableMap<LocationRecord, LocationUpdates> updatesByLocation =
        buildGhostUpdates(updateLocations);
    ImmutableList<GhostUpdateRecord> ghostUpdates =
        updatesByLocation.entrySet().stream()
            .map(entry -> new GhostUpdateRecord(entry.getKey(), entry.getValue().updates()))
            .collect(toImmutableList());
    Statistics statistics =
        new Statistics(
            updateLocations.size(),
            (int) updateLocations.values().stream().filter(Optional::isPresent).count(),
            (int) updatesByLocation.values().stream().filter(LocationUpdates::mayForce).count(),
            updateLocations.entrySet().stream()
                .filter(entry -> entry.getValue().isEmpty())
                .map(entry ->
                    entry
                        .getKey()
                        .originalEdge()
                        .map(edge -> edge.cfaEdge.toString())
                        .orElse("<no single edge>"))
                .collect(toImmutableList()));
    return new GhostWitness(ghostVariables.build(), ghostUpdates, buildInvariants(), statistics);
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

  /** Returns the ghost updates at each location, ordered by location. */
  private ImmutableMap<LocationRecord, LocationUpdates> buildGhostUpdates(
      Map<ContextSwitch, Optional<LocationRecord>> updateLocations) {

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

    ImmutableMap.Builder<LocationRecord, LocationUpdates> rGhostUpdates = ImmutableMap.builder();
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
   * The ghost updates at one location.
   *
   * @param updates the updates, the first one is that of {@link #EUC_THREAD}
   * @param mayForce whether the updates may force a thread to continue
   */
  private record LocationUpdates(
      ImmutableList<GhostVariableUpdateRecord> updates, boolean mayForce) {}

  /**
   * Returns the ghost updates at {@code pLocation}, where the clauses of {@code pContextSwitches}
   * end. The updates are performed by every execution of the statement at {@code pLocation}, i.e.
   * by every edge in {@code pEdgesAtLocation}, so they may only claim what holds after each of
   * them. If the statement is an {@code if} statement, the updates depend on its condition, so that
   * they can tell apart its two branches.
   */
  private LocationUpdates buildUpdatesAtLocation(
      LocationRecord pLocation,
      Collection<ThreadContextSwitch> pContextSwitches,
      Collection<CFAEdgeForThread> pEdgesAtLocation,
      Map<ContextSwitch, Optional<LocationRecord>> pUpdateLocations) {

    ImmutableSet<Integer> threadIds =
        pContextSwitches.stream()
            .map(ThreadContextSwitch::threadId)
            .collect(ImmutableSet.toImmutableSet());
    // the location must not tell apart several threads
    if (threadIds.size() != 1 || getThreadsExecuting(functionOf(pLocation)).size() != 1) {
      return new LocationUpdates(ImmutableList.of(noThreadUpdate()), false);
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
        pEdgesAtLocation.stream().map(edge -> edge.cfaEdge).collect(ImmutableSet.toImmutableSet());

    if (edges.size() == 1) {
      Map<String, String> updates =
          buildUpdatesAfterEdge(
              threadId,
              edges.iterator().next(),
              pEdgesAtLocation,
              contextSwitchesByEdge,
              pUpdateLocations);
      return new LocationUpdates(toUpdateRecords(updates), mayForce(updates.get(EUC_THREAD)));
    }
    Optional<AssumeEdge> thenEdge = getExportableThenEdge(edges);
    if (thenEdge.isEmpty()) {
      return new LocationUpdates(ImmutableList.of(noThreadUpdate()), false);
    }
    AssumeEdge elseEdge =
        (AssumeEdge)
            edges.stream()
                .filter(edge -> !edge.equals(thenEdge.orElseThrow()))
                .findAny()
                .orElseThrow();
    Map<String, String> thenUpdates =
        buildUpdatesAfterEdge(
            threadId,
            thenEdge.orElseThrow(),
            pEdgesAtLocation,
            contextSwitchesByEdge,
            pUpdateLocations);
    Map<String, String> elseUpdates =
        buildUpdatesAfterEdge(
            threadId, elseEdge, pEdgesAtLocation, contextSwitchesByEdge, pUpdateLocations);

    // a ghost variable that a branch does not update keeps its value there
    String condition =
        thenEdge
            .orElseThrow()
            .getExpression()
            .toParenthesizedASTString(AAstNodeRepresentation.ORIGINAL_NAMES);
    Set<String> variables = new LinkedHashSet<>();
    variables.add(EUC_THREAD);
    variables.addAll(thenUpdates.keySet());
    variables.addAll(elseUpdates.keySet());
    Map<String, String> rUpdates = new LinkedHashMap<>();
    for (String variable : variables) {
      String thenValue = thenUpdates.getOrDefault(variable, variable);
      String elseValue = elseUpdates.getOrDefault(variable, variable);
      if (thenValue.equals(elseValue)) {
        if (!thenValue.equals(variable)) {
          rUpdates.put(variable, thenValue);
        }
      } else {
        rUpdates.put(variable, condition + " ? (" + thenValue + ") : (" + elseValue + ")");
      }
    }
    return new LocationUpdates(
        toUpdateRecords(rUpdates),
        mayForce(thenUpdates.get(EUC_THREAD)) || mayForce(elseUpdates.get(EUC_THREAD)));
  }

  /**
   * Returns the new values of the ghost variables after the thread {@code pThreadId} executes
   * {@code pEdge}, by ghost variable. A ghost variable that is not in the result keeps its value.
   */
  private Map<String, String> buildUpdatesAfterEdge(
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
    Map<String, String> rUpdates = new LinkedHashMap<>();
    if (contextSwitches.isEmpty()) {
      // the thread continues its clause, so nothing changes
      return rUpdates;
    }
    if (!pContextSwitchesByEdge.keySet().containsAll(threadEdges)) {
      // the edge ends a clause only in some call contexts, e.g. a function that is called twice
      rUpdates.put(EUC_THREAD, String.valueOf(NO_THREAD));
      return rUpdates;
    }
    ImmutableSet<String> eucThreadValues =
        contextSwitches.stream()
            .map(c -> eucThreadValue(pThreadId, c, pUpdateLocations))
            .collect(ImmutableSet.toImmutableSet());
    rUpdates.put(
        EUC_THREAD,
        eucThreadValues.size() == 1
            ? eucThreadValues.iterator().next()
            : String.valueOf(NO_THREAD));
    // a ghost variable of the reachable accesses is only updated if all context switches agree on
    // its new value, otherwise it keeps its previous value, which overapproximates the new one
    rUpdates.putAll(getCommonGhostUpdates(contextSwitches));
    return rUpdates;
  }

  /**
   * Returns the edge of the {@code then} branch if {@code pEdges} are the two branches of an {@code
   * if} statement, and its condition can be exported, i.e. it uses no variable that the input
   * program does not have.
   */
  private static Optional<AssumeEdge> getExportableThenEdge(Set<CFAEdge> pEdges) {
    if (pEdges.size() != 2
        || !pEdges.stream().allMatch(edge -> edge instanceof AssumeEdge)
        || pEdges.stream().map(CFAEdge::getPredecessor).distinct().count() != 1) {
      return Optional.empty();
    }
    Optional<AssumeEdge> thenEdge =
        pEdges.stream()
            .map(AssumeEdge.class::cast)
            .filter(AssumeEdge::getTruthAssumption)
            .findAny();
    if (thenEdge.isEmpty()
        || CFAUtils.getIdExpressionsOfExpression(thenEdge.orElseThrow().getExpression())
            .anyMatch(id -> id.getName().startsWith(TEMPORARY_VARIABLE_PREFIX))) {
      return Optional.empty();
    }
    return thenEdge;
  }

  private static ImmutableList<GhostVariableUpdateRecord> toUpdateRecords(
      Map<String, String> pUpdates) {
    return pUpdates.entrySet().stream()
        .map(update -> GhostVariableUpdateRecord.cExpression(update.getKey(), update.getValue()))
        .collect(toImmutableList());
  }

  /** Returns whether {@link #EUC_THREAD} may name a thread after it is set to {@code pValue}. */
  private static boolean mayForce(@Nullable String pValue) {
    return pValue != null && !pValue.equals(String.valueOf(NO_THREAD));
  }

  /**
   * Returns the value that {@link #EUC_THREAD} takes after the clause of {@code pThreadId} ends
   * with {@code pContextSwitch}.
   */
  private String eucThreadValue(
      int pThreadId,
      ContextSwitch pContextSwitch,
      Map<ContextSwitch, Optional<LocationRecord>> pUpdateLocations) {

    if (pContextSwitch.continuationCondition().isEmpty()
        || pContextSwitch.targetLabel().isEmpty()) {
      return String.valueOf(NO_THREAD);
    }
    // if the next clause can end without a ghost update, the thread would stay forced after it
    ThreadClause targetClause =
        Objects.requireNonNull(
            instrumentation.clausesByLabel().get(pContextSwitch.targetLabel().orElseThrow()));
    for (ContextSwitch targetContextSwitch : targetClause.contextSwitches()) {
      if (Objects.requireNonNull(pUpdateLocations.get(targetContextSwitch)).isEmpty()) {
        return String.valueOf(NO_THREAD);
      }
    }
    String condition = pContextSwitch.continuationCondition().orElseThrow();
    if (condition.equals("1")) {
      return String.valueOf(pThreadId);
    }
    return "(" + condition + ") ? " + pThreadId + " : " + NO_THREAD;
  }

  /**
   * Returns the ghost updates of the reachable accesses that all of {@code pContextSwitches}
   * perform with the same value, in the order of the first context switch.
   */
  private static Map<String, String> getCommonGhostUpdates(
      Collection<ContextSwitch> pContextSwitches) {

    Map<String, String> rCommon = null;
    for (ContextSwitch contextSwitch : pContextSwitches) {
      Map<String, String> updates = new LinkedHashMap<>();
      for (GhostUpdate update : contextSwitch.ghostUpdates()) {
        updates.put(update.variable(), update.value());
      }
      if (rCommon == null) {
        rCommon = updates;
      } else {
        rCommon.entrySet().retainAll(updates.entrySet());
      }
    }
    return Objects.requireNonNull(rCommon);
  }

  private static GhostVariableUpdateRecord noThreadUpdate() {
    return GhostVariableUpdateRecord.cExpression(EUC_THREAD, String.valueOf(NO_THREAD));
  }

  /**
   * Returns the location of the statement that {@code pEdge} executes in one atomic step, to which
   * a ghost update can be attached, or an empty {@link Optional} if there is none.
   */
  private Optional<LocationRecord> updateLocation(CFAEdge pEdge) {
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
   * Returns a location invariant at the first statement of each clause, which asserts that EUC
   * allows the threads that may execute it to do so.
   */
  private ImmutableList<InvariantEntry> buildInvariants() {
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

    return locations.stream()
        .sorted(LOCATION_ORDER)
        .map(location ->
            new InvariantEntry(
                buildInvariant(getThreadsExecuting(functionOf(location))),
                InvariantRecordType.LOCATION_INVARIANT.getKeyword(),
                YAMLWitnessExpressionType.C,
                location))
        .collect(toImmutableList());
  }

  /** Returns {@code euc_thread == -1 || euc_thread == j0 || ...} for all {@code pThreadIds}. */
  private static String buildInvariant(ImmutableSet<Integer> pThreadIds) {
    StringBuilder rInvariant = new StringBuilder();
    rInvariant.append("(").append(EUC_THREAD).append(" == ").append(NO_THREAD).append(")");
    for (int threadId : pThreadIds) {
      rInvariant.append(" || (").append(EUC_THREAD).append(" == ").append(threadId).append(")");
    }
    return rInvariant.toString();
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

  private static LocationRecord toLocationRecord(FileLocation pLocation, CFANode pNode) {
    return LocationRecord.createLocationRecordAtStart(
        pLocation,
        pNode.getFunction().getFileLocation().getFileName().toString(),
        pNode.getFunction().getOrigName());
  }
}
