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

import com.google.common.collect.ImmutableList;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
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
 */
public class SymbolicBlockFormulaStepsTest {

  /** A program with a global variable, so that conditions can talk about {@code |g@1|}. */
  private static final String PROGRAM =
      """
      extern int __VERIFIER_nondet_int(void);
      extern void reach_error(void);
      int g;
      int main(void) {
        g = __VERIFIER_nondet_int();
        if (g > 0) {
          g = g + 1;
        }
        if (g == 5) {
          reach_error();
        }
        return 0;
      }
      """;

  /** The interface index that every program symbol of a condition carries. */
  private static final String G = "|g@1|";

  private SymbolicBlockAnalysis analysis;

  @Before
  public void setUp() throws Exception {
    Configuration configuration =
        TestUtils.configurationForTest()
            .loadFromFile("config/dss-symbolic-block-execution.properties")
            .setOption("analysis.machineModel", "Linux32")
            .setOption("specification", "config/specification/sv-comp-reachability.spc")
            .build();
    CFA cfa = TestCfaUtils.makeCfaFromString(PROGRAM);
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

  /** A condition over the global {@code g}, written as the blocks exchange it. */
  private BooleanFormula condition(String pAssertion) {
    return analysis.deserialize(
        "(declare-fun " + G + " () (_ BitVec 32))\n(assert " + pAssertion + ")");
  }

  /** A condition with one private variable, i.e. a value that is read existentially. */
  private BooleanFormula conditionWithPrivateVariable(String pPrivateName, String pAssertion) {
    return analysis.deserialize(
        "(declare-fun "
            + G
            + " () (_ BitVec 32))\n(declare-fun |"
            + pPrivateName
            + "| () (_ BitVec 32))\n(assert "
            + pAssertion
            + ")");
  }

  private void assertImplies(BooleanFormula pStronger, BooleanFormula pWeaker) throws Exception {
    assertWithMessage(
            "expected\n  %s\nto imply\n  %s",
            analysis.serialize(pStronger), analysis.serialize(pWeaker))
        .that(analysis.isUnsat(analysis.and(pStronger, analysis.not(pWeaker))))
        .isTrue();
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
}
