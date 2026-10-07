// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.DssDecompositionOptions;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraph;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraphModification;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraphModification.Modification;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution.SymbolicBlockAnalysis.BlockEncoding;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap;
import org.sosy_lab.cpachecker.util.test.TestCfaUtils;
import org.sosy_lab.cpachecker.util.test.TestUtils;
import org.sosy_lab.java_smt.api.BooleanFormula;

/**
 * One test per formula step of symbolic block execution, each small enough to read on its own.
 *
 * <p>{@link SymbolicBlockExecutionTest} runs whole programs and only looks at the verdict. These
 * tests go one level down and state what each step means: what goes into it, what comes out, and
 * which property of the output makes the step correct. The conditions are written in SMT-LIB, the
 * same form in which blocks exchange them, so every input and every expected output can be read
 * directly.
 *
 * <p>A symbol of a condition that a block receives carries the interface index 1, e.g. {@code
 * |g@1|}, and stands for the value of the program variable at the boundary the condition describes.
 * A symbol whose name starts with {@code __sbe!} is a private variable: a value the condition needs
 * but does not constrain from the outside, read existentially.
 *
 * <p>The second half of the tests works on the blocks of {@link #PROGRAM}, decomposed exactly as
 * the algorithm decomposes a program. They pin what a block does with a condition it receives,
 * which is what the steps above are there for.
 */
public class SymbolicBlockFormulaStepsTest {

  /**
   * A program with a loop over the globals {@code g} and {@code n}, so that conditions can talk
   * about {@code |g@1|} and the decomposition has a block for the loop body.
   */
  private static final String PROGRAM =
      """
      extern int __VERIFIER_nondet_int(void);
      extern void reach_error(void);
      int g;
      int n;
      int main(void) {
        n = __VERIFIER_nondet_int();
        g = 0;
        while (g < n) {
          g = g + 2;
        }
        if (g == 7) {
          reach_error();
        }
        return 0;
      }
      """;

  /** The interface index that every program symbol of a condition carries. */
  private static final String G = "|g@1|";

  private static final String N = "|n@1|";

  /** The prefix of the name of a private variable, i.e., one that is read existentially. */
  private static final String PRIVATE = "__sbe!";

  private static Configuration configuration;

  /** The program after the decomposition instrumented it, i.e., the one the blocks live in. */
  private static CFA cfa;

  private static BlockGraph blockGraph;

  /** The locations at which the program violates the specification. */
  private static ImmutableSet<CFANode> targets;

  private SymbolicBlockAnalysis analysis;

  /**
   * Decomposes the program once: the block graph does not depend on a solver, while the analysis
   * owns one and is therefore created and closed per test.
   */
  @BeforeClass
  public static void decomposeProgram() throws Exception {
    configuration =
        TestUtils.configurationForTest()
            .loadFromFile("config/dss-symbolic-block-execution.properties")
            .setOption("analysis.machineModel", "Linux32")
            .setOption("specification", "config/specification/sv-comp-reachability.spc")
            // the options that SymbolicBlockExecution enforces, see its REQUIRED_OPTIONS
            .setOption("cpa.predicate.handlePointerAliasing", "true")
            .setOption("cpa.predicate.useArraysForHeap", "true")
            .setOption("cpa.predicate.useConstraintOptimization", "false")
            .setOption("cpa.predicate.deferUntypedAllocations", "false")
            .setOption("cpa.predicate.ignoreIrrelevantVariables", "false")
            .build();
    LogManager logger = LogManager.createTestLogManager();
    CFA initialCfa = TestCfaUtils.makeCfaFromString(PROGRAM);
    BlockGraph graph =
        new DssDecompositionOptions(configuration, initialCfa)
            .getConfiguredDecomposition()
            .decompose(initialCfa);
    Modification modification =
        BlockGraphModification.instrumentCFA(initialCfa, graph, configuration, logger);
    cfa = modification.cfa();
    blockGraph = modification.blockGraph();
    targets = errorLocations(cfa);
  }

