// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2024 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.automaton;

import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;
import static org.sosy_lab.cpachecker.cpa.automaton.AutomatonGraphmlParser.THREAD_ID_VAR_NAME;
import static org.sosy_lab.cpachecker.cpa.automaton.AutomatonGraphmlParser.getThreadIdAssignment;

import com.google.common.base.Verify;
import com.google.common.collect.FluentIterable;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.Multimap;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.Optionals;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.CParser;
import org.sosy_lab.cpachecker.cfa.CProgramScope;
import org.sosy_lab.cpachecker.cfa.DummyScope;
import org.sosy_lab.cpachecker.cfa.ast.AExpression;
import org.sosy_lab.cpachecker.cfa.ast.AFunctionCallAssignmentStatement;
import org.sosy_lab.cpachecker.cfa.ast.AStatement;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.model.AReturnStatementEdge;
import org.sosy_lab.cpachecker.cfa.model.AStatementEdge;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.model.FunctionEntryNode;
import org.sosy_lab.cpachecker.cfa.model.c.CAssumeEdge;
import org.sosy_lab.cpachecker.cfa.parser.Scope;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.And;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckClosestFullExpressionMatchesColumnAndLine;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckCoversColumnAndLine;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckCurrentThreadId;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckEndsAtNodes;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckEntersElement;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckIsFunctionReturnEdge;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckMatchesColumnAndLine;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckPassesThroughNodes;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.CheckReachesElement;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.IsStatementEdge;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonBoolExpr.Or;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonGraphmlParser.WitnessParseException;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonWitnessV2ParserUtils.InvalidYAMLWitnessException;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.CParserUtils;
import org.sosy_lab.cpachecker.util.CParserUtils.ParserTools;
import org.sosy_lab.cpachecker.util.LoopStructure;
import org.sosy_lab.cpachecker.util.LoopStructure.Loop;
import org.sosy_lab.cpachecker.util.ast.ASTElement;
import org.sosy_lab.cpachecker.util.ast.AstCfaRelation;
import org.sosy_lab.cpachecker.util.ast.AstUtils.BoundaryNodesComputationFailed;
import org.sosy_lab.cpachecker.util.ast.IfElement;
import org.sosy_lab.cpachecker.util.ast.IterationElement;
import org.sosy_lab.cpachecker.util.expressions.ExpressionTrees;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.YAMLWitnessVersion;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.AbstractEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.SegmentRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.ViolationSequenceEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.WaypointRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.WaypointRecord.WaypointAction;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.WaypointRecord.WaypointType;

/**
 * Parser building a witness automaton from a violation witness in one of the YAML witness format
 * versions 2.0, 2.1 or 2.2.
 *
 * <p>The three versions differ only by a handful of features. Instead of modelling each version
 * with its own subclass, this parser asks a set of {@code supports...} feature predicates, based on
 * the {@link YAMLWitnessVersion} it was created for, whether a given feature may be used. This
 * keeps the shared logic in a single place and makes the version-specific behavior explicit at the
 * point where it matters.
 *
 * <p><pMore information about the witness format can be found in the <a
 * href="https://gitlab.com/sosy-lab/benchmarking/sv-witnesses/-/blob/main/user-guide/Witness-Format.md">Witnesses
 * Format</a>.
 *
 * <p>In addition, the properties supported by each witness version are primarily relevant for the
 * SV-COMP competition and therefore kept track in the SV-COMP documentation: <a
 * href="https://sv-comp.sosy-lab.org/2027/rules.php">SV-COMP 2027 Rules</a>.
 */
public final class AutomatonWitnessViolationV2Parser extends AutomatonWitnessV2ParserCommon {

  private final CParser cparser;
  private final ParserTools parserTools;

  /** Whether the automaton under construction keeps track of the thread ids of the witness. */
  private boolean tracksThreadIds = false;

  public static String THREAD_ID_QUERY = "checkCurrentThreadId==";

  AutomatonWitnessViolationV2Parser(
      Configuration pConfig,
      LogManager pLogger,
      ShutdownNotifier pShutdownNotifier,
      CFA pCFA,
      YAMLWitnessVersion pVersion)
      throws InvalidConfigurationException {
    super(pConfig, pLogger, pShutdownNotifier, pCFA, pVersion);
    cparser =
        CParserUtils.createWitnessExpressionParser(
            pConfig, pCFA.getMachineModel(), pShutdownNotifier);
    parserTools = ParserTools.create(ExpressionTrees.newFactory(), pCFA.getMachineModel(), pLogger);
  }

  // ===========================================================================
  // Feature predicates: which features of the YAML witness format are supported
  // by the witness version this parser was created for.
  // ===========================================================================

  /**
   * Cycle (lasso) waypoints, used to describe liveness violations, are available from witness
   * version 2.1 on. Without them a witness can only describe a single reachability target.
   */
  private boolean supportsCycleWaypoints() {
    return version != YAMLWitnessVersion.V2;
  }

  /**
   * Multiple target waypoints in a single segment are used to describe data races, where two memory
   * accesses have to be reached without a fixed order. This is a witness version 2.2 feature.
   */
  private boolean supportsMultipleTargetWaypoints() {
    return version == YAMLWitnessVersion.V2d2;
  }

  /**
   * Per-waypoint thread identifiers, used to validate violation witnesses for concurrent programs,
   * are a witness version 2.2 feature.
   */
  private boolean supportsThreadIdentifiers() {
    return version == YAMLWitnessVersion.V2d2;
  }

  // ===========================================================================
  // Waypoint handlers
  // ===========================================================================

  /**
   * Restricts the given trigger of a waypoint to the thread the waypoint belongs to. Waypoints
   * without a thread identifier, and witnesses whose version does not {@link
   * #supportsThreadIdentifiers() know about thread identifiers} at all, are returned unchanged.
   *
   * <p>If the CFA was cloned per thread, the edge names its thread. Otherwise, which thread is
   * currently active is not something the witness automaton can decide by looking at the CFA edge,
   * so the check is delegated to the {@link org.sosy_lab.cpachecker.cpa.threading.ThreadingCPA} by
   * querying it (see {@link AutomatonBoolExpr.CheckCurrentThreadId}). As a consequence, an analysis
   * that does not track threads at all cannot evaluate the resulting expression. This is
   * intentional: it is how {@link org.sosy_lab.cpachecker.core.algorithm.RestartAlgorithm} learns
   * that the task is concurrent and that it needs to continue with a configuration which can handle
   * concurrency.
   *
   * <p>The location is checked first, so that edges which do not match the waypoint at all are
   * rejected without waiting for the states of the other CPAs.
   */
  private AutomatonBoolExpr restrictToThread(AutomatonBoolExpr pTrigger, OptionalInt pThreadId) {
    if (!supportsThreadIdentifiers() || pThreadId.isEmpty()) {
      return pTrigger;
    }
    return new And(pTrigger, new CheckCurrentThreadId(pThreadId.orElseThrow()));
  }

