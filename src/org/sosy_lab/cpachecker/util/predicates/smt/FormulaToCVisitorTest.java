// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.predicates.smt;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.TruthJUnit.assume;

import com.google.common.collect.ImmutableList;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.math.BigInteger;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.cpachecker.cfa.Language;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.core.AnalysisDirection;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormula;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManager;
import org.sosy_lab.cpachecker.util.predicates.pathformula.PathFormulaManagerImpl;
import org.sosy_lab.cpachecker.util.test.TestCfaUtils;
import org.sosy_lab.java_smt.SolverContextFactory.Solvers;
import org.sosy_lab.java_smt.api.BitvectorFormula;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.FormulaType;

/**
 * Tests for {@link FormulaToCVisitor}. Every test is a round trip C -> SMT -> C: the formula of a C
 * expression is converted back to a C expression, whose formula must be equivalent to the one we
 * started with. Comparing the formulas instead of the C expressions keeps the tests independent of
 * how the solvers restructure a formula. A round trip mirrors exporting an invariant of a witness
 * and validating it.
 */
@RunWith(Parameterized.class)
@SuppressFBWarnings("NP_NONNULL_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR")
public class FormulaToCVisitorTest extends SolverViewBasedTest0 {

  /** The variables that the C expressions of the tests may use. */
  private static final String DECLARATIONS =
      "int x; int y; unsigned int u; long long ll; signed char c; unsigned char uc; char ch;"
          + " __int128 w; unsigned __int128 uw; float f; float g; double d;";

  @Parameters(name = "{0} {1}")
  public static ImmutableList<Object[]> getAllSolversAndMachineModels() {
    ImmutableList.Builder<Object[]> parameters = ImmutableList.builder();
    for (Solvers solver : Solvers.values()) {
      for (MachineModel machineModel : MachineModel.values()) {
        parameters.add(new Object[] {solver, machineModel});
      }
    }
    return parameters.build();
  }

  @Parameter(0)
  public Solvers solverToUse;

  @Parameter(1)
  public MachineModel machineModel;

  private PathFormulaManager pfmgr;

  @Override
  protected Solvers solverToUse() {
    return solverToUse;
  }

  @Before
  public void createPathFormulaManager() throws Exception {
    pfmgr =
        new PathFormulaManagerImpl(
            mgrv,
            config,
            logger,
            ShutdownNotifier.createDummy(),
            machineModel,
            Optional.empty(),
            AnalysisDirection.FORWARD,
            Language.C);
  }

  /**
   * Asserts that converting the formula of the given C expression back to C preserves its meaning.
   */
  private void assertRoundTrip(String pExpression) throws Exception {
    assertTranslationPreservesMeaning(toFormula(pExpression));
  }

  /**
   * Asserts that the C expression of the given formula has the same meaning as the formula. The
   * formula may use the variables of {@link #DECLARATIONS} with the prefix {@code main::}.
   */
  private void assertTranslationPreservesMeaning(BooleanFormula pFormula) throws Exception {
    assertThatFormula(toFormula(toCExpression(pFormula))).isEquivalentTo(pFormula);
  }

  /** Returns the variable of {@link #DECLARATIONS} with the given name and bit-width. */
  private BitvectorFormula variable(String pName, int pBitWidth) {
    return mgrv.getBitvectorFormulaManager().makeVariable(pBitWidth, "main::" + pName);
  }

  /** Returns the formula of the given C expression, with the variables not instantiated. */
  private BooleanFormula toFormula(String pExpression) throws Exception {
    PathFormula formula =
        TestCfaUtils.toFormula(
            DECLARATIONS,
            pExpression,
            pfmgr,
            Map.entry("analysis.machineModel", machineModel.name()));
    return mgrv.uninstantiate(formula.getFormula());
  }

  /** Returns the C expression that {@link FormulaToCVisitor} creates for the given formula. */
  private String toCExpression(BooleanFormula pFormula) {
    FormulaToCVisitor visitor = new FormulaToCVisitor(mgrv, Function.identity(), machineModel);
    assertThat(mgrv.visit(pFormula, visitor)).isTrue();
    return visitor.getString();
  }