  /** The successors of the calls of {@code reach_error}, i.e., the locations a block must reach. */
  private static ImmutableSet<CFANode> errorLocations(CFA pCfa) {
    ImmutableSet.Builder<CFANode> locations = ImmutableSet.builder();
    for (CFANode node : pCfa.nodes()) {
      for (int i = 0; i < node.getNumLeavingEdges(); i++) {
        CFAEdge edge = node.getLeavingEdge(i);
        if (edge.getRawStatement().equals("reach_error();")) {
          locations.add(edge.getSuccessor());
        }
      }
    }
    return locations.build();
  }

  @Before
  public void setUp() throws Exception {
    analysis =
        new SymbolicBlockAnalysis(
            configuration,
            LogManager.createTestLogManager(),
            ShutdownNotifier.createDummy(),
            cfa,
            new SymbolicBlockExecutionOptions(configuration),
            new SymbolicBlockExecutionStatistics(),
            new AtomicLong(),
            null);
  }

  @After
  public void tearDown() {
    if (analysis != null) {
      analysis.close();
    }
  }

  /** A formula over the given 32-bit symbols, written as the blocks exchange it. */
  private BooleanFormula formula(String pAssertion, String... pSymbols) {
    StringBuilder declarations = new StringBuilder();
    for (String symbol : pSymbols) {
      declarations.append("(declare-fun ").append(symbol).append(" () (_ BitVec 32))\n");
    }
    return analysis.deserialize(
        declarations.append("(assert ").append(pAssertion).append(")").toString());
  }

  /** A condition over the global {@code g}, written as the blocks exchange it. */
  private BooleanFormula condition(String pAssertion) {
    return formula(pAssertion, G);
  }

  /** A condition with one private variable, i.e. a value that is read existentially. */
  private BooleanFormula conditionWithPrivateVariable(String pPrivateName, String pAssertion) {
    return formula(pAssertion, G, "|" + pPrivateName + "|");
  }

  /** The free symbols of a formula, read from the form in which blocks exchange it. */
  private ImmutableSet<String> symbolsOf(BooleanFormula pFormula) {
    ImmutableSet.Builder<String> symbols = ImmutableSet.builder();
    for (String line : Splitter.on('\n').split(analysis.serialize(pFormula))) {
      if (line.startsWith("(declare-fun ")) {
        symbols.add(line.substring("(declare-fun ".length(), line.indexOf(" ()")).replace("|", ""));
      }
    }
    return symbols.build();
  }

  private ImmutableSet<String> privateVariablesOf(BooleanFormula pFormula) {
    return ImmutableSet.copyOf(
        symbolsOf(pFormula).stream().filter(symbol -> symbol.startsWith(PRIVATE)).toList());
  }

  private void assertImplies(BooleanFormula pStronger, BooleanFormula pWeaker) throws Exception {
    assertWithMessage(
            "expected\n  %s\nto imply\n  %s",
            analysis.serialize(pStronger), analysis.serialize(pWeaker))
        .that(analysis.isUnsat(analysis.and(pStronger, analysis.not(pWeaker))))
        .isTrue();
  }

  /**
   * Asserts that two conditions describe the same states, every private variable read
   * existentially. A projection may name its private variables as it likes, so only the states it
   * describes can be compared.
   */
  private void assertSameStates(BooleanFormula pOne, BooleanFormula pOther) throws Exception {
    assertImplies(pOne, analysis.closeForCoverage(pOther));
    assertImplies(pOther, analysis.closeForCoverage(pOne));
  }

  // ---------------------------------------------------------------------------------------------
  // The coverage check: does a condition add states to the ones a block already knows?
  // ---------------------------------------------------------------------------------------------

  @Test
  public void aConditionIsCoveredByItself() throws Exception {
    BooleanFormula gIsThree = condition("(= " + G + " (_ bv3 32))");
    assertThat(analysis.isCovered(gIsThree, ImmutableList.of(gIsThree))).isTrue();
  }

  @Test
  public void aStrongerConditionIsCoveredByAWeakerOne() throws Exception {
    // g = 3 describes fewer states than g < 10, so it adds nothing to it
    BooleanFormula gIsThree = condition("(= " + G + " (_ bv3 32))");
    BooleanFormula gBelowTen = condition("(bvslt " + G + " (_ bv10 32))");
    assertThat(analysis.isCovered(gIsThree, ImmutableList.of(gBelowTen))).isTrue();
  }