  /**
   * The waitlist strategy behind {@code analysis.traversal.byAutomatonVariable} pops the state with
   * the <em>highest</em> value of the variable first, so the value has to grow as the witness is
   * followed. We therefore store the negated distance, just like {@link AutomatonGraphmlParser}
   * does.
   */
  AutomatonAction distanceToViolationAction(int pDistanceToViolation) {
    return new AutomatonAction.Assignment(
        AutomatonGraphmlParser.DISTANCE_TO_VIOLATION,
        new AutomatonIntExpr.Constant(-pDistanceToViolation));
  }

  AutomatonTransition.Builder distanceToViolation(
      AutomatonTransition.Builder pBuilder, int pDistance) {
    return pBuilder.withActions(ImmutableList.of(distanceToViolationAction(pDistance)));
  }

  /**
   * Matches the evaluation of the location of a target waypoint: the statement starting there or,
   * at the closing brace of a function, the end of its body without an explicit return.
   *
   * @throws WitnessParseException if neither exists
   */
  private AutomatonBoolExpr matchTargetLocation(int pLine, OptionalInt pColumn)
      throws WitnessParseException {
    Optional<ASTElement> statement =
        cfa.getAstCfaRelation().getTightestStatementForStarting(pLine, pColumn);
    Optional<FunctionEntryNode> function = functionWithClosingBraceAt(pLine, pColumn);
    if (function.isPresent() && (pColumn.isPresent() || statement.isEmpty())) {
      // An explicit return is matched at its own location, not at the closing brace
      ImmutableSet<CFANode> exitNode =
          ImmutableSet.copyOf(Optionals.asSet(function.orElseThrow().getExitNode()));
      return new CheckPassesThroughNodes(
          FluentIterable.from(exitNode)
              .transformAndConcat(CFANode::getEnteringEdges)
              .filter(edge -> !(edge instanceof AReturnStatementEdge))
              .transform(CFAEdge::getPredecessor)
              .toSet(),
          exitNode);
    }
    if (statement.isEmpty()) {
      throw new WitnessParseException(
          "No statement or end of a function matches the target waypoint at "
              + describeLocation(pLine, pColumn));
    }

    // The violation points to the largest full expression which produces the error.
    //
    // TODO: Currently we only deal with statements as targets. In the future we may want to
    //  consider the full expression more closely.
    return new Or(
        new CheckMatchesColumnAndLine(
            statement.orElseThrow().location().getStartColumnInLine(), pLine),
        new CheckClosestFullExpressionMatchesColumnAndLine(
            pColumn, pLine, cfa.getAstCfaRelation()));
  }

  /**
   * The statement starting at the location of a waypoint.
   *
   * @throws WitnessParseException if there is none
   */
  private ASTElement statementStartingAt(int pLine, OptionalInt pColumn)
      throws WitnessParseException {
    return cfa.getAstCfaRelation()
        .getTightestStatementForStarting(pLine, pColumn)
        .orElseThrow(() ->
            new WitnessParseException(
                "No statement matches the waypoint at " + describeLocation(pLine, pColumn)));
  }

  private static String describeLocation(int pLine, OptionalInt pColumn) {
    return "line " + pLine + (pColumn.isPresent() ? ", column " + pColumn.orElseThrow() : "");
  }

  /** The function whose closing brace is at the location, without column the first in the line. */
  private Optional<FunctionEntryNode> functionWithClosingBraceAt(int pLine, OptionalInt pColumn) {
    return cfa.getAllFunctions().values().stream()
        .filter(entry -> {
          FileLocation location = entry.getFileLocation();
          // The end column is the one after the closing brace
          return location.getEndingLineInOrigin() == pLine
              && (pColumn.isEmpty() || location.getEndColumnInLine() - 1 == pColumn.orElseThrow());
        })
        .min(Comparator.comparingInt(entry -> entry.getFileLocation().getEndColumnInLine()));
  }

  /**
   * Handles a target waypoint
   *
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param followColumn the column at which the target is
   * @param threadId the thread the target belongs to, if the witness names one
   * @param pDistanceToViolation the distance to the violation
   * @param transitions of the automaton that we extended by transition for given waypoint
   * @param automatonStates that we extended by the target state
   */
  void handleTarget(
      String nextStateId,
      Integer followLine,
      OptionalInt followColumn,
      OptionalInt threadId,
      Integer pDistanceToViolation,
      String currentStateId,
      ImmutableList.Builder<AutomatonTransition> transitions,
      ImmutableList.Builder<AutomatonInternalState> automatonStates)
      throws WitnessParseException {
    AutomatonBoolExpr expr =
        restrictToThread(matchTargetLocation(followLine, followColumn), threadId);

    AutomatonTransition.Builder transitionBuilder =
        new AutomatonTransition.Builder(expr, nextStateId);
    transitionBuilder = distanceToViolation(transitionBuilder, pDistanceToViolation);

    // When we match the target state we want to enter the error location immediately
    transitionBuilder = transitionBuilder.withAssertion(createViolationAssertion());

    // We need to copy the target information such that CPAchecker returns the correct information
    // for the violated property. If this is not set it will return "WitnessAutomaton"
    AutomatonTransition transition =
        new AutomatonGraphmlParser.TargetInformationCopyingAutomatonTransition(transitionBuilder);

    transitions.add(transition);
    // Add the state directly, since we are exiting the loop afterward
    automatonStates.add(
        new AutomatonInternalState(
            currentStateId,
            transitions.build(),
            /* pIsTarget= */ false,
            /* pAllTransitions= */ false,
            /* pIsCycleStart= */ false));
  }

