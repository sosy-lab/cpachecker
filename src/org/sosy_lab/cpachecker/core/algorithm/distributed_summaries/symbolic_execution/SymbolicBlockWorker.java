// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import static com.google.common.base.Preconditions.checkState;

import com.google.common.collect.FluentIterable;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import org.jspecify.annotations.Nullable;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.Algorithm.AlgorithmStatus;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.ContentBuilder;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssExceptionMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessageFactory;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssPostConditionMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssResultMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssViolationConditionMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssWitnessMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockAnalysis.AnalysisResult;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockAnalysis.BlockEncoding;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockAnalysis.SafeAnalysisResult;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockAnalysis.UnsafeAnalysisResult;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockExecutionStatistics.AlarmSite;
import org.sosy_lab.cpachecker.cpa.predicate.PredicateAbstractState;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * The symbolic execution of one block.
 *
 * <p>Symbolic execution runs in both directions at once. Forward, it starts at the root block with
 * all states and propagates the strongest postcondition of each block to its successors. Backward,
 * it starts at every block that contains a target location and propagates the existential preimage
 * of each block to its predecessors. A block stores every condition it receives, and both
 * directions meet in the block where a precondition and a violation condition intersect, which
 * proves the program unsafe. All conditions are exact, so this is never a false alarm. If no work
 * is left, every block has seen all states it can reach without a violation, which proves the
 * program safe.
 *
 * <p>A block reacts only to the states of a condition that its stored conditions do not contain
 * yet, and it propagates only these new states. A violation condition only travels on while its
 * block has not received a precondition yet; once it has, the forward direction has reached the
 * block and checks every later precondition against all stored violation conditions. A block that
 * keeps a violation condition with a non-empty preimage to itself this way blocks the backward
 * proof, see {@link #blocksBackwardProof}. With {@link
 * SymbolicBlockExecutionOptions#alwaysPropagateViolationConditions()}, a block with a precondition
 * builds the preimage as if its precondition were {@code true} and sends it on anyway, so nothing
 * is withheld; the violation is then found by checking the precondition against that preimage,
 * which describes the same states.
 *
 * <p>The conditions of a worker are also kept as the SMT-LIB strings they arrived in, so any thread
 * can analyze the block with its own {@link SymbolicBlockAnalysis}. The formulas in the context of
 * the last analysis are cached, and are only parsed (and the block encoded) again when another
 * analysis, e.g., another thread, takes over, see {@link #moveTo}. A worker is not thread-safe, but
 * it may move between threads as long as accesses are ordered.
 */
public final class SymbolicBlockWorker {

  static final String FORMULA_KEY = "formula";

  private final BlockNode blockNode;
  private final ImmutableSet<CFANode> targets;
  private final ImmutableSet<String> postconditionReceivers;

  /** See {@link SymbolicBlockExecutionOptions#subtractKnownStates()}. */
  private final boolean subtractKnownStates;

  /** See {@link SymbolicBlockExecutionOptions#batchConditions()}. */
  private final boolean batchConditions;

  /** See {@link SymbolicBlockExecutionOptions#alwaysPropagateViolationConditions()}. */
  private final boolean alwaysPropagateViolationConditions;

  /** See {@link SymbolicBlockExecutionOptions#checkCoverage()}. */
  private final boolean checkCoverage;

  /**
   * Whether the two directions may meet in this block, see {@link
   * SymbolicBlockExecutionOptions#earlyMeeting()}. They always may in the root block, where
   * distributed summary synthesis reports a violation condition that reaches the program entry.
   */
  private final boolean meetsEarly;

  private final DssMessageFactory dssMessageFactory;
  private final SymbolicBlockExecutionStatistics statistics;
  private final CoverageCache coverageCache;
  private final LogManager logger;

  private boolean initialized;

  /** The SSA indices of the block formula at the block end. */
  private SSAMap exitSsa = SSAMap.emptySSAMap();

  /**
   * The states at the block entry from which a path reaches a target location inside the block, in
   * SMT-LIB, or null if there are none.
   */
  private @Nullable String targetCondition;

  private final List<String> preconditions = new ArrayList<>();
  private final List<String> violationConditions = new ArrayList<>();

  /**
   * How often this block still checks the coverage of a precondition, see {@link CoverageBudget}.
   */
  private final CoverageBudget preconditionCoverage;

  /** The same for the violation conditions, whose checks hardly ever succeed. */
  private final CoverageBudget violationConditionCoverage;

  private boolean shutdown;

  /**
   * Whether the block kept a violation condition to itself whose preimage is not empty, see {@link
   * #blocksBackwardProof}.
   */
  private boolean withholdsViolationCondition;

  private @Nullable FormulasInContext formulas;

  /** The formulas of the worker parsed into the solver context of one analysis. */
  private static final class FormulasInContext {
    private final SymbolicBlockAnalysis analysis;
    private final BooleanFormula blockFormula;
    private final @Nullable BooleanFormula targetCondition;
    private final List<BooleanFormula> preconditions = new ArrayList<>();
    private final List<BooleanFormula> preconditionsForCoverage = new ArrayList<>();
    private final List<BooleanFormula> violationConditionsForCoverage = new ArrayList<>();
    private final List<BooleanFormula> violationConditionsAtExit = new ArrayList<>();

    private FormulasInContext(
        SymbolicBlockAnalysis pAnalysis,
        BooleanFormula pBlockFormula,
        @Nullable BooleanFormula pTargetCondition) {
      analysis = pAnalysis;
      blockFormula = pBlockFormula;
      targetCondition = pTargetCondition;
    }
  }

  /**
   * Creates the worker of a block.
   *
   * @param pBlockNode the block
   * @param pTargets all target locations of the program; the block finds the ones it reaches
   * @param pPostconditionReceivers the successors of the block that can reach a target, the only
   *     ones its postconditions matter for
   * @param pOptions the options of the analysis, of which the worker uses those that decide how it
   *     treats the conditions it receives
   * @param pCoverageCache the coverage checks of all blocks, which the blocks that share an entry
   *     or an exit repeat
   */
  SymbolicBlockWorker(
      BlockNode pBlockNode,
      ImmutableSet<CFANode> pTargets,
      ImmutableSet<String> pPostconditionReceivers,
      SymbolicBlockExecutionOptions pOptions,
      DssMessageFactory pMessageFactory,
      SymbolicBlockExecutionStatistics pStatistics,
      CoverageCache pCoverageCache,
      LogManager pLogger) {
    blockNode = pBlockNode;
    targets = pTargets;
    postconditionReceivers = pPostconditionReceivers;
    dssMessageFactory = pMessageFactory;
    statistics = pStatistics;
    coverageCache = pCoverageCache;
    logger = pLogger;
    subtractKnownStates = pOptions.subtractKnownStates();
    batchConditions = pOptions.batchConditions();
    alwaysPropagateViolationConditions = pOptions.alwaysPropagateViolationConditions();
    checkCoverage = pOptions.checkCoverage();
    meetsEarly = pOptions.earlyMeeting() || pBlockNode.isRoot();
    preconditionCoverage = new CoverageBudget(pOptions.longestForwardCoveragePause());
    violationConditionCoverage = new CoverageBudget(pOptions.longestBackwardCoveragePause());
  }

  String getBlockId() {
    return blockNode.getId();
  }

  /** The blocks that receive the postconditions of this block. */
  ImmutableSet<String> postconditionReceivers() {
    return postconditionReceivers;
  }

  /** The blocks that receive the violation conditions of this block. */
  ImmutableSet<String> violationConditionReceivers() {
    return blockNode.getPredecessorIds();
  }

  /** Whether a result or an exception arrived, after which the worker is not needed anymore. */
  boolean shutdownRequested() {
    return shutdown;
  }

  /**
   * Whether this block keeps violation conditions that a later precondition could still meet: it
   * received a violation condition after its first precondition, so it did not send its preimage to
   * its predecessors, and the preimage is not empty, i.e., the block would have sent it without a
   * precondition. With {@link SymbolicBlockExecutionOptions#alwaysPropagateViolationConditions()},
   * every such preimage is sent, so no block ever withholds one. Then the violation conditions of
   * the predecessors miss states from which a target location is reachable, see {@link
   * ProofTracker}. The precondition of the root contains all states already, so the root has
   * checked its violation conditions against everything that can arrive.
   */
  boolean blocksBackwardProof() {
    return !blockNode.isRoot() && withholdsViolationCondition;
  }

  /**
   * Whether the block sends conditions as soon as it is initialized. Only the root block and the
   * blocks that contain a target location do: the root starts the forward direction with the states
   * at the program entry, and a block with a target location starts the backward direction with the
   * states from which it reaches that location. Every other block stays silent until a condition
   * reaches it, and only sends conditions of the kind it received, so it need not be initialized
   * before its first condition arrives, and never at all if none ever does.
   *
   * <p>The test is syntactic, and therefore an over-approximation of the blocks that really send
   * something: whether a path of the block reaches the target location it contains needs the block
   * formula and a solver, which {@link #initialize} finds out. Initializing such a block for
   * nothing is harmless, while leaving out a block that would have sent a condition would lose the
   * states it describes.
   */
  boolean sendsInitialConditions() {
    return blockNode.isRoot() || containsTargetLocation();
  }

  /** Whether a target location lies behind one of the edges of the block. */
  boolean containsTargetLocation() {
    return FluentIterable.from(blockNode.getEdges())
        .transform(CFAEdge::getSuccessor)
        .anyMatch(targets::contains);
  }

  /** The block of this worker, which the scheduler reads to find its place in the block graph. */
  BlockNode getBlockNode() {
    return blockNode;
  }

  /**
   * Computes the block formula and starts the symbolic execution: the root block analyzes the
   * precondition that contains all states, and a block with a reachable target location sends the
   * states that reach it to its predecessors.
   *
   * <p>The block formula needs a solver, which only exists in the thread that analyzes the block,
   * so it is computed here and not in the constructor. Encoding a block is expensive, so a block
   * that {@link #sendsInitialConditions() has nothing to send} is initialized only once a condition
   * reaches it.
   */
  ImmutableList<DssMessage> initialize(SymbolicBlockAnalysis pAnalysis)
      throws CPAException, InterruptedException, SolverException {
    checkState(!initialized, "Block %s is already initialized", blockNode.getId());
    computeBlockFormula(pAnalysis);
    initialized = true;
    statistics.initializedBlocks.increment();
    if (blockNode.isRoot()) {
      // The program starts in every state at the entry of the root block.
      BooleanFormula initialStates = pAnalysis.initialStates();
      return analyzeNewPreconditions(
          pAnalysis, ImmutableList.of(pAnalysis.serialize(initialStates)));
    }
    if (targetCondition != null) {
      logger.log(Level.FINE, "Block", blockNode.getId(), "contains a reachable target location");
      statistics.violationConditionsSent.increment();
      return ImmutableList.of(violationConditionMessage(targetCondition));
    }
    return ImmutableList.of();
  }

  /**
   * Computes the block formula, i.e., the transition from the block entry to the block end ({@code
   * false} if no path reaches the block end), and the states at the block entry from which a path
   * reaches a target location inside the block.
   */
  private void computeBlockFormula(SymbolicBlockAnalysis pAnalysis)
      throws CPAException, InterruptedException, SolverException {
    BlockEncoding encoding = pAnalysis.encode(blockNode, targets);
    BooleanFormula transition = pAnalysis.makeFalse();
    if (encoding.transition().isPresent()) {
      PathFormula pathFormula = encoding.transition().orElseThrow();
      transition = pathFormula.getFormula();
      exitSsa = pathFormula.getSsa();
    }
    BooleanFormula reachesTarget = null;
    if (encoding.pathsToTarget().isPresent()) {
      BooleanFormula condition = pAnalysis.entryCondition(encoding.pathsToTarget().orElseThrow());
      if (pAnalysis.isSatisfiable(condition)) {
        reachesTarget = condition;
        targetCondition = pAnalysis.serialize(condition);
      }
    }
    formulas = new FormulasInContext(pAnalysis, transition, reachesTarget);
    logger.log(Level.FINEST, "Block", blockNode);
    logger.log(Level.FINEST, "Block", blockNode.getId(), "has the transition", transition);
    logger.log(Level.FINEST, "Block", blockNode.getId(), "reaches a target from", reachesTarget);
  }

  public ImmutableList<DssMessage> processMessage(
      SymbolicBlockAnalysis pAnalysis, DssMessage pMessage)
      throws SolverException, InterruptedException {
    return processMessages(pAnalysis, ImmutableList.of(pMessage));
  }

  /**
   * Analyzes the messages that wait for the block, in the order in which they arrived.
   *
   * <p>With {@link SymbolicBlockExecutionOptions#batchConditions()}, conditions of the same kind
   * that follow each other are analyzed as one: the states of several preconditions are the states
   * of their disjunction, and so are the states of several violation conditions, so one analysis of
   * the block answers for all of them instead of one each, and the block sends one condition on
   * instead of one per message, which saves its successors the same work again. Conditions of
   * different kinds are never merged, so the block still alternates between the directions as the
   * messages arrived, and a batch that finds a violation ends the analysis as a single message
   * would.
   *
   * <p>Only the analysis is shared. Every condition still gets its own coverage check, because a
   * disjunction is only covered if all of its conditions are: checking the batch at once would lose
   * the conditions that the block already knows, and the check of a disjunction is also the harder
   * query. The analysis then runs on the conditions that the checks left over.
   */
  public ImmutableList<DssMessage> processMessages(
      SymbolicBlockAnalysis pAnalysis, List<DssMessage> pMessages)
      throws SolverException, InterruptedException {
    checkState(initialized, "Block %s must be initialized first", blockNode.getId());
    ensureParsedFor(pAnalysis);
    ImmutableList.Builder<DssMessage> produced = ImmutableList.builder();
    int index = 0;
    while (index < pMessages.size()) {
      DssMessage message = pMessages.get(index);
      ImmutableList<String> batch;
      ImmutableList<DssMessage> answer;
      switch (message) {
        case DssPostConditionMessage precondition -> {
          batch = batchFrom(pMessages, index, DssPostConditionMessage.class);
          answer = analyzeNewPreconditions(pAnalysis, batch);
        }
        case DssViolationConditionMessage violation -> {
          batch = batchFrom(pMessages, index, DssViolationConditionMessage.class);
          answer = analyzeNewViolationConditions(pAnalysis, batch);
        }
        case DssExceptionMessage exception -> {
          return produced.addAll(stop()).build();
        }
        case DssResultMessage result -> {
          return produced.addAll(stop()).build();
        }
        case DssWitnessMessage witness -> {
          return produced.addAll(stop()).build();
        }
      }
      produced.addAll(answer);
      if (answer.stream().anyMatch(DssResultMessage.class::isInstance)) {
        // the verdict is known, so the remaining messages do not matter anymore
        break;
      }
      index += batch.size();
    }
    return produced.build();
  }

  /**
   * The conditions of the messages from {@code pFrom} on that are all of the given kind, i.e., the
   * longest batch that {@link #processMessages} can analyze at once.
   */
  private ImmutableList<String> batchFrom(
      List<DssMessage> pMessages, int pFrom, Class<? extends DssMessage> pKind) {
    if (!batchConditions) {
      return ImmutableList.of(formulaOf(pMessages.get(pFrom)));
    }
    ImmutableList.Builder<String> batch = ImmutableList.builder();
    for (int i = pFrom; i < pMessages.size() && pKind.isInstance(pMessages.get(i)); i++) {
      batch.add(formulaOf(pMessages.get(i)));
    }
    return batch.build();
  }

  /**
   * Whether the new condition adds states to the known ones, taken from {@link CoverageCache} if a
   * block asked the same question before, and answered with "it does" without a check if the block
   * ran out of budget for checks that keep failing, see {@link CoverageBudget}.
   *
   * @param pConditionsInSmtLib the new conditions as they arrived, whose disjunction is {@code
   *     pCondition}
   * @param pKnownInSmtLib the known conditions as they arrived, in the order in which {@link
   *     #moveTo} parses them, i.e., the order of {@code pKnown}
   */
  private boolean isCovered(
      SymbolicBlockAnalysis pAnalysis,
      CoverageBudget pBudget,
      List<String> pConditionsInSmtLib,
      List<String> pKnownInSmtLib,
      BooleanFormula pCondition,
      List<BooleanFormula> pKnown)
      throws SolverException, InterruptedException {
    if (!checkCoverage) {
      // only a condition without states is covered, namely by nothing
      return coverageCache.answer(
          CoverageCache.keyOf(pConditionsInSmtLib, ImmutableList.of()),
          true,
          () -> pAnalysis.isCovered(pCondition, ImmutableList.of()));
    }
    boolean allowed = pBudget.allowsCheck();
    boolean covered =
        coverageCache.answer(
            CoverageCache.keyOf(pConditionsInSmtLib, pKnownInSmtLib),
            allowed,
            () -> pAnalysis.isCovered(pCondition, pKnown));
    if (allowed) {
      pBudget.record(covered);
    }
    return covered;
  }

  private ImmutableList<DssMessage> stop() {
    shutdown = true;
    return ImmutableList.of();
  }

  /**
   * @param pConditionsInSmtLib the new preconditions as they arrived, which the worker stores
   *     instead of serializing the parsed formulas again
   */
  private ImmutableList<DssMessage> analyzeNewPreconditions(
      SymbolicBlockAnalysis pAnalysis, ImmutableList<String> pConditionsInSmtLib)
      throws SolverException, InterruptedException {
    FormulasInContext context = ensureParsedFor(pAnalysis);
    statistics.preconditionsReceived.add(pConditionsInSmtLib.size());
    ImmutableList<BooleanFormula> known = ImmutableList.copyOf(context.preconditions);
    List<BooleanFormula> added = new ArrayList<>();
    for (String conditionInSmtLib : pConditionsInSmtLib) {
      BooleanFormula condition = pAnalysis.deserialize(conditionInSmtLib);
      // The unsatisfiability check of the new entry states, with the private variables of the
      // stored preconditions quantified, see SymbolicBlockAnalysis#closeForCoverage
      if (isCovered(
          pAnalysis,
          preconditionCoverage,
          ImmutableList.of(conditionInSmtLib),
          preconditions,
          condition,
          context.preconditionsForCoverage)) {
        // no new states
        statistics.preconditionsCovered.increment();
        continue;
      }
      preconditions.add(conditionInSmtLib);
      context.preconditions.add(condition);
      context.preconditionsForCoverage.add(pAnalysis.closeForCoverage(condition));
      added.add(condition);
    }
    if (added.isEmpty()) {
      return ImmutableList.of();
    }
    BooleanFormula newCondition = pAnalysis.or(added);
    BooleanFormula newEntryStates =
        subtractKnownStates
            ? pAnalysis.and(newCondition, pAnalysis.not(pAnalysis.or(known)))
            : newCondition;
    if (context.targetCondition != null
        && pAnalysis.isSatisfiable(newEntryStates, context.targetCondition)) {
      // a target location inside the block is reachable
      return ImmutableList.of(violation(AlarmSite.TARGET));
    }
    AnalysisResult result =
        meetsEarly
            ? analyze(pAnalysis, newEntryStates, pAnalysis.or(context.violationConditionsAtExit))
            : new SafeAnalysisResult(
                pAnalysis.and(newEntryStates, ensureParsedFor(pAnalysis).blockFormula));
    return switch (result) {
      case SafeAnalysisResult safe -> {
        if (postconditionReceivers.isEmpty()) {
          // no successor would receive it
          yield ImmutableList.of();
        }
        statistics.postconditionsSent.increment();
        yield ImmutableList.of(
            dssMessageFactory.createDssPostConditionMessage(
                blockNode.getId(),
                AlgorithmStatus.SOUND_AND_PRECISE,
                content(pAnalysis.serialize(pAnalysis.postcondition(safe.getResult(), exitSsa)))));
      }
      case UnsafeAnalysisResult ignore -> ImmutableList.of(violation(AlarmSite.FORWARD_MEETING));
    };
  }

  private ImmutableList<DssMessage> analyzeNewViolationConditions(
      SymbolicBlockAnalysis pAnalysis, ImmutableList<String> pConditionsInSmtLib)
      throws SolverException, InterruptedException {
    FormulasInContext context = ensureParsedFor(pAnalysis);
    statistics.violationConditionsReceived.add(pConditionsInSmtLib.size());
    ImmutableList<BooleanFormula> known = ImmutableList.copyOf(context.violationConditionsAtExit);
    List<BooleanFormula> added = new ArrayList<>();
    for (String conditionInSmtLib : pConditionsInSmtLib) {
      BooleanFormula condition = pAnalysis.deserialize(conditionInSmtLib);
      // The unsatisfiability check of the new violating states, with the private variables of the
      // stored violation conditions quantified. analyze() would find these states safe.
      boolean noNewStates =
          isCovered(
              pAnalysis,
              violationConditionCoverage,
              ImmutableList.of(conditionInSmtLib),
              violationConditions,
              condition,
              context.violationConditionsForCoverage);
      violationConditions.add(conditionInSmtLib);
      context.violationConditionsForCoverage.add(pAnalysis.closeForCoverage(condition));
      context.violationConditionsAtExit.add(pAnalysis.atExit(condition, exitSsa));
      if (noNewStates) {
        statistics.violationConditionsCovered.increment();
        continue;
      }
      added.add(condition);
    }
    if (added.isEmpty()) {
      return ImmutableList.of();
    }
    BooleanFormula newCondition = pAnalysis.or(added);
    BooleanFormula newViolatingStates =
        subtractKnownStates
            ? pAnalysis.and(
                pAnalysis.atExit(newCondition, exitSsa), pAnalysis.not(pAnalysis.or(known)))
            : pAnalysis.atExit(newCondition, exitSsa);
    boolean isInitialized = !context.preconditions.isEmpty();
    // A block without a precondition sends the preimage of all entry states to its predecessors. A
    // block with one either keeps the condition to itself and only checks its preconditions against
    // it, or, with the option, sends the same preimage and checks its preconditions against that.
    boolean propagates = !isInitialized || alwaysPropagateViolationConditions || !meetsEarly;
    AnalysisResult result =
        analyze(
            pAnalysis,
            propagates ? pAnalysis.makeTrue() : pAnalysis.or(context.preconditions),
            newViolatingStates);
    return switch (result) {
      case SafeAnalysisResult ignore -> {
        if (!propagates
            && !withholdsViolationCondition
            && !analyze(pAnalysis, pAnalysis.makeTrue(), newViolatingStates).isSafe()) {
          // without a precondition, the block would send the preimage to its predecessors
          withholdsViolationCondition = true;
        }
        yield ImmutableList.of();
      }
      case UnsafeAnalysisResult unsafe -> {
        if (!propagates) {
          // was computed with concrete states
          yield ImmutableList.of(violation(AlarmSite.BACKWARD_MEETING));
        }
        BooleanFormula preimage = pAnalysis.preimage(unsafe.getResult());
        // The preimage is exactly the entry states that reach the violation condition, so meeting
        // it is the same check as the analysis with the preconditions as the precondition.
        if (meetsEarly
            && isInitialized
            && pAnalysis.isSatisfiable(pAnalysis.or(context.preconditions), preimage)) {
          yield ImmutableList.of(violation(AlarmSite.BACKWARD_MEETING));
        }
        statistics.violationConditionsSent.increment();
        yield ImmutableList.of(violationConditionMessage(pAnalysis.serialize(preimage)));
      }
    };
  }

  /**
   * Checks whether states of the precondition reach states of the violation condition at the block
   * end. The precondition is in interface form for the block entry, the violation condition already
   * talks about the block end, see {@link SymbolicBlockAnalysis#atExit}.
   *
   * @return the precondition and the block formula if the check fails, otherwise the block formula
   *     and the violation condition
   */
  private AnalysisResult analyze(
      SymbolicBlockAnalysis pAnalysis,
      BooleanFormula precondition,
      BooleanFormula violationCondition)
      throws SolverException, InterruptedException {
    BooleanFormula blockFormulaInContext = ensureParsedFor(pAnalysis).blockFormula;
    BooleanFormula formulaToCheck =
        pAnalysis.and(precondition, blockFormulaInContext, violationCondition);
    if (pAnalysis.isUnsat(formulaToCheck)) {
      return new SafeAnalysisResult(pAnalysis.and(precondition, blockFormulaInContext));
    }
    return new UnsafeAnalysisResult(pAnalysis.and(blockFormulaInContext, violationCondition));
  }

  /** The formulas of the worker in the context of the given analysis, see {@link #moveTo}. */
  private FormulasInContext ensureParsedFor(SymbolicBlockAnalysis pAnalysis) {
    FormulasInContext current = formulas;
    checkState(
        current != null && current.analysis == pAnalysis,
        "Block %s is not in the context of this analysis, see moveTo",
        blockNode.getId());
    return current;
  }

  /**
   * Brings the formulas of an initialized worker into the context of the given analysis, unless
   * they are there already. The block formula is encoded again, which is cheaper than keeping every
   * block formula in SMT-LIB for the rare case that another thread takes over the block. The
   * conditions are parsed from the SMT-LIB strings they arrived in.
   */
  void moveTo(SymbolicBlockAnalysis pAnalysis)
      throws CPAException, InterruptedException, SolverException {
    FormulasInContext current = formulas;
    if (!initialized || (current != null && current.analysis == pAnalysis)) {
      return;
    }
    statistics.contextSwitches.increment();
    BooleanFormula transition =
        pAnalysis
            .encode(blockNode, targets)
            .transition()
            .map(PathFormula::getFormula)
            .orElse(pAnalysis.makeFalse());
    FormulasInContext parsed =
        new FormulasInContext(
            pAnalysis,
            transition,
            targetCondition == null ? null : pAnalysis.deserialize(targetCondition));
    for (String precondition : preconditions) {
      BooleanFormula formula = pAnalysis.deserialize(precondition);
      parsed.preconditions.add(formula);
      parsed.preconditionsForCoverage.add(pAnalysis.closeForCoverage(formula));
    }
    for (String violationCondition : violationConditions) {
      BooleanFormula formula = pAnalysis.deserialize(violationCondition);
      parsed.violationConditionsForCoverage.add(pAnalysis.closeForCoverage(formula));
      parsed.violationConditionsAtExit.add(pAnalysis.atExit(formula, exitSsa));
    }
    formulas = parsed;
  }

  private DssMessage violationConditionMessage(String pFormula) {
    return dssMessageFactory.createViolationConditionMessage(
        blockNode.getId(), AlgorithmStatus.SOUND_AND_PRECISE, content(pFormula));
  }

  /**
   * The message that reports a violation, found at the given site. In the root block, every meeting
   * of the two directions counts as found at the root, where distributed summary synthesis finds
   * its violations, too.
   */
  private DssMessage violation(AlarmSite pSite) {
    logger.log(Level.FINE, "Block", blockNode.getId(), "found a violation");
    statistics.recordAlarmSite(
        blockNode.isRoot() && pSite != AlarmSite.TARGET ? AlarmSite.ROOT : pSite);
    return dssMessageFactory.createDssResultMessage(blockNode.getId(), Result.FALSE);
  }

  /**
   * The content of a condition message. The formula lies below the level of {@link
   * PredicateAbstractState}, where {@link DssMessage#getAbstractStateContent} looks for it.
   */
  private static ImmutableMap<String, String> content(String pFormula) {
    return ContentBuilder.builder()
        .pushLevel(PredicateAbstractState.class.getName())
        .put(FORMULA_KEY, pFormula)
        .build();
  }

  private static String formulaOf(DssMessage pMessage) {
    return pMessage.getAbstractStateContent(PredicateAbstractState.class).get(FORMULA_KEY);
  }

  @Override
  public String toString() {
    return "SymbolicBlockWorker{block=" + blockNode.getId() + "}";
  }
}