  @Test
  public void aConditionWithNewStatesIsNotCovered() throws Exception {
    BooleanFormula gIsTwenty = condition("(= " + G + " (_ bv20 32))");
    BooleanFormula gBelowTen = condition("(bvslt " + G + " (_ bv10 32))");
    assertThat(analysis.isCovered(gIsTwenty, ImmutableList.of(gBelowTen))).isFalse();
  }

  @Test
  public void severalKnownConditionsCoverTheirUnion() throws Exception {
    // the known conditions are read as a disjunction, so neither covers g <= 1 alone
    BooleanFormula gIsZeroOrOne =
        condition("(or (= " + G + " (_ bv0 32)) (= " + G + " (_ bv1 32)))");
    BooleanFormula gIsZero = condition("(= " + G + " (_ bv0 32))");
    BooleanFormula gIsOne = condition("(= " + G + " (_ bv1 32))");
    assertThat(analysis.isCovered(gIsZeroOrOne, ImmutableList.of(gIsZero))).isFalse();
    assertThat(analysis.isCovered(gIsZeroOrOne, ImmutableList.of(gIsZero, gIsOne))).isTrue();
  }

  @Test
  public void anUnsatisfiableConditionIsCoveredByNothing() throws Exception {
    // a condition without states adds none, so a block may drop it right away
    BooleanFormula noStates = condition("(and (= " + G + " (_ bv0 32)) (= " + G + " (_ bv1 32)))");
    assertThat(analysis.isCovered(noStates, ImmutableList.of())).isTrue();
  }

  // ---------------------------------------------------------------------------------------------
  // closeForCoverage: a private variable must be quantified before the condition is negated
  // ---------------------------------------------------------------------------------------------

  @Test
  public void aPrivateVariableIsQuantifiedBeforeAConditionIsUsedAsKnown() throws Exception {
    // "g is twice some value", i.e. g is even. The value itself is private.
    BooleanFormula gIsEven =
        conditionWithPrivateVariable(
            "__sbe!0#half", "(= " + G + " (bvmul (_ bv2 32) |__sbe!0#half|))");
    BooleanFormula gIsFour = condition("(= " + G + " (_ bv4 32))");

    // Without quantification the private variable is free, so "g = 2*half AND NOT g = 4" has a
    // model for almost every half, and the check would never succeed.
    assertThat(analysis.isCovered(gIsFour, ImmutableList.of(gIsEven))).isFalse();

    // closeForCoverage binds it, which is what makes the check mean "g = 4 is an even number".
    assertThat(analysis.isCovered(gIsFour, ImmutableList.of(analysis.closeForCoverage(gIsEven))))
        .isTrue();
  }

  @Test
  public void closingAConditionDoesNotChangeTheStatesItDescribes() throws Exception {
    BooleanFormula gIsEven =
        conditionWithPrivateVariable(
            "__sbe!0#half", "(= " + G + " (bvmul (_ bv2 32) |__sbe!0#half|))");
    // every state of the condition is still a state of the closed one
    assertImplies(gIsEven, analysis.closeForCoverage(gIsEven));
  }

  // ---------------------------------------------------------------------------------------------
  // The key of the coverage cache: two conditions over the same states ask the same question
  // ---------------------------------------------------------------------------------------------

  @Test
  public void theCoverageKeyIgnoresTheNumbersOfPrivateVariables() {
    // The same condition, derived twice, gets different private numbers from the shared counter.
    String derivedOnce = "(assert (= |g@1| (bvadd |__sbe!3#t| (_ bv1 32))))";
    String derivedAgain = "(assert (= |g@1| (bvadd |__sbe!17#t| (_ bv1 32))))";
    assertThat(CoverageCache.keyOf(ImmutableList.of(derivedOnce), ImmutableList.of()))
        .isEqualTo(CoverageCache.keyOf(ImmutableList.of(derivedAgain), ImmutableList.of()));
  }

  @Test
  public void theCoverageKeySeparatesTheNewConditionFromTheKnownOnes() {
    // asking "does A or B add states to K" is not asking "does A add states to B or K"
    String a = "(assert (= |g@1| (_ bv1 32)))";
    String b = "(assert (= |g@1| (_ bv2 32)))";
    String k = "(assert (= |g@1| (_ bv3 32)))";
    assertThat(CoverageCache.keyOf(ImmutableList.of(a, b), ImmutableList.of(k)))
        .isNotEqualTo(CoverageCache.keyOf(ImmutableList.of(a), ImmutableList.of(b, k)));
  }