  /**
   * Handle a state which is not the last in the automaton the same way a target state is handled.
   * This is useful when dealing with data-race witnesses which have multi-target segments.
   *
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param followColumn the column at which the target is
   * @param threadId the thread the target belongs to, if the witness names one
   * @param pDistanceToViolation the distance to the violation
   * @param transitions of the automaton that we extended by transition for given waypoint
   */
  void handleIntermediateTarget(
      String nextStateId,
      Integer followLine,
      OptionalInt followColumn,
      OptionalInt threadId,
      Integer pDistanceToViolation,
      ImmutableList.Builder<AutomatonTransition> transitions)
      throws WitnessParseException {
    AutomatonBoolExpr expr =
        restrictToThread(matchTargetLocation(followLine, followColumn), threadId);

    AutomatonTransition.Builder transitionBuilder =
        new AutomatonTransition.Builder(expr, nextStateId);
    transitionBuilder = distanceToViolation(transitionBuilder, pDistanceToViolation);

    // We need to copy the target information such that CPAchecker returns the correct information
    // for the violated property. If this is not set it will return "WitnessAutomaton"
    transitions.add(transitionBuilder.build());
  }

  /**
   * Create automaton transitions matching an assumption waypoint
   *
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param enterElement the element in the AST that should be entered in order to pass this
   *     waypoint
   * @param function the function in which the waypoint is valid
   * @param pDistanceToViolation the distance to the violation
   * @param constraint the constraint
   * @param transitions of the automaton that we extended by transition for given waypoint
   * @throws InterruptedException if the function call is interrupted
   * @throws WitnessParseException if the constraint cannot be parsed
   */
  void handleAssumption(
      String nextStateId,
      ASTElement enterElement,
      int followLine,
      OptionalInt threadId,
      String function,
      Integer pDistanceToViolation,
      String constraint,
      ImmutableList.Builder<AutomatonTransition> transitions)
      throws InterruptedException, WitnessParseException {
    transitions.add(
        createAssumptionTransition(
            nextStateId,
            enterElement,
            followLine,
            threadId,
            function,
            pDistanceToViolation,
            constraint,
            /* pMatchEnteringEdge= */ true));
  }

  /**
   * Create the automaton transition of an assumption waypoint, see {@link #handleAssumption}.
   *
   * @param pMatchEnteringEdge whether the transition also matches the first edge of the element,
   *     otherwise it matches only the edges that reach the sequence point before the element
   */
  private AutomatonTransition createAssumptionTransition(
      String nextStateId,
      ASTElement enterElement,
      int followLine,
      OptionalInt threadId,
      String function,
      Integer pDistanceToViolation,
      String constraint,
      boolean pMatchEnteringEdge)
      throws InterruptedException, WitnessParseException {

    // The semantics of the witnesses V2 imply that every assumption waypoint should be
    // valid before the sequence statement it points to. Due to the semantics of the format:
    // "An assumption waypoint is evaluated at the sequence point immediately before the
    // waypoint location. The waypoint is passed if the given constraint evaluates to true."
    // Therefore, we need the Reaches Offset guard.
    //
    // Since it can happen that an assumption is directly after a function return
    // like for the witness `test/programs/concurrency/concurrent-unreach.witness-2.2.yml`
    // it can happen that reaches is not evaluated correctly and is never passed.
    // For such a case we have the enters as a backup which puts the assumption after the edge.
    // If the edge of the previous waypoint reaches the element, the assumption is passed on that
    // edge as well, see createViolationAutomatonFromEntries.
    Optional<ImmutableSet<CFANode>> nodesBeforeEmptyBody =
        enterElement.edges().isEmpty() ? nodesBeforeEmptyLoopBody(enterElement) : Optional.empty();
    AutomatonBoolExpr reachesElement = new CheckReachesElement(enterElement);
    AutomatonBoolExpr expr =
        restrictToThread(
            nodesBeforeEmptyBody.isPresent()
                ? new CheckEndsAtNodes(nodesBeforeEmptyBody.orElseThrow())
                : pMatchEnteringEdge
                    ? new AutomatonBoolExpr.Or(reachesElement, new CheckEntersElement(enterElement))
                    : reachesElement,
            threadId);

    AutomatonTransition.Builder transitionBuilder =
        new AutomatonTransition.Builder(expr, nextStateId);
    transitionBuilder = distanceToViolation(transitionBuilder, pDistanceToViolation);

    // The constraint is evaluated among the variables in scope before the statement
    Optional<CFANode> nodeBefore =
        nodesBeforeEmptyBody.isPresent()
            ? nodesBeforeEmptyBody.orElseThrow().stream().findFirst()
            : Optional.ofNullable(function)
                .flatMap(f -> cfa.getAstCfaRelation().getNodeBeforeStatement(enterElement, f));
    handleConstraint(
        constraint, Optional.ofNullable(function), followLine, nodeBefore, transitionBuilder);

    return transitionBuilder.build();
  }

  /**
   * An empty loop body, like in {@code while (c);}, has no CFA edges. The sequence point before it
   * is directly after the controlling expression enters the loop, i.e., at the successors of the
   * controlling expression which stay inside the loop.
   */
  private Optional<ImmutableSet<CFANode>> nodesBeforeEmptyLoopBody(ASTElement pBody) {
    Optional<ASTElement> controllingExpression =
        cfa.getAstCfaRelation()
            .getIterationStructureWithBody(pBody)
            .flatMap(IterationElement::getControllingExpression);
    if (controllingExpression.isEmpty() || cfa.getLoopStructure().isEmpty()) {
      return Optional.empty();
    }

    LoopStructure loopStructure = cfa.getLoopStructure().orElseThrow();
    ImmutableSet<CFAEdge> conditionEdges = controllingExpression.orElseThrow().edges();
    ImmutableSet<CFANode> conditionNodes =
        transformedImmutableSetCopy(conditionEdges, CFAEdge::getPredecessor);
    ImmutableSet<CFANode> loopNodes =
        FluentIterable.from(conditionNodes)
            .filter(CFANode::isLoopStart)
            .transformAndConcat(loopStructure::getLoopsForLoopHead)
            .transformAndConcat(Loop::getLoopNodes)
            .toSet();
    ImmutableSet<CFANode> nodes =
        FluentIterable.from(conditionEdges)
            .transform(CFAEdge::getSuccessor)
            .filter(node -> loopNodes.contains(node) && !conditionNodes.contains(node))
            .toSet();
    return nodes.isEmpty() ? Optional.empty() : Optional.of(nodes);
  }