  /**
   * A bitvector constant with its sign bit set must be written as a negative number. Written as the
   * unsigned interpretation of its bit pattern, the literal would get a wider type in C, and the
   * comparison would hold for every value of an {@code int} variable.
   */
  @Test
  public void roundTripNegativeConstantInComparison() throws Exception {
    assertRoundTrip("x < -268435455");
  }

  /** Equality does not tell us the signedness, but the C type of the operands is at least int. */
  @Test
  public void roundTripNegativeConstantInEquality() throws Exception {
    assertRoundTrip("x == -100");
  }

  /** The signedness of the comparison also applies to the constants below it. */
  @Test
  public void roundTripNegativeConstantBelowArithmetic() throws Exception {
    assertRoundTrip("x + -100 < y");
  }

  /**
   * INT_MIN has no representation as a negated literal in C, because the literal is typed before
   * the unary minus is applied.
   */
  @Test
  public void roundTripIntMin() throws Exception {
    assertRoundTrip("x < -2147483647 - 1");
  }

  /**
   * An unsigned comparison of operands with a signed C type needs a cast. Without it, the
   * comparison would hold for every value of an {@code int} variable instead of the non-negative
   * ones.
   */
  @Test
  public void roundTripUnsignedComparison() throws Exception {
    assertRoundTrip("(unsigned int) x < 2147483648u");
  }

  /** An unsigned variable is compared as unsigned without any cast being necessary. */
  @Test
  public void roundTripUnsignedVariable() throws Exception {
    assertRoundTrip("u > 42u");
  }

  /** The type of a constant depends on the bit-width of the operands. */
  @Test
  public void roundTripLongLongConstant() throws Exception {
    assertRoundTrip("ll < -4294967296LL");
  }

  /** A constant on the left-hand side is reinterpreted as well. */
  @Test
  public void roundTripNegativeConstantOnLeftHandSide() throws Exception {
    assertRoundTrip("-1073741824 < x");
  }

  /** The most frequent constant of the witnesses that were rejected: INT_MIN + 1. */
  @Test
  public void roundTripGreaterOrEqual() throws Exception {
    assertRoundTrip("x >= -2147483647");
  }

  /**
   * An unsigned comparison with the constant on the left-hand side needs the cast on both sides.
   */
  @Test
  public void roundTripUnsignedComparisonWithConstantOnLeftHandSide() throws Exception {
    assertRoundTrip("2147483646u < (unsigned int) x");
  }

  /** A shift is signedness-agnostic, so its operands keep the signedness of the comparison. */
  @Test
  public void roundTripShiftBelowComparison() throws Exception {
    requireBitvectorEncoding();
    assertRoundTrip("(x << 1) < -2147483647");
  }

  /** The literal {@code 1} has type {@code int}, so it would be shifted in 32 bits. */
  @Test
  public void roundTripShiftOfLongLongConstant() throws Exception {
    requireBitvectorEncoding();
    assertRoundTrip("(1LL << ll) > ll");
  }

  /** A negation of a comparison over a sum, as exported for the bitvector tasks. */
  @Test
  public void roundTripNegatedComparisonOverSum() throws Exception {
    assertRoundTrip("!(2147483519 < x + -1)");
  }

  /** Signed division reads both of its operands as signed. */
  @Test
  public void roundTripSignedDivision() throws Exception {
    requireBitvectorEncoding();
    assertRoundTrip("x / -2 == 3");
  }

  /** Expressions that need no reinterpretation must not be changed either. */
  @Test
  public void roundTripPositiveConstant() throws Exception {
    assertRoundTrip("x < 100");
  }

  /** C has no sharing of subexpressions, so the C expression can grow exponentially. */
  @Test
  public void rejectExponentiallyLargeExpression() {
    BooleanFormulaManagerView bfmgrv = mgrv.getBooleanFormulaManager();
    BooleanFormula formula = bfmgrv.makeVariable("main::b");
    for (int i = 0; i < 64; i++) {
      formula =
          bfmgrv.or(
              bfmgrv.and(formula, bfmgrv.makeVariable("main::p" + i)),
              bfmgrv.and(bfmgrv.not(formula), bfmgrv.makeVariable("main::q" + i)));
    }
    FormulaToCVisitor visitor = new FormulaToCVisitor(mgrv, Function.identity(), machineModel);
    assertThat(mgrv.visit(formula, visitor)).isFalse();
  }