  @Test
  public void theCoverageKeyTellsDifferentConditionsApart() {
    String gIsOne = "(assert (= |g@1| (_ bv1 32)))";
    String gIsTwo = "(assert (= |g@1| (_ bv2 32)))";
    assertThat(CoverageCache.keyOf(ImmutableList.of(gIsOne), ImmutableList.of()))
        .isNotEqualTo(CoverageCache.keyOf(ImmutableList.of(gIsTwo), ImmutableList.of()));
  }

  // ---------------------------------------------------------------------------------------------
  // Serializing a condition is how it travels between blocks
  // ---------------------------------------------------------------------------------------------

  @Test
  public void aConditionSurvivesBeingSentToAnotherBlock() throws Exception {
    BooleanFormula gIsThree = condition("(= " + G + " (_ bv3 32))");
    BooleanFormula received = analysis.deserialize(analysis.serialize(gIsThree));
    assertImplies(gIsThree, received);
    assertImplies(received, gIsThree);
  }

  @Test
  public void theInitialStatesOfTheProgramAreKnown() throws Exception {
    // without a memory model there is nothing to say about the program entry yet
    assertThat(analysis.isSatisfiable(analysis.initialStates())).isTrue();
  }

  // ---------------------------------------------------------------------------------------------
  // Bringing a formula into interface form: what a condition keeps and what it forgets
  //
  // A formula of a block talks about every value a variable takes inside the block, as |g@1|,
  // |g@2|, ... A condition only talks about the values at one boundary of the block, so every
  // other value is existentially quantified and has to go. preimage describes the entry of a
  // block, where every program symbol has the interface index 1.
  // ---------------------------------------------------------------------------------------------

  @Test
  public void theValueOfAnIntermediateStepDisappears() throws Exception {
    // g@2 is the value after one step inside the block; only g@1 is left at the entry
    BooleanFormula oneStep =
        formula(
            "(and (= |g@2| (bvadd " + G + " (_ bv1 32))) (bvsgt |g@2| (_ bv0 32)))", G, "|g@2|");
    BooleanFormula atEntry = analysis.preimage(oneStep);
    assertThat(symbolsOf(atEntry)).containsExactly("g@1");
    assertSameStates(atEntry, condition("(bvsgt (bvadd " + G + " (_ bv1 32)) (_ bv0 32))"));
  }

  @Test
  public void aValueAtTheBoundaryGetsTheInterfaceIndex() throws Exception {
    // at the exit of a block whose last value of g has index 2, that value is the |g@1| its
    // successors read
    SSAMap exit = SSAMap.emptySSAMap().builder().setIndex("g", CNumericTypes.INT, 2).build();
    BooleanFormula postcondition =
        analysis.postcondition(formula("(= |g@2| (_ bv5 32))", "|g@2|"), exit);
    assertThat(symbolsOf(postcondition)).containsExactly("g@1");
    assertSameStates(postcondition, condition("(= " + G + " (_ bv5 32))"));
  }

  @Test
  public void aValueThatNoRuleRemovesBecomesAPrivateVariable() throws Exception {
    // no rule solves the square for g@2, so the value stays, as a variable read existentially
    BooleanFormula squareAbove = formula("(bvsgt (bvmul |g@2| |g@2|) " + G + ")", G, "|g@2|");
    BooleanFormula atEntry = analysis.preimage(squareAbove);
    assertThat(symbolsOf(atEntry)).contains("g@1");
    assertThat(privateVariablesOf(atEntry)).hasSize(1);
    assertThat(symbolsOf(atEntry)).hasSize(2);
  }