  /**
   * Transform a branching waypoint into automata transitions
   *
   * @param pAstCfaRelation the relation between the CFA and ast to find out which if statement is
   *     being considered
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param followColumn the column at which the target is
   * @param pDistanceToViolation the distance to the violation
   * @param pBranchToFollow which branch to follow, if true the if branch is followed
   * @param transitions of the automaton that we extended by transition for given waypoint
   */
  void handleFollowWaypointAtStatement(
      AstCfaRelation pAstCfaRelation,
      String nextStateId,
      OptionalInt followColumn,
      Integer followLine,
      OptionalInt threadId,
      Integer pDistanceToViolation,
      Boolean pBranchToFollow,
      ImmutableList.Builder<AutomatonTransition> transitions)
      throws WitnessParseException {
    Verify.verifyNotNull(pAstCfaRelation);
    Optional<IfElement> optionalIfStructure =
        pAstCfaRelation.getIfStructureFollowingColumnAtTheSameLine(followLine, followColumn);
    Optional<IterationElement> optionalIterationStructure =
        pAstCfaRelation.getIterationStructureFollowingColumnAtTheSameLine(followColumn, followLine);
    // Both may follow the column, e.g., in `while (c) { if (d) ... }`, then the waypoint refers to
    // the one that starts first
    if (optionalIfStructure.isPresent() && optionalIterationStructure.isPresent()) {
      FileLocation ifLocation = optionalIfStructure.orElseThrow().getCompleteElement().location();
      FileLocation loopLocation =
          optionalIterationStructure.orElseThrow().getCompleteElement().location();
      if (loopLocation.getNodeOffset() < ifLocation.getNodeOffset()) {
        optionalIfStructure = Optional.empty();
      }
    }

    // This is the case for ternary operators, which are expressions and therefore not covered by if
    // or iteration structures which only cover statements.
    Optional<ASTElement> astElement =
        pAstCfaRelation.getTightestStatementForStarting(followLine, followColumn);

    Optional<List<AutomatonTransition>> newTransitions;
    if (optionalIfStructure.isEmpty()
        && optionalIterationStructure.isEmpty()
        && astElement.isEmpty()) {
      logger.log(
          Level.INFO, "Could not find an element corresponding to the waypoint, skipping it");
      return;
    }

    Set<CFANode> nodesCondition;
    Set<CFANode> nodesThenBranch;
    Set<CFANode> nodesElseBranch;

    if (optionalIfStructure.isPresent()) {
      IfElement ifElement = optionalIfStructure.orElseThrow();
      nodesCondition = ifElement.getConditionNodes().toSet();
      try {
        nodesThenBranch = ifElement.getNodesBetweenConditionAndThenBranch();
        nodesElseBranch = ifElement.getNodesBetweenConditionAndElseBranch();
      } catch (BoundaryNodesComputationFailed e) {
        logger.logDebugException(e, "Could not compute the nodes between the condition and branch");
        return;
      }

    } else if (optionalIterationStructure.isPresent()) {
      IterationElement iterationElement = optionalIterationStructure.orElseThrow();
      nodesCondition = iterationElement.getControllingExpressionNodes().toSet();
      try {
        nodesThenBranch = iterationElement.getNodesBetweenConditionAndBody();
        nodesElseBranch = iterationElement.getNodesBetweenConditionAndExit();
      } catch (BoundaryNodesComputationFailed e) {
        logger.logDebugException(e, "Could not compute the nodes between the condition and branch");
        return;
      }
    } else if (astElement.isPresent()) {
      // Ternary operator case, we cannot currently distinguish between then and else branch.
      // Therefore, we first check if we are really in a ternary operator, by checking if we
      // have assume edges at this location, and if so, we throw an exception that we cannot
      // support this.
      //
      // Else we could not find a proper if or iteration structure, but we have a statement
      // here, to continue with validating the witness we just log this and skip the waypoint.
      // This does not conform to the witness spec, but will be complete, i.e., we will not
      // miss violations due to this.
      ImmutableList<CAssumeEdge> edges =
          FluentIterable.from(astElement.orElseThrow().edges()).filter(CAssumeEdge.class).toList();

      if (edges.isEmpty()) {
        logger.log(
            Level.INFO,
            "Could not find a "
                + "statement corresponding to the location at line "
                + followLine
                + " and column "
                + followColumn
                + " of the statement, skipping it");
        return;
      }

      throw new WitnessParseException(
          "Ternary operators as branching waypoints are currently not supported!");

    } else {
      throw new AssertionError("This should never happen");
    }

    // When the condition is empty we still want to be able to pass the waypoint
    Set<CFANode> adaptedNodesCondition =
        nodesCondition.isEmpty()
            ? FluentIterable.from(nodesThenBranch)
                .append(nodesElseBranch)
                .transformAndConcat(CFAUtils::allPredecessorsOf)
                .toSet()
            : nodesCondition;

    AutomatonBoolExpr condition =
        restrictToThread(
            new CheckPassesThroughNodes(
                adaptedNodesCondition, pBranchToFollow ? nodesThenBranch : nodesElseBranch),
            threadId);
    AutomatonTransition followBranchTransition =
        distanceToViolation(
                new AutomatonTransition.Builder(condition, nextStateId), pDistanceToViolation)
            .build();

    // Add break state for the other branch, since we don't want to explore it.
    // This is restricted to the same thread as well, since another thread taking the other branch
    // must not cut off the path described by the witness.
    AutomatonBoolExpr negatedCondition =
        restrictToThread(
            new CheckPassesThroughNodes(
                adaptedNodesCondition, !pBranchToFollow ? nodesThenBranch : nodesElseBranch),
            threadId);
    AutomatonTransition avoidBranchTransition =
        new AutomatonTransition.Builder(negatedCondition, AutomatonInternalState.BOTTOM).build();

    newTransitions = Optional.of(ImmutableList.of(followBranchTransition, avoidBranchTransition));
    if (newTransitions.orElseThrow().isEmpty()) {
      logger.log(Level.INFO, "Could not handle branching waypoint, skipping it");
      return;
    }
    transitions.addAll(newTransitions.orElseThrow());
  }