  /**
   * C computes the bitwise negation of an {@code unsigned char} in {@code int}, so the result has
   * to be converted back to {@code unsigned char}.
   */
  @Test
  public void translateNegationOfNarrowBitvector() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.equal(bvmgrv.not(variable("uc", 8)), bvmgrv.makeBitvector(8, 0)));
  }

  /**
   * An equality reads a bitvector narrower than {@code int} as unsigned number, so it has to read a
   * {@code signed char} variable as {@code unsigned char}. MathSAT creates such equalities from the
   * C expression {@code c == -1}.
   */
  @Test
  public void translateNarrowVariableInEquality() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(bvmgrv.equal(variable("c", 8), bvmgrv.makeBitvector(8, 255)));
  }

  /** A signed comparison has to read an {@code unsigned char} variable as {@code signed char}. */
  @Test
  public void translateNarrowVariablesInSignedComparison() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(bvmgrv.lessThan(variable("uc", 8), variable("c", 8), true));
  }

  /** C extends a {@code signed char} by its sign and an {@code unsigned char} by zeros. */
  @Test
  public void roundTripExtensionsToInt() throws Exception {
    assertRoundTrip("c < uc");
  }

  /** Whether C extends a plain {@code char} by its sign depends on the machine model. */
  @Test
  public void roundTripExtensionOfPlainChar() throws Exception {
    assertRoundTrip("ch < c");
  }

  @Test
  public void roundTripSignExtensionInEquality() throws Exception {
    assertRoundTrip("c == -56");
  }

  @Test
  public void roundTripZeroExtensionInEquality() throws Exception {
    assertRoundTrip("uc == 200");
  }

  /** The integer promotion does not extend an operand beyond {@code int}. */
  @Test
  public void roundTripSignExtensionToLongLong() throws Exception {
    assertRoundTrip("(long long) x < ll");
  }

  @Test
  public void roundTripZeroExtensionToLongLong() throws Exception {
    assertRoundTrip("(long long) u < ll");
  }

  /** An equality reads a bitvector narrower than {@code int} as unsigned number. */
  @Test
  public void translateSignExtensionToNarrowBitvector() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.equal(bvmgrv.extend(variable("c", 8), 8, true), bvmgrv.makeBitvector(16, 0xFFFF)));
  }

  /** MathSAT writes this comparison as a test of the sign bit. */
  @Test
  public void roundTripSignBitTest() throws Exception {
    assertRoundTrip("x < 0");
  }

  /** MathSAT writes this comparison as a test of the sign bit of the extended operand. */
  @Test
  public void roundTripSignBitTestOfExtension() throws Exception {
    assertRoundTrip("c < 0");
  }

  @Test
  public void roundTripTruncation() throws Exception {
    assertRoundTrip("(int) ll == x");
  }

  @Test
  public void roundTripTruncationToNarrowType() throws Exception {
    assertRoundTrip("(unsigned char) x == 200");
  }

  @Test
  public void translateBitsInTheMiddle() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.equal(bvmgrv.extract(variable("x", 32), 15, 8), bvmgrv.makeBitvector(8, 0xAB)));
  }

  @Test
  public void translateBitsInTheMiddleInSignedComparison() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.lessThan(
            bvmgrv.extract(variable("x", 32), 15, 8), bvmgrv.makeBitvector(8, 0x10), true));
  }

  /** MathSAT creates such predicates over single bits from programs that btor2c generates. */
  @Test
  public void translateLogicOfSingleBits() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    BitvectorFormula x = variable("x", 32);
    assertTranslationPreservesMeaning(
        bvmgrv.equal(
            bvmgrv.and(bvmgrv.not(bvmgrv.extract(x, 3, 3)), bvmgrv.extract(x, 2, 2)),
            bvmgrv.makeBitvector(1, 0)));
  }

  @Test
  public void translateZeroExtensionOfSingleBit() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.equal(
            bvmgrv.extend(bvmgrv.extract(variable("x", 32), 5, 5), 31, false),
            bvmgrv.makeBitvector(32, 1)));
  }

  @Test
  public void translateConcatenation() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    assertTranslationPreservesMeaning(
        bvmgrv.equal(bvmgrv.concat(variable("x", 32), variable("y", 32)), variable("ll", 64)));
  }

  @Test
  public void translateNarrowConcatenationInSignedComparison() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    BitvectorFormula concatenation =
        bvmgrv.concat(
            bvmgrv.extract(variable("x", 32), 3, 0), bvmgrv.extract(variable("y", 32), 3, 0));
    assertTranslationPreservesMeaning(
        bvmgrv.lessThan(concatenation, bvmgrv.makeBitvector(8, 0x10), true));
  }

  /** A sum of {@code signed char} operands can leave the range of {@code signed char} in C. */
  @Test
  public void translateSumOfNarrowBitvectorsInSignedComparison() throws Exception {
    requireBitvectorEncoding();
    BitvectorFormulaManagerView bvmgrv = mgrv.getBitvectorFormulaManager();
    BitvectorFormula c = variable("c", 8);
    assertTranslationPreservesMeaning(
        bvmgrv.lessThan(bvmgrv.add(c, bvmgrv.makeBitvector(8, 1)), c, true));
  }

  @Test
  public void roundTripFloatConstants() throws Exception {
    requireFloats();
    for (String constant :
        ImmutableList.of("1.0", "-0.1", "1e300", "4.9e-324", "0.0", "1.0 / 0.0", "-1.0 / 0.0")) {
      assertRoundTrip("d < " + constant);
    }
    assertRoundTrip("f >= 0.1f");
  }

  @Test
  public void translateFloatConstants() throws Exception {
    requireFloats();
    assertThat(toCExpression(toFormula("d < 0.5"))).isEqualTo("( d < 0.5 )");
    assertThat(toCExpression(toFormula("f < 0.5f"))).isEqualTo("( f < 0.5f )");
  }

  @Test
  public void roundTripFloatArithmetic() throws Exception {
    requireFloats();
    assertRoundTrip("f + g > 1.5f");
    assertRoundTrip("f - g < f * 2.0f");
    assertRoundTrip("-d / 3.0 < 1.0");
  }

  @Test
  public void roundTripConversionsOfFloats() throws Exception {
    requireFloats();
    assertRoundTrip("(double) f < 0.1");
    assertRoundTrip("(float) d < 0.1f");
    assertRoundTrip("d < x");
    assertRoundTrip("d < u");
    assertRoundTrip("f < c");
    assertRoundTrip("(int) d < x");
    assertRoundTrip("(long long) d == ll");
  }

  @Test
  public void roundTripNaN() throws Exception {
    requireFloats();
    assertTranslationPreservesMeaning(
        mgrv.getFloatingPointFormulaManager()
            .isNaN(
                mgrv.getFloatingPointFormulaManager()
                    .makeVariable("main::d", FormulaType.getDoublePrecisionFloatingPointType())));
  }

  private void requireInt128() {
    requireBitvectors();
    assume()
        .withMessage("CVC4 cannot create large bitvectors, and Princess has integer literals")
        .that(solverToUse)
        .isNoneOf(Solvers.CVC4, Solvers.PRINCESS);
  }

  @Test
  public void rejectIntegerWithMoreThan64Bits() {
    requireIntegers();
    BooleanFormula formula =
        imgr.equal(imgr.makeVariable("x"), imgr.makeNumber(BigInteger.TWO.pow(100)));
    assertThat(mgrv.visit(formula, new FormulaToCVisitor(mgrv, Function.identity(), machineModel)))
        .isFalse();
  }

  /** C has no literal of 128 bits. */
  @Test
  public void roundTripLiteralWithMoreThan64Bits() throws Exception {
    requireInt128();
    String literal = "(((unsigned __int128) 137438953471ULL << 64) | 18446744073709551615ULL)";
    assertRoundTrip("uw == " + literal);
    assertRoundTrip("uw < " + literal);
    assertRoundTrip("w < - (__int128) " + literal);
    assertThat(toCExpression(toFormula("uw == " + literal))).doesNotContainMatch("[0-9]{21}");
  }

  @Test
  public void roundTripOperationsOnInt128() throws Exception {
    requireInt128();
    assertRoundTrip("w < 5");
    assertRoundTrip("w == -5");
    assertRoundTrip("uw > u");
    assertRoundTrip("w + ll < x");
    assertRoundTrip("(int) (uw >> 100) == x");
  }
}