  /**
   * Formulas whose every existential value is a nondeterministic one, so that a test can quantify
   * them, too: an intermediate value such as {@code |g@2|} is existential for the projection, but
   * nothing in the analysis quantifies it, so only one direction could be checked for it.
   */
  private ImmutableList<BooleanFormula> formulasOverNondeterministicValues() {
    String first = "|__VERIFIER_nondet_int!2@2|";
    String second = "|__VERIFIER_nondet_int!3@2|";
    return ImmutableList.of(
        // the one-point rule: the value is fixed, so g is fixed with it
        formula("(and (= " + first + " (_ bv4 32)) (= " + G + " " + first + "))", G, first),
        // an independent part: the value is only said to exist, which it does, so it may go
        formula("(and (= " + G + " (_ bv1 32)) (bvsgt " + first + " (_ bv0 32)))", G, first),
        // a disjunction whose disjuncts both survive, each with a part of its own
        formula(
            "(or (and (= "
                + G
                + " (_ bv1 32)) (bvsgt "
                + first
                + " (_ bv0 32))) (and (= "
                + G
                + " (_ bv2 32)) (bvsgt "
                + second
                + " (_ bv0 32))))",
            G,
            first,
            second),
        // a value no rule removes, because no rule solves a square for it
        formula("(bvsgt (bvmul " + first + " " + first + ") " + G + ")", G, first),
        // two values, one of which defines the other
        formula(
            "(and (= "
                + second
                + " (bvadd "
                + first
                + " (_ bv1 32))) (= "
                + G
                + " "
                + second
                + "))",
            G,
            first,
            second));
  }

  @Test
  public void aProjectionDescribesTheSameStates() throws Exception {
    // The invariant every change to the projection has to preserve: a projection forgets which
    // value an existential symbol had, and nothing else. It may neither lose a state of the
    // formula nor add one.
    for (BooleanFormula beforeProjection : formulasOverNondeterministicValues()) {
      assertSameStates(beforeProjection, analysis.preimage(beforeProjection));
    }
  }

  @Test
  public void aProjectionNeverLosesAStateOfAnIntermediateValue() throws Exception {
    // the same invariant for the values a block takes on the way, in the one direction that can be
    // checked for them: every state of the formula is still a state of the projection
    for (BooleanFormula beforeProjection :
        ImmutableList.of(
            formula(
                "(and (= |g@2| (bvadd " + G + " (_ bv1 32))) (bvsgt |g@2| (_ bv0 32)))",
                G,
                "|g@2|"),
            formula("(bvsgt (bvmul |g@2| |g@2|) " + G + ")", G, "|g@2|"),
            formula(
                "(or (= |g@2| " + G + ") (and (= |g@2| (_ bv1 32)) (bvsgt " + G + " |g@2|)))",
                G,
                "|g@2|"),
            formula(
                "(and (= |g@2| |__VERIFIER_nondet_int!2@2|) (= " + G + " (bvadd |g@2| |g@3|)))",
                G,
                "|g@2|",
                "|g@3|",
                "|__VERIFIER_nondet_int!2@2|"))) {
      assertImplies(
          beforeProjection, analysis.closeForCoverage(analysis.preimage(beforeProjection)));
    }
  }

  @Test
  public void aFormulaWithoutStatesKeepsNone() throws Exception {
    BooleanFormula noStates = formula("(and (= |g@2| (_ bv0 32)) (= |g@2| (_ bv1 32)))", "|g@2|");
    assertThat(analysis.isSatisfiable(analysis.preimage(noStates))).isFalse();
  }

  @Test
  public void aFormulaWithStatesKeepsSome() throws Exception {
    BooleanFormula someStates = formula("(= |g@2| (bvadd " + G + " (_ bv1 32)))", G, "|g@2|");
    assertThat(analysis.isSatisfiable(analysis.preimage(someStates))).isTrue();
  }

  // ---------------------------------------------------------------------------------------------
  // What a block does with a condition: the steps above on the blocks of PROGRAM
  //
  // The loop body is a block of its own: it reads |g@1| and |n@1| at its entry and leaves g at
  // index 2, i.e. the transition of the block is g@1 < n@1 AND g@2 = g@1 + 2.
  // ---------------------------------------------------------------------------------------------

  /** The block of the loop body, the only block that is its own predecessor. */
  private BlockNode loopBody() {
    for (BlockNode block : blockGraph.getNodes()) {
      if (block.getPredecessorIds().contains(block.getId())) {
        return block;
      }
    }
    throw new AssertionError("The decomposition has no block for the loop body");
  }

  /** The transition of the loop body, i.e. what one run of the body does. */
  private PathFormula loopBodyTransition() throws Exception {
    return analysis.encode(loopBody(), targets).transition().orElseThrow();
  }