  /**
   * Transform a function enter into automata transitions.
   *
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param followColumn the column at which the target is
   * @param threadId the thread that performs the call, if the witness names one
   * @param pPthreadFunctionEnterWaypoint the identifier that the created thread has in the witness
   * @param pDistanceToViolation the distance to the violation
   * @throws WitnessParseException if no call matches the location of the waypoint
   */
  void handleFunctionEnter(
      String nextStateId,
      Integer followLine,
      OptionalInt followColumn,
      OptionalInt threadId,
      Integer pPthreadFunctionEnterWaypoint,
      Integer pDistanceToViolation,
      ImmutableList.Builder<AutomatonTransition> transitions)
      throws WitnessParseException {
    // Find out the edge which corresponds to this statement, it can either be a CFunctionCallEdge
    // or a CStatementEdge
    ImmutableSet<CFAEdge> inputEdges =
        cfa.getAstCfaRelation().getEdgesOfCallsWithClosingParenthesisAt(followLine, followColumn);

    if (inputEdges.isEmpty()) {
      throw new WitnessParseException(
          "No CFAEdge could be matched for the function enter waypoint passing line "
              + followLine
              + " and column "
              + followColumn);
    }

    // If we are matching a `pthread_create` function call we need to handle this specially
    // to be able to correctly validate violation witnesses for concurrent programs,
    // since they need to have an action to set the thread id of the creating thread.
    // Note that the value of that variable only records how far the witness has progressed; the
    // identifiers that the thread check below compares against are derived from the order in which
    // threads are created, cf. ThreadingTransferRelation#strengthen.
    AutomatonBoolExpr expr =
        restrictToThread(
            new CheckPassesThroughNodes(
                transformedImmutableSetCopy(inputEdges, CFAEdge::getPredecessor),
                transformedImmutableSetCopy(inputEdges, CFAEdge::getSuccessor)),
            threadId);

    AutomatonTransition.Builder transitionBuilder =
        new AutomatonTransition.Builder(expr, nextStateId);
    transitionBuilder.withActions(
        tracksThreadIds
            ? ImmutableList.of(
                getThreadIdAssignment(pPthreadFunctionEnterWaypoint),
                distanceToViolationAction(pDistanceToViolation))
            : ImmutableList.of(distanceToViolationAction(pDistanceToViolation)));

    transitions.add(transitionBuilder.build());
  }

  /**
   * Transform a function return into automata transitions
   *
   * @param nextStateId the id of the next state in the automaton being constructed
   * @param followLine the line at which the target is
   * @param followColumn the column at which the target is
   * @param pDistanceToViolation the distance to the violation
   * @param constraint the constraint on the return value of the function. It can be null, which
   *     means that returning from the function is the relevant aspect
   * @param startLineToCFAEdge a mapping from the start line to the CFA edge
   * @throws InterruptedException if the function call is interrupted
   */
  void handleFunctionReturn(
      String nextStateId,
      Integer followLine,
      OptionalInt followColumn,
      OptionalInt threadId,
      Integer pDistanceToViolation,
      @Nullable String constraint,
      Multimap<Integer, CFAEdge> startLineToCFAEdge,
      ImmutableList.Builder<AutomatonTransition> transitions)
      throws InterruptedException, WitnessParseException {
    if (followColumn.isEmpty()) {
      followColumn = cfa.getAstCfaRelation().getColumnOfFirstCallInLine(followLine);
      if (followColumn.isEmpty()) {
        throw new WitnessParseException(
            "No function call for the function return waypoint in line " + followLine);
      }
    }

    AutomatonBoolExpr expr =
        restrictToThread(
            new And(
                new CheckCoversColumnAndLine(followColumn.orElseThrow(), followLine),
                // Edges which correspond to blocks in the code, like function declaration edges and
                // iteration statement edges may fulfill the condition, but are not always desired.
                // A call of a defined function returns via a function-return edge.
                new Or(new IsStatementEdge(), new CheckIsFunctionReturnEdge())),
            threadId);

    AutomatonTransition.Builder transitionBuilder =
        new AutomatonTransition.Builder(expr, nextStateId);
    transitionBuilder = distanceToViolation(transitionBuilder, pDistanceToViolation);

    // This is basically a special case of an assumption waypoint.
    for (AStatementEdge edge :
        FluentIterable.from(startLineToCFAEdge.get(followLine)).filter(AStatementEdge.class)) {
      // The syntax of the witness V2 describes that the return statement must point to the
      // closing bracket of the function whose return statement is being considered
      AStatement statement = edge.getStatement();
      FileLocation statementLocation = statement.getFileLocation();
      int columnOfClosingBracketInFunctionCall = statementLocation.getEndColumnInLine() - 1;
      if (columnOfClosingBracketInFunctionCall != followColumn.orElseThrow()
          || statement.getFileLocation().getEndingLineInOrigin() != followLine) {
        continue;
      }

      if (statement instanceof AFunctionCallAssignmentStatement functionCallStatement) {
        Set<String> constraints = new HashSet<>();
        if (constraint != null) {
          constraints.add(constraint);
        }

        Scope scope =
            switch (cfa.getLanguage()) {
              case C -> new CProgramScope(cfa, logger);
              default -> DummyScope.getInstance();
            };

        List<AExpression> expressions;
        try {
          expressions =
              CParserUtils.convertStatementsToAssumptions(
                  CParserUtils.parseStatements(
                      constraints,
                      Optional.ofNullable(
                          functionCallStatement
                              .getRightHandSide()
                              .getFunctionNameExpression()
                              .toString()),
                      cparser,
                      scope,
                      parserTools),
                  cfa.getMachineModel(),
                  logger);
        } catch (InvalidAutomatonException e) {
          logger.logDebugException(e, "Could not parse the constraint for the function return");
          continue;
        }
        transitionBuilder.withAssumptions(expressions);
        break;
      }
    }

    transitions.add(transitionBuilder.build());
  }

  // ===========================================================================
  // Segmentation and validity checks
  // ===========================================================================

  /**
   * Separate the entries into segments whose waypoints should be passed one after the other.
   *
   * <p>Witnesses that {@link #supportsMultipleTargetWaypoints() support multiple targets per
   * segment} may group several follow waypoints into a single segment, all others allow at most one
   * follow or cycle waypoint per segment.
   *
   * @param pViolationEntry the violation entry to segmentize
   * @return the segmentized entries
   */
  @Override
  ImmutableList<PartitionedWaypoints> segmentize(ViolationSequenceEntry pViolationEntry)
      throws InvalidYAMLWitnessException {
    if (supportsMultipleTargetWaypoints()) {
      return segmentizeAllowingMultipleFollows(pViolationEntry);
    }
    return super.segmentize(pViolationEntry);
  }

  private ImmutableList<PartitionedWaypoints> segmentizeAllowingMultipleFollows(
      ViolationSequenceEntry pViolationEntry) throws InvalidYAMLWitnessException {
    ImmutableList.Builder<PartitionedWaypoints> segments = new ImmutableList.Builder<>();

    for (SegmentRecord segmentRecord : pViolationEntry.getContent()) {
      boolean containsCycle = false;
      boolean containsFollowOrCycle = false;
      ImmutableList.Builder<WaypointRecord> avoids = new ImmutableList.Builder<>();
      ImmutableList.Builder<WaypointRecord> follows = new ImmutableList.Builder<>();
      for (WaypointRecord waypoint : segmentRecord.getSegment()) {
        if (waypoint.getAction().equals(WaypointAction.AVOID)) {
          avoids.add(waypoint);
        } else {
          if (containsCycle) {
            throw new InvalidYAMLWitnessException(
                "Witnesses in version 2.2 can contain at most one follow or cycle waypoint per"
                    + " segment!");
          }
          containsFollowOrCycle = true;
          if (waypoint.getAction().equals(WaypointAction.FOLLOW)) {
            follows.add(waypoint);
          } else if (waypoint.getAction().equals(WaypointAction.CYCLE)) {
            containsCycle = true;
            follows.add(waypoint);
          }
        }
      }
      if (!containsFollowOrCycle) {
        throw new InvalidYAMLWitnessException(
            "Every segment in witness version 2.1 must contain follow or cycle waypoint!");
      }
      segments.add(new PartitionedWaypoints(follows.build(), avoids.build()));
    }
    return segments.build();
  }

  @Override
  protected void checkTargetIsAtEnd(WaypointRecord pLatest, int pNumTargetWaypoints)
      throws InvalidYAMLWitnessException {
    if (!supportsMultipleTargetWaypoints()) {
      super.checkTargetIsAtEnd(pLatest, pNumTargetWaypoints);
      return;
    }

    // Witnesses supporting multiple targets per segment (data races) may contain up to two target
    // waypoints, which both have to be at the end of the witness.
    switch (pNumTargetWaypoints) {
      case 0 -> throw new InvalidYAMLWitnessException("No target waypoint in witness V2!");
      case 1, 2 -> {
        if (pLatest != null && !pLatest.getType().equals(WaypointType.TARGET)) {
          throw new InvalidYAMLWitnessException("Target waypoint is not at the end in witness V2!");
        }
      }
      default ->
          throw new InvalidYAMLWitnessException("More than one target waypoint in witness V2!");
    }
  }

  /**
   * Separate the entries into segments and check whether the witness is valid for its version.
   *
   * @param pEntries the entries to segmentize
   * @return the segmentized entries
   * @throws InvalidYAMLWitnessException if the YAML witness is not valid
   */
  private ImmutableList<PartitionedWaypoints> segmentizeAndCheck(List<AbstractEntry> pEntries)
      throws InvalidYAMLWitnessException {
    ViolationSequenceEntry violationEntry = getViolationSequence(pEntries);
    ImmutableList<PartitionedWaypoints> segmentizedEntries = segmentize(violationEntry);
    if (supportsCycleWaypoints()) {
      checkCycleOrTargetAtEnd(violationEntry);
    } else {
      checkTarget(violationEntry);
    }
    return segmentizedEntries;
  }

  ViolationSequenceEntry getViolationSequence(List<AbstractEntry> pEntries)
      throws InvalidYAMLWitnessException {
    if (pEntries.size() != 1) {
      throw new InvalidYAMLWitnessException(
          "A witness in YAML format can have only one violation sequence !");
    }
    return (ViolationSequenceEntry) pEntries.getFirst();
  }

  // ===========================================================================
  // Automaton construction
  // ===========================================================================

  void handleMultiTargetWaypoints(
      List<WaypointRecord> pWaypointRecords,
      String nextStateId,
      String currentStateId,
      Integer pDistanceToViolation,
      ImmutableList.Builder<AutomatonInternalState> automatonStates)
      throws WitnessParseException {
    // Formally there is no ordering between the waypoints at the same segment.
    // However, since CPAchecker is an interleaving based tool, all the interleavings
    // are explicitly set in the ARG. Therefore, we can just check the multi-follow
    // target waypoints, by first checking one, and then the other, so we need
    // to branch in the automaton for this.

    WaypointRecord firstWaypoint = pWaypointRecords.getFirst();
    WaypointRecord secondWaypoint = pWaypointRecords.get(1);

    ImmutableList.Builder<AutomatonTransition> currentStateTransitions =
        new ImmutableList.Builder<>();

    // First do waypoint1 then waypoint2
    followFirstWaypointWithSecondAsTarget(
        nextStateId,
        pDistanceToViolation,
        automatonStates,
        "SI1-" + nextStateId,
        firstWaypoint,
        secondWaypoint,
        currentStateTransitions);

    // then do waypoint2 then waypoint1
    followFirstWaypointWithSecondAsTarget(
        nextStateId,
        pDistanceToViolation,
        automatonStates,
        "SI2-" + nextStateId,
        secondWaypoint,
        firstWaypoint,
        currentStateTransitions);

    automatonStates.add(
        new AutomatonInternalState(
            currentStateId,
            currentStateTransitions.build(),
            /* pIsTarget= */ false,
            /* pAllTransitions= */ false,
            /* pIsCycleStart= */ false));
  }

  private void followFirstWaypointWithSecondAsTarget(
      String pNextStateId,
      Integer pDistanceToViolation,
      ImmutableList.Builder<AutomatonInternalState> automatonStates,
      String pIntermediateState,
      WaypointRecord firstWaypoint,
      WaypointRecord secondWaypoint,
      ImmutableList.Builder<AutomatonTransition> currentStateTransitions)
      throws WitnessParseException {

    // The two waypoints of a multi-follow segment are unordered, so there must be no preference
    // between the two.
    handleIntermediateTarget(
        pIntermediateState,
        firstWaypoint.getLocation().getLine(),
        firstWaypoint.getLocation().getColumn(),
        firstWaypoint.getThread(),
        pDistanceToViolation + 1,
        currentStateTransitions);

    handleTarget(
        pNextStateId,
        secondWaypoint.getLocation().getLine(),
        secondWaypoint.getLocation().getColumn(),
        secondWaypoint.getThread(),
        pDistanceToViolation,
        pIntermediateState,
        new ImmutableList.Builder<>(),
        automatonStates);
  }

  /** Whether any waypoint of the witness names the thread it belongs to. */
  private static boolean referencesThreads(List<PartitionedWaypoints> pSegments) {
    for (PartitionedWaypoints segment : pSegments) {
      if (FluentIterable.concat(
              segment.follow().orElse(ImmutableList.of()),
              Optionals.asSet(segment.cycle()),
              segment.avoids())
          .anyMatch(w -> w.getThread().isPresent())) {
        return true;
      }
    }
    return false;
  }