  @Test
  public void aBlockRelatesTheValuesAtItsEntryToTheOnesAtItsExit() throws Exception {
    PathFormula transition = loopBodyTransition();
    // the body of the loop runs with g = 2 and n = 10, and leaves g = 4
    assertImplies(
        analysis.and(
            transition.getFormula(),
            formula("(and (= " + G + " (_ bv2 32)) (= " + N + " (_ bv10 32)))", G, N)),
        formula("(= |g@2| (_ bv4 32))", "|g@2|"));
    // with g = 20 and n = 10 the loop condition does not hold, so the body has no run at all
    assertThat(
            analysis.isSatisfiable(
                transition.getFormula(),
                formula("(and (= " + G + " (_ bv20 32)) (= " + N + " (_ bv10 32)))", G, N)))
        .isFalse();
  }

  @Test
  public void aPostconditionDescribesTheStatesTheSuccessorsOfABlockSee() throws Exception {
    PathFormula transition = loopBodyTransition();
    BooleanFormula precondition =
        formula("(and (= " + G + " (_ bv2 32)) (= " + N + " (_ bv10 32)))", G, N);
    BooleanFormula postcondition =
        analysis.postcondition(
            analysis.and(precondition, transition.getFormula()), transition.getSsa());
    // one run of the body later, g is 4; n did not change, and both are at the interface index
    assertSameStates(
        postcondition, formula("(and (= " + G + " (_ bv4 32)) (= " + N + " (_ bv10 32)))", G, N));
  }

  @Test
  public void aPreimageDescribesTheStatesFromWhichABlockReachesAViolation() throws Exception {
    PathFormula transition = loopBodyTransition();
    // the successor of the loop body reports that g = 7 at the exit of the body leads to a
    // violation, which the body first has to read as a statement about its own exit values
    BooleanFormula violation = condition("(= " + G + " (_ bv7 32))");
    BooleanFormula preimage =
        analysis.preimage(
            analysis.and(transition.getFormula(), analysis.atExit(violation, transition.getSsa())));
    // the body leaves g = 7 exactly when it starts with g = 5, and only while the loop runs
    assertSameStates(
        preimage, formula("(and (= " + G + " (_ bv5 32)) (bvslt " + G + " " + N + "))", G, N));
  }

  @Test
  public void anEntryConditionDescribesWhereABlockReachesItsTargetLocation() throws Exception {
    BlockNode withTarget = null;
    BlockEncoding encoding = null;
    for (BlockNode block : blockGraph.getNodes()) {
      BlockEncoding candidate = analysis.encode(block, targets);
      if (candidate.pathsToTarget().isPresent()) {
        withTarget = block;
        encoding = candidate;
      }
    }
    assertWithMessage("no block reaches a target location").that(withTarget).isNotNull();
    // the block behind the loop calls reach_error when the loop left g at 7
    assertSameStates(
        analysis.entryCondition(encoding.pathsToTarget().orElseThrow()),
        formula("(and (not (bvslt " + G + " " + N + ")) (= " + G + " (_ bv7 32)))", G, N));
  }

  @Test
  public void atExitRenamesOnlyTheProgramSymbolsOfTheBoundary() throws Exception {
    SSAMap exit = loopBodyTransition().getSsa();
    // at the exit of the loop body g has index 2 while n, which the body does not write, still has
    // index 1; a private variable is no program symbol and keeps its name
    BooleanFormula condition =
        formula("(and (= " + G + " |__sbe!0#x|) (= " + N + " (_ bv3 32)))", G, N, "|__sbe!0#x|");
    assertThat(symbolsOf(analysis.atExit(condition, exit)))
        .containsExactly("g@2", "n@1", "__sbe!0#x");
  }

  @Test
  public void atExitRenamesEachPathOfAViolationOnItsOwn() throws Exception {
    SSAMap exit = loopBodyTransition().getSsa();
    // a violation condition is a disjunction of the paths that reach the violation, and renaming
    // free symbols distributes over it
    BooleanFormula firstPath = condition("(= " + G + " (_ bv7 32))");
    BooleanFormula secondPath = condition("(bvsgt " + G + " (_ bv100 32))");
    assertThat(analysis.atExit(analysis.or(ImmutableList.of(firstPath, secondPath)), exit))
        .isEqualTo(
            analysis.or(
                ImmutableList.of(
                    analysis.atExit(firstPath, exit), analysis.atExit(secondPath, exit))));
  }
}