  // We call flow waypoint either cycle or follow waypoint as they ensure flow in the execution
  private static List<WaypointRecord> flowWaypoints(PartitionedWaypoints pSegment) {
    return pSegment.follow().isPresent()
        ? pSegment.follow().orElseThrow()
        : ImmutableList.of(pSegment.cycle().orElseThrow());
  }

  /**
   * An edge that passes a waypoint may end at the sequence point of the assumption waypoint of the
   * next segment. Then the next edge, e.g., a branch that the segment after it follows, comes after
   * that sequence point, so the assumption is passed on the same edge as the waypoint.
   *
   * @param pTransitions the transitions of the state of the current waypoint
   * @param pNextSegment the segment after the current waypoint
   * @param pNextStateId the state after the current waypoint
   * @param pStateAfterNextId the state after the waypoint of the next segment
   * @param pNextDistance the distance to the violation of the waypoint of the next segment
   * @return pTransitions, each transition to the next state preceded by one that passes both
   *     waypoints
   */
  private ImmutableList<AutomatonTransition> withNextAssumptionOnSameEdge(
      ImmutableList<AutomatonTransition> pTransitions,
      PartitionedWaypoints pNextSegment,
      String pNextStateId,
      String pStateAfterNextId,
      int pNextDistance)
      throws InterruptedException, WitnessParseException {
    List<WaypointRecord> nextFollows = flowWaypoints(pNextSegment);
    if (nextFollows.size() != 1
        || !nextFollows.getFirst().getType().equals(WaypointType.ASSUMPTION)) {
      return pTransitions;
    }
    WaypointRecord assumption = nextFollows.getFirst();
    AutomatonTransition assumptionTransition =
        createAssumptionTransition(
            pStateAfterNextId,
            statementStartingAt(
                assumption.getLocation().getLine(), assumption.getLocation().getColumn()),
            assumption.getLocation().getLine(),
            assumption.getThread(),
            assumption.getLocation().getFunction(),
            pNextDistance,
            assumption.getConstraint().getValue(),
            /* pMatchEnteringEdge= */ false);

    ImmutableList.Builder<AutomatonTransition> result = ImmutableList.builder();
    for (AutomatonTransition transition : pTransitions) {
      if (transition.getFollowStateName().equals(pNextStateId)) {
        result.add(AutomatonTransition.sequence(transition, assumptionTransition));
      }
      result.add(transition);
    }
    return result.build();
  }

  Automaton createViolationAutomatonFromEntries(List<AbstractEntry> pEntries)
      throws InterruptedException, InvalidYAMLWitnessException, WitnessParseException {
    List<PartitionedWaypoints> segments = segmentizeAndCheck(pEntries);
    // this needs to be called exactly WitnessAutomaton for the option
    // WitnessAutomaton.cpa.automaton.treatErrorsAsTargets to work
    final String automatonName = AutomatonGraphmlParser.WITNESS_AUTOMATON_NAME;

    int stateCounter = 0;
    final String initState = getStateName(stateCounter++);

    final ImmutableList.Builder<AutomatonInternalState> automatonStates =
        new ImmutableList.Builder<>();

    // Add the bottom state so that avoid waypoints, which enter it by name, can be resolved.
    automatonStates.add(AutomatonInternalState.BOTTOM);

    String currentStateId = initState;

    int distance = segments.size() - 1;
    Optional<String> cycleHeadName = Optional.empty();
    Integer pthreadFunctionEnterWaypoint = 1;

    ImmutableMap.Builder<String, AutomatonVariable> automatonVariablesBuilder =
        new ImmutableMap.Builder<>();
    automatonVariablesBuilder.put(
        AutomatonGraphmlParser.DISTANCE_TO_VIOLATION,
        AutomatonVariable.createAutomatonVariable(
            /* pType= */ "int",
            AutomatonGraphmlParser.DISTANCE_TO_VIOLATION,
            // negated, cf. distanceToViolationAction; the initial state is the farthest away
            Integer.toString(-segments.size())));

    // Declaring this variable is what tells the ThreadingCPA to keep track of the identifiers by
    // which the witness refers to threads, cf. ThreadingTransferRelation#strengthen. It has to be
    // decided for the witness as a whole, since a waypoint naming a thread may appear in any
    // segment, including the last one.
    tracksThreadIds = supportsThreadIdentifiers() && referencesThreads(segments);
    if (tracksThreadIds) {
      automatonVariablesBuilder.put(
          THREAD_ID_VAR_NAME,
          AutomatonVariable.createAutomatonVariable(
              "int",
              THREAD_ID_VAR_NAME,
              // The initial thread always gets the identifier `0`
              Integer.toString(0)));
    }

    for (int segmentIndex = 0; segmentIndex < segments.size(); segmentIndex++) {
      PartitionedWaypoints entry = segments.get(segmentIndex);
      ImmutableList.Builder<AutomatonTransition> transitions = new ImmutableList.Builder<>();
      List<WaypointRecord> followWaypoints = flowWaypoints(entry);
      String nextStateId = getStateName(stateCounter++);

      if (followWaypoints.size() > 1) {
        if (!FluentIterable.from(followWaypoints)
            .transform(WaypointRecord::getType)
            .allMatch(type -> type.equals(WaypointType.TARGET))) {
          throw new WitnessParseException(
              "Currently we cannot handle multiple non-target follow waypoints in the same"
                  + " segment.");
        }

        handleMultiTargetWaypoints(followWaypoints, "X", currentStateId, distance, automatonStates);

        currentStateId = "X";
        break;
      }

      WaypointRecord followWaypoint = Iterables.getOnlyElement(followWaypoints);
      pthreadFunctionEnterWaypoint =
          handleWaypoints(
              entry,
              followWaypoint,
              transitions,
              automatonStates,
              distance,
              pthreadFunctionEnterWaypoint,
              nextStateId,
              currentStateId);

      if (followWaypoint.getType().equals(WaypointType.TARGET)) {
        if (stateCounter != segments.size() + 1) {
          throw new WitnessParseException(
              "In the violation witness the target waypoint is not the last waypoint");
        }
        currentStateId = "X";
        break;
      }

      if (followWaypoint.getAction().equals(WaypointAction.CYCLE) && cycleHeadName.isEmpty()) {
        cycleHeadName = Optional.of(currentStateId);
      }

      ImmutableList<AutomatonTransition> stateTransitions = transitions.build();
      if (segmentIndex + 1 < segments.size()) {
        stateTransitions =
            withNextAssumptionOnSameEdge(
                stateTransitions,
                segments.get(segmentIndex + 1),
                nextStateId,
                getStateName(stateCounter),
                distance - 1);
      }

      automatonStates.add(
          new AutomatonInternalState(
              currentStateId,
              stateTransitions,
              /* pIsTarget= */ false,
              /* pAllTransitions= */ false,
              /* pIsCycleStart= */ currentStateId.equals(
                  cycleHeadName.isPresent() ? cycleHeadName.orElseThrow() : "")));

      distance--;
      currentStateId = nextStateId;
    }

    // If there is no cycle in the witness, it is a reachability witness
    if (cycleHeadName.isEmpty()) {
      // add last state and stutter in it:
      automatonStates.add(
          new AutomatonInternalState(
              currentStateId,
              ImmutableList.of(
                  new AutomatonGraphmlParser.TargetInformationCopyingAutomatonTransition(
                      new AutomatonTransition.Builder(AutomatonBoolExpr.TRUE, currentStateId)
                          .withAssertion(createViolationAssertion()))),
              /* pIsTarget= */ false,
              /* pAllTransitions= */ false,
              /* pIsCycleStart= */ false));
    } else {
      // add last state and a transition to enclose the cycle
      automatonStates.add(
          new AutomatonInternalState(
              currentStateId,
              ImmutableList.of(
                  new AutomatonTransition.Builder(
                          AutomatonBoolExpr.TRUE, cycleHeadName.orElseThrow())
                      .build()),
              /* pIsTarget= */ false,
              /* pAllTransitions= */ false,
              /* pIsCycleStart= */ false));
    }

    Automaton automaton;
    try {
      automaton =
          new Automaton(
              automatonName,
              automatonVariablesBuilder.buildKeepingLast(),
              automatonStates.build(),
              initState);
    } catch (InvalidAutomatonException e) {
      throw new WitnessParseException(
          "The witness automaton generated from the provided Witness V2 is invalid!", e);
    }

    automaton =
        getInvariantsSpecAutomaton().build(automaton, config, logger, shutdownNotifier, cfa);

    dumpAutomatonIfRequested(automaton);

    return automaton;
  }

  Integer handleWaypoints(
      PartitionedWaypoints pEntry,
      WaypointRecord follow,
      ImmutableList.Builder<AutomatonTransition> transitions,
      ImmutableList.Builder<AutomatonInternalState> automatonStates,
      int distance,
      Integer pPthreadFunctionEnterWaypoint,
      String nextStateId,
      String currentStateId)
      throws InterruptedException, WitnessParseException {
    // TODO: It may be worthwhile to refactor this into the CFA
    ImmutableListMultimap<Integer, @NonNull CFAEdge> startLineToCFAEdge =
        FluentIterable.from(cfa.edges())
            .index(edge -> edge.getFileLocation().getStartingLineInOrigin());

    Integer followLine = follow.getLocation().getLine();
    OptionalInt followColumn = follow.getLocation().getColumn();

    for (WaypointRecord avoid : pEntry.avoids()) {
      // Handle all avoid waypoints. They can be handled similarly to follow waypoints, but
      // instead of going to the next state, they go to the bottom state.
      switch (avoid.getType()) {
        case WaypointType.ASSUMPTION ->
            handleAssumption(
                AutomatonInternalState.BOTTOM.getName(),
                statementStartingAt(avoid.getLocation().getLine(), avoid.getLocation().getColumn()),
                avoid.getLocation().getLine(),
                avoid.getThread(),
                avoid.getLocation().getFunction(),
                distance,
                avoid.getConstraint().getValue(),
                transitions);
        case WaypointType.BRANCHING ->
            handleFollowWaypointAtStatement(
                cfa.getAstCfaRelation(),
                currentStateId,
                avoid.getLocation().getColumn(),
                avoid.getLocation().getLine(),
                avoid.getThread(),
                distance,
                // We negate to remain in the same state, the actual branch we want to avoid lands
                // in the bottom state automatically due to how we handle branching waypoints
                !Boolean.parseBoolean(avoid.getConstraint().getValue()),
                transitions);
        case WaypointType.FUNCTION_RETURN -> {
          handleFunctionReturn(
              currentStateId,
              avoid.getLocation().getLine(),
              avoid.getLocation().getColumn(),
              avoid.getThread(),
              distance,
              "!(" + avoid.getConstraint().getValue() + ")",
              startLineToCFAEdge,
              transitions);
        }
        case FUNCTION_ENTER ->
            // A thread creation that has to be avoided never happens on the path described by the
            // witness, so it neither advances the automaton nor hands out an identifier for a
            // thread. The counter is therefore deliberately left untouched.
            handleFunctionEnter(
                AutomatonInternalState.BOTTOM.getName(),
                avoid.getLocation().getLine(),
                avoid.getLocation().getColumn(),
                avoid.getThread(),
                pPthreadFunctionEnterWaypoint,
                distance,
                transitions);
        case TARGET ->
            throw new WitnessParseException("Avoid waypoints of type target are invalid.");
      }
    }

    switch (follow.getType()) {
      case WaypointType.TARGET ->
          handleTarget(
              "X",
              followLine,
              followColumn,
              follow.getThread(),
              distance,
              currentStateId,
              transitions,
              automatonStates);
      case WaypointType.ASSUMPTION ->
          handleAssumption(
              nextStateId,
              statementStartingAt(followLine, followColumn),
              followLine,
              follow.getThread(),
              follow.getLocation().getFunction(),
              distance,
              follow.getConstraint().getValue(),
              transitions);
      case WaypointType.BRANCHING ->
          handleFollowWaypointAtStatement(
              cfa.getAstCfaRelation(),
              nextStateId,
              followColumn,
              followLine,
              follow.getThread(),
              distance,
              Boolean.parseBoolean(follow.getConstraint().getValue()),
              transitions);
      case FUNCTION_ENTER -> {
        handleFunctionEnter(
            nextStateId,
            followLine,
            followColumn,
            follow.getThread(),
            pPthreadFunctionEnterWaypoint,
            distance,
            transitions);
        // The thread created here is the next one the witness refers to.
        pPthreadFunctionEnterWaypoint++;
      }
      case WaypointType.FUNCTION_RETURN ->
          handleFunctionReturn(
              nextStateId,
              followLine,
              followColumn,
              follow.getThread(),
              distance,
              follow.getConstraint().getValue(),
              startLineToCFAEdge,
              transitions);
    }
    return pPthreadFunctionEnterWaypoint;
  }
}
