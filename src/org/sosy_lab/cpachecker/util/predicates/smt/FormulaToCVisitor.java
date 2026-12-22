// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.predicates.smt;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.cfa.types.c.CSimpleType;
import org.sosy_lab.java_smt.api.BitvectorFormula;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.FloatingPointNumber;
import org.sosy_lab.java_smt.api.FloatingPointRoundingMode;
import org.sosy_lab.java_smt.api.Formula;
import org.sosy_lab.java_smt.api.FormulaType;
import org.sosy_lab.java_smt.api.FunctionDeclaration;
import org.sosy_lab.java_smt.api.FunctionDeclarationKind;
import org.sosy_lab.java_smt.api.QuantifiedFormulaManager.Quantifier;
import org.sosy_lab.java_smt.api.visitors.DefaultFormulaVisitor;
import org.sosy_lab.java_smt.api.visitors.FormulaVisitor;

/**
 * This visitor is used to translate predicate based invariants from SMT formulae to expressions
 * which are evaluable in C.
 *
 * <p>The documentation of the methods shows the C expressions of example SMT-LIB terms. There,
 * {@code x} and {@code y} are bitvectors with 32 bits, {@code ll} has 64 bits, {@code c} has 8
 * bits, and {@code b} is a Boolean formula. The C types are those of {@link MachineModel#LINUX32};
 * a machine model with a 64-bit {@code long}, like {@link MachineModel#LINUX64}, casts to {@code
 * long int} instead of {@code long long int}.
 *
 * <p>If visit returns <code>false</code> the computed C code is likely to be invalid, and therefore
 * it is discouraged to use it.
 *
 * <p>Formulas are unfolded into C code, so for formulas with shared subtrees the C code can be
 * exponentially larger than the formula. Visiting fails if the C code gets too long.
 */
public final class FormulaToCVisitor implements FormulaVisitor<Boolean> {

  /** The signed C types that we can use for casting a bitvector, cf. {@link #integerTypeOf}. */
  private static final ImmutableList<CSimpleType> SIGNED_TYPES =
      ImmutableList.of(
          CNumericTypes.SIGNED_CHAR,
          CNumericTypes.SHORT_INT,
          CNumericTypes.INT,
          CNumericTypes.LONG_INT,
          CNumericTypes.LONG_LONG_INT,
          CNumericTypes.INT128);

  /** The unsigned C types that we can use for casting a bitvector, cf. {@link #integerTypeOf}. */
  private static final ImmutableList<CSimpleType> UNSIGNED_TYPES =
      ImmutableList.of(
          CNumericTypes.UNSIGNED_CHAR,
          CNumericTypes.UNSIGNED_SHORT_INT,
          CNumericTypes.UNSIGNED_INT,
          CNumericTypes.UNSIGNED_LONG_INT,
          CNumericTypes.UNSIGNED_LONG_LONG_INT,
          CNumericTypes.UNSIGNED_INT128);

  /**
   * Longer C code is not useful as invariant or predicate, and the C parser of CPAchecker cannot
   * parse the deeply nested expressions that it usually contains.
   */
  private static final int MAX_LENGTH = 10_000;

  private final StringBuilder builder = new StringBuilder();

  private final FormulaManagerView fmgr;

  private final MachineModel machineModel;

  private final int intWidthInBits;

  private boolean bvSigned = false;

  private Function<String, String> variableNameConverter;

  private static final ImmutableSet<FunctionDeclarationKind> UNARY_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.UMINUS,
          FunctionDeclarationKind.NOT,
          FunctionDeclarationKind.GTE_ZERO,
          FunctionDeclarationKind.EQ_ZERO,
          FunctionDeclarationKind.FP_NEG,
          FunctionDeclarationKind.BV_NOT,
          FunctionDeclarationKind.BV_NEG);

  /** Operations that read their operands as signed numbers. */
  private static final ImmutableSet<FunctionDeclarationKind> SIGNED_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.BV_SDIV,
          FunctionDeclarationKind.BV_SREM,
          FunctionDeclarationKind.BV_SGT,
          FunctionDeclarationKind.BV_SGE,
          FunctionDeclarationKind.BV_SLT,
          FunctionDeclarationKind.BV_SLE,
          FunctionDeclarationKind.BV_ASHR);

  /** Operations that read their operands as unsigned numbers. All of them are binary. */
  private static final ImmutableSet<FunctionDeclarationKind> UNSIGNED_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.BV_UDIV,
          FunctionDeclarationKind.BV_UREM,
          FunctionDeclarationKind.BV_UGT,
          FunctionDeclarationKind.BV_UGE,
          FunctionDeclarationKind.BV_ULT,
          FunctionDeclarationKind.BV_ULE,
          FunctionDeclarationKind.BV_LSHR);

  /**
   * Operations whose result stays within the range of their bit-width if C computes them in a wider
   * type, cf. {@link #convertToBitWidth}.
   */
  private static final ImmutableSet<FunctionDeclarationKind> BIT_WIDTH_PRESERVING_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.BV_AND,
          FunctionDeclarationKind.BV_OR,
          FunctionDeclarationKind.BV_XOR,
          FunctionDeclarationKind.ITE);

  /** Operations whose first operand is the rounding mode. */
  private static final ImmutableSet<FunctionDeclarationKind> ROUNDING_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.FP_ADD,
          FunctionDeclarationKind.FP_SUB,
          FunctionDeclarationKind.FP_MUL,
          FunctionDeclarationKind.FP_DIV);

  private static final ImmutableSet<FunctionDeclarationKind> N_ARY_OPS =
      Sets.immutableEnumSet(
          FunctionDeclarationKind.AND,
          FunctionDeclarationKind.OR,
          FunctionDeclarationKind.ADD,
          FunctionDeclarationKind.BV_ADD,
          FunctionDeclarationKind.FP_ADD,
          FunctionDeclarationKind.MUL,
          FunctionDeclarationKind.BV_MUL,
          FunctionDeclarationKind.FP_MUL);

  public FormulaToCVisitor(
      FormulaManagerView fmgr,
      Function<String, String> pVariableNameConverter,
      MachineModel pMachineModel) {
    this.fmgr = fmgr;
    variableNameConverter = pVariableNameConverter;
    machineModel = pMachineModel;
    intWidthInBits = pMachineModel.getSizeofInBits(CNumericTypes.INT);
  }

  /**
   * Appends the name of the variable without its function prefix, converted by the variable name
   * converter. The C type of a variable narrower than {@code int} can be signed or unsigned, so it
   * is converted to the value that the context reads, cf. {@link #convertIfNarrowBitvector}:
   *
   * <ul>
   *   <li>{@code |main::x|} becomes {@code x}
   *   <li>{@code |main::c|} becomes {@code ( unsigned char ) c}, or {@code ( signed char ) c} below
   *       {@code bvslt}
   * </ul>
   */
  @Override
  public Boolean visitFreeVariable(Formula pF, String pName) {
    // reduce variables like 'main::x' to 'x'
    int index = pName.lastIndexOf(":");
    if (index != -1) {
      pName = pName.substring(index + 1);
    }
    int start = builder.length();
    builder.append(variableNameConverter.apply(pName));
    // we do not know whether the C type of a narrow variable is signed
    return convertIfNarrowBitvector(pF, start);
  }

  /**
   * Appends the literal of the constant, cf. {@link #interpretBitvectorValue} and {@link
   * #appendLiteral}:
   *
   * <ul>
   *   <li>{@code #x00000005} becomes {@code 5}
   *   <li>{@code #xFFFFFFFF} becomes {@code -1}
   *   <li>{@code #x0000000000000001} becomes {@code 1LL}
   *   <li>{@code true} becomes {@code 1}
   *   <li>the {@code double} constant 0.5 becomes {@code 0.5}, and the {@code float} constant
   *       {@code 0.5f}
   * </ul>
   */
  @Override
  public Boolean visitConstant(Formula pF, Object pValue) {
    FormulaType<?> type = fmgr.getFormulaType(pF);

    if (type.isBitvectorType() && pValue instanceof BigInteger value) {
      final int size = ((FormulaType.BitvectorType) type).getSize();
      return appendLiteral(interpretBitvectorValue(value, size), size);
    } else if (pValue instanceof FloatingPointNumber value) {
      return appendLiteral(value);
    } else if (pValue instanceof Boolean value) {
      builder.append(value ? "1" : "0");
    } else if (pValue instanceof BigInteger value
        && value.bitLength() > machineModel.getSizeofInBits(CNumericTypes.LONG_LONG_INT)) {
      // no C literal can have this value
      return false;
    } else {
      builder.append(pValue);
    }

    return true;
  }

  /**
   * Bitvector values are reported as the unsigned interpretation of their bit pattern, i.e., as a
   * non-negative number. Writing such a number verbatim changes its meaning in C, because a literal
   * that does not fit into the signed type of the operands is given a wider type, and the
   * surrounding operation is then evaluated in that wider type. For example, the invariant {@code
   * (bvsge x #xF0000001)} of an {@code int} variable must become {@code ( x >= -268435455 )},
   * whereas {@code ( x >= 4026531841 )} is unsatisfiable.
   *
   * <p>For bit-widths below the width of {@code int} the operands are promoted to {@code int}
   * anyway, so there the bit pattern is only signed if the enclosing operation reads it as signed:
   * {@code #xFF} becomes {@code 255}, or {@code -1} below {@code bvslt}.
   */
  private BigInteger interpretBitvectorValue(BigInteger pValue, int pSize) {
    boolean signBitSet = pValue.signum() >= 0 && pValue.testBit(pSize - 1);
    // If the first bit is signed and we are working with a signed bitvector, we need to interpret
    // the value as a negative value
    if (signBitSet && isReadAsSigned(pSize)) {
      return pValue.subtract(BigInteger.ONE.shiftLeft(pSize));
    }
    return pValue;
  }

  /**
   * Returns whether the current context reads a bitvector of the given bit-width as a signed
   * number. C promotes operands narrower than {@code int} to {@code int}, so their sign is only
   * relevant if the enclosing operation reads it.
   */
  private boolean isReadAsSigned(int pBitWidth) {
    return bvSigned || pBitWidth >= intWidthInBits;
  }

  /**
   * The magnitude of the smallest value of a signed type exceeds the positive values of that type,
   * so writing it as '-[LITERAL]' would widen the expression, since in C a literal is assigned its
   * corresponding type before the unary '-' is applied. This is only relevant for types that are at
   * least as wide as {@code int}, because narrower operands are promoted to {@code int} anyway. For
   * example, {@code #x80000000} becomes {@code ( ( -2147483647 ) - 1 )}.
   *
   * <p>A literal whose value fits into {@code int} has type {@code int}, so the literal of a 64-bit
   * bitvector needs a suffix, for example as left operand of a shift: {@code (bvshl
   * #x0000000000000001 ll)} becomes {@code ( 1LL << ll )}.
   */
  private boolean appendLiteral(BigInteger pValue, int pSize) {
    int longLongWidth = machineModel.getSizeofInBits(CNumericTypes.LONG_LONG_INT);
    if (pSize > longLongWidth) {
      return appendWideLiteral(pValue, pSize, longLongWidth);
    }
    String suffix = literalSuffixOf(pSize);
    if (pValue.negate().equals(BigInteger.ONE.shiftLeft(pSize - 1)) && pSize >= intWidthInBits) {
      builder.append("( ( ").append(pValue.add(BigInteger.ONE)).append(suffix).append(" ) - 1 )");
    } else {
      builder.append(pValue).append(suffix);
    }
    return true;
  }

  /**
   * Appends the value of a bitvector that is wider than {@code long long}. C has no literal of such
   * a type, so a value that does not fit into {@code long long} is composed of two literals. For
   * example, 2^64 + 5 becomes {@code ( __int128 ) ( ( ( unsigned __int128 ) 1ULL << 64 ) | 5ULL )}.
   *
   * @return whether C has a type with the given bit-width
   */
  private boolean appendWideLiteral(BigInteger pValue, int pSize, int pLongLongWidth) {
    Optional<CSimpleType> signedType = integerTypeOf(pSize, true);
    if (signedType.isEmpty()) {
      return false;
    }
    builder.append("( ").append(signedType.orElseThrow()).append(" ) ");
    if (pValue.bitLength() < pLongLongWidth) {
      return appendLiteral(pValue, pLongLongWidth);
    }
    BigInteger bits = pValue.mod(BigInteger.ONE.shiftLeft(pSize));
    BigInteger lowerBits = bits.mod(BigInteger.ONE.shiftLeft(pLongLongWidth));
    builder
        .append("( ( ( ")
        .append(integerTypeOf(pSize, false).orElseThrow())
        .append(" ) ")
        .append(bits.shiftRight(pLongLongWidth))
        .append("ULL << ")
        .append(pLongLongWidth)
        .append(" ) | ")
        .append(lowerBits)
        .append("ULL )");
    return true;
  }

  /**
   * Appends a decimal literal, which C rounds to exactly the given value. The infinities and NaN
   * have no literal, so they become a division by zero, e.g., {@code ( 1.0 / 0.0 )}.
   *
   * @return whether C has a literal of the type of the value
   */
  private boolean appendLiteral(FloatingPointNumber pValue) {
    double value;
    String digits;
    String suffix;
    if (pValue.isIEEE754SinglePrecision()) {
      value = pValue.floatValue();
      digits = Float.toString(pValue.floatValue());
      suffix = "f";
    } else if (pValue.isIEEE754DoublePrecision()) {
      value = pValue.doubleValue();
      digits = Double.toString(value);
      suffix = "";
    } else {
      return false;
    }
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      String dividend = Double.isNaN(value) ? "0.0" : value > 0 ? "1.0" : "-1.0";
      builder.append("( " + dividend + suffix + " / 0.0" + suffix + " )");
    } else {
      builder.append(digits).append(suffix);
    }
    return true;
  }

  /**
   * Returns the literal suffix for a bitvector with the given bit-width: {@code LL} if it is as
   * wide as {@code long long}, otherwise none.
   */
  private String literalSuffixOf(int pBitWidth) {
    return pBitWidth == machineModel.getSizeofInBits(CNumericTypes.LONG_LONG_INT) ? "LL" : "";
  }

  /**
   * Returns the C type with the given bit-width and signedness, or an empty {@link Optional} if
   * there is no such type.
   */
  private Optional<CSimpleType> integerTypeOf(int pBitWidth, boolean pSigned) {
    return (pSigned ? SIGNED_TYPES : UNSIGNED_TYPES)
        .stream().filter(type -> machineModel.getSizeofInBits(type) == pBitWidth).findFirst();
  }

  /** Returns the C type of the given floating-point formula, if there is one. */
  private Optional<CSimpleType> floatTypeOf(Formula pFloat) {
    FormulaType<?> type = fmgr.getFormulaType(pFloat);
    if (type.equals(FormulaType.getSinglePrecisionFloatingPointType())) {
      return Optional.of(CNumericTypes.FLOAT);
    } else if (type.equals(FormulaType.getDoublePrecisionFloatingPointType())) {
      return Optional.of(CNumericTypes.DOUBLE);
    }
    return Optional.empty();
  }

  /**
   * Converts the expression from the given position of the builder on to the value of its lowest
   * bits, read as signed or unsigned number. C computes operations on operands narrower than {@code
   * int} in {@code int}, so their result can leave the range of the bit-width.
   *
   * <p>For example, {@code (bvnot c)} becomes {@code ( unsigned char ) ( ~ ( unsigned char ) c )},
   * or {@code ( signed char ) ( ~ ( signed char ) c )} below {@code bvslt}. Without a C type of the
   * bit-width, only the unsigned value is possible: the C expression {@code E} of a 4-bit bitvector
   * becomes {@code ( E & 15 )}.
   *
   * @return whether C can express the conversion
   */
  private boolean convertToBitWidth(int pStart, int pBitWidth, boolean pSigned) {
    Optional<CSimpleType> type = integerTypeOf(pBitWidth, pSigned);
    if (type.isPresent()) {
      builder.insert(pStart, "( " + type.orElseThrow() + " ) ");
      return true;
    }
    if (pSigned || pBitWidth >= intWidthInBits) {
      // without a C type, a mask can only compute the unsigned value of a narrow bitvector
      return false;
    }
    builder.insert(pStart, "( ").append(" & ").append((1L << pBitWidth) - 1).append(" )");
    return true;
  }

  /**
   * Converts the expression of the given formula from the given position of the builder on to the
   * value that the context reads, if the formula is a bitvector narrower than {@code int}: {@code
   * c} becomes {@code ( unsigned char ) c}, or {@code ( signed char ) c} below {@code bvslt}, and
   * {@code x} stays {@code x}.
   *
   * @return whether C can express the conversion
   */
  private boolean convertIfNarrowBitvector(Formula pFormula, int pStart) {
    if (!fmgr.getFormulaType(pFormula).isBitvectorType()) {
      return true;
    }
    int bitWidth = bitWidthOf(pFormula);
    return bitWidth >= intWidthInBits
        || convertToBitWidth(pStart, bitWidth, isReadAsSigned(bitWidth));
  }

  private int bitWidthOf(Formula pBitvector) {
    FormulaType<?> type = fmgr.getFormulaType(pBitvector);
    return ((FormulaType.BitvectorType) type).getSize();
  }

  /**
   * Appends the C operation of the function application. The operands of a signed operation keep
   * their C type, because most variables of C programs are signed. Operations that read their
   * operands as unsigned numbers cast them to the unsigned type of their bit-width. The result of
   * an operation on bitvectors narrower than {@code int} is converted to its bit-width, cf. {@link
   * #convertIfNarrowBitvector}:
   *
   * <ul>
   *   <li>{@code (bvadd x y)} becomes {@code ( x + y )}
   *   <li>{@code (bvneg x)} becomes {@code ( - x )}
   *   <li>{@code (bvslt x y)} becomes {@code ( x < y )}
   *   <li>{@code (bvult x y)} becomes {@code ( ( unsigned int ) x < ( unsigned int ) y )}
   *   <li>{@code (bvnot c)} becomes {@code ( unsigned char ) ( ~ ( unsigned char ) c )}
   *   <li>{@code ((_ sign_extend 32) x)} becomes {@code ( long long int ) ( int ) x}, cf. {@link
   *       #appendExtension}
   *   <li>{@code ((_ extract 15 8) x)} becomes {@code ( unsigned char ) ( x >> 8 )}, cf. {@link
   *       #appendExtraction}
   *   <li>{@code (concat x y)} becomes {@code ( long long int ) ( ( ( unsigned long long int ) (
   *       unsigned int ) x << 32 ) | ( unsigned int ) y )}, cf. {@link #appendConcatenation}
   *   <li>{@code (ite b x y)} becomes {@code ( b ? x : y )}
   *   <li>{@code (and b (not (= x y)))} becomes {@code ( b && ( ! ( x == y ) ) )}
   * </ul>
   */
  @Override
  public Boolean visitFunction(
      Formula pF, List<Formula> pArgs, FunctionDeclaration<?> pFunctionDeclaration) {
    if (builder.length() > MAX_LENGTH) {
      return false;
    }
    String op;
    FunctionDeclarationKind kind = pFunctionDeclaration.getKind();

    // despite being ugly, this way I can
    // propagate signedness of bitvectors reliably
    // through the visitor calls
    //
    // Consider a formula like:
    // bv_slt ( bv_ule x b#101010... ) ( bv_slt y b#110010001... )
    final boolean signedCarryThrough = bvSigned;

    switch (kind) {
      case BV_ADD, FP_ADD, ADD -> op = "+";
      case BV_SUB, BV_NEG, FP_SUB, FP_NEG, UMINUS, SUB -> op = "-";
      case BV_SDIV, BV_UDIV, FP_DIV, DIV -> op = "/";
      case BV_SREM, BV_UREM, MODULO -> op = "%";
      case BV_MUL, FP_MUL, MUL -> op = "*";
      case BV_EQ, FP_EQ, IFF, EQ -> op = "==";
      case BV_SGT, BV_UGT, FP_GT, GT -> op = ">";
      case BV_SGE, BV_UGE, FP_GE, GTE -> op = ">=";
      case BV_SLT, BV_ULT, FP_LT, LT -> op = "<";
      case BV_SLE, BV_ULE, FP_LE, LTE -> op = "<=";
      case BV_NOT -> op = "~";
      case NOT -> op = "!";
      case BV_XOR, XOR -> op = "^";
      case BV_AND -> op = "&";
      case AND -> op = "&&";
      case BV_OR -> op = "|";
      case OR -> op = "||";
      case GTE_ZERO -> op = "0 <=";
      case EQ_ZERO -> op = "0 ==";
      case ITE ->
          // Special-case that is to be handled separately below
          op = null;
      case BV_SHL -> op = "<<";
      case BV_LSHR, BV_ASHR -> op = ">>";
      case BV_SIGN_EXTENSION -> {
        return appendExtension(pF, pArgs.getFirst(), true);
      }
      case BV_ZERO_EXTENSION -> {
        return appendExtension(pF, pArgs.getFirst(), false);
      }
      case BV_EXTRACT -> {
        return appendExtraction(pF, pArgs.getFirst());
      }
      case BV_CONCAT -> {
        return appendConcatenation(pF, pArgs);
      }
      case FP_CASTTO_FP, BV_SCASTTO_FP -> {
        return appendConversionToFloat(pF, pArgs, true);
      }
      case BV_UCASTTO_FP -> {
        return appendConversionToFloat(pF, pArgs, false);
      }
      case FP_CASTTO_SBV -> {
        return appendConversionToInteger(pF, pArgs, true);
      }
      case FP_CASTTO_UBV -> {
        return appendConversionToInteger(pF, pArgs, false);
      }
      case FP_IS_NAN -> {
        return appendIsNaN(pArgs.getFirst());
      }
      default -> {
        return false;
      }
    }
    List<Formula> operands = pArgs;
    if (ROUNDING_OPS.contains(kind)) {
      if (!roundsTo(pArgs.getFirst(), FloatingPointRoundingMode.NEAREST_TIES_TO_EVEN)) {
        return false;
      }
      operands = pArgs.subList(1, pArgs.size());
    }

    // all other operations do not interpret the sign bit themselves,
    // so their operands keep the signedness of the surrounding context
    bvSigned = SIGNED_OPS.contains(kind) || (signedCarryThrough && !UNSIGNED_OPS.contains(kind));

    // The variables of the C program usually have a signed type, so operations that read their
    // operands as unsigned numbers need an explicit cast.
    String cast = "";
    if (UNSIGNED_OPS.contains(kind)) {
      Optional<CSimpleType> unsignedType = integerTypeOf(bitWidthOf(operands.getFirst()), false);
      if (unsignedType.isEmpty()) {
        // there is no C type with the bit-width of the operands
        return false;
      }
      cast = "( " + unsignedType.orElseThrow() + " ) ";
    }

    int start = builder.length();
    builder.append("( ");
    if (operands.size() == 3 && pFunctionDeclaration.getKind() == FunctionDeclarationKind.ITE) {
      if (!fmgr.visit(operands.getFirst(), this)) {
        return false;
      }
      builder.append(" ? ");
      if (!fmgr.visit(operands.get(1), this)) {
        return false;
      }
      builder.append(" : ");
      if (!fmgr.visit(operands.get(2), this)) {
        return false;
      }
    } else if (operands.size() == 1 && UNARY_OPS.contains(kind)) {
      builder.append(op).append(" ");
      if (!fmgr.visit(operands.getFirst(), this)) {
        return false;
      }
    } else if (N_ARY_OPS.contains(kind)) {
      for (int i = 0; i < operands.size(); i++) {
        if (!fmgr.visit(operands.get(i), this)) {
          return false;
        }
        if (i != operands.size() - 1) {
          builder.append(" ").append(op).append(" ");
        }
      }
    } else if (operands.size() == 2) {
      builder.append(cast);
      if (!fmgr.visit(operands.getFirst(), this)) {
        return false;
      }
      builder.append(" ").append(op).append(" ").append(cast);
      if (!fmgr.visit(operands.get(1), this)) {
        return false;
      }
    } else {
      throw new AssertionError(
          String.format(
              "Function call '%s' with unexpected number of arguments: %s",
              pFunctionDeclaration.getName(), operands));
    }
    builder.append(" )");

    // (re-)set bvSigned appropriately for the current state
    // of the translation
    bvSigned = signedCarryThrough;

    return BIT_WIDTH_PRESERVING_OPS.contains(kind) || convertIfNarrowBitvector(pF, start);
  }

  /**
   * Appends the extension of the given operand to the bit-width of the given extension. C extends a
   * value by the signedness of its type, so the operand is first converted to the type of its own
   * bit-width with the signedness of the extension:
   *
   * <ul>
   *   <li>{@code ((_ sign_extend 32) x)} becomes {@code ( long long int ) ( int ) x}
   *   <li>{@code ((_ zero_extend 32) x)} becomes {@code ( long long int ) ( unsigned int ) x}
   *   <li>{@code ((_ zero_extend 24) c)} becomes {@code ( unsigned char ) c}, because the integer
   *       promotion extends it
   *   <li>{@code ((_ sign_extend 8) c)} becomes {@code ( unsigned short int ) ( signed char ) c},
   *       or {@code ( short int ) ( signed char ) c} below {@code bvslt}
   * </ul>
   */
  private boolean appendExtension(Formula pExtension, Formula pOperand, boolean pSigned) {
    int start = builder.length();
    if (!appendValueOf(pOperand, pSigned)) {
      return false;
    }
    int bitWidth = bitWidthOf(pExtension);
    if (bitWidth == intWidthInBits && bitWidthOf(pOperand) < intWidthInBits) {
      // the integer promotion extends the operand
      return true;
    }
    return convertToBitWidth(start, bitWidth, isReadAsSigned(bitWidth));
  }

  /** Whether the given operand of an operation is the given rounding mode. */
  private boolean roundsTo(Formula pRoundingMode, FloatingPointRoundingMode pExpected) {
    return fmgr.visit(
        pRoundingMode,
        new DefaultFormulaVisitor<>() {
          @Override
          protected Boolean visitDefault(Formula pF) {
            return false;
          }

          @Override
          public Boolean visitConstant(Formula pF, Object pValue) {
            return pValue == pExpected;
          }
        });
  }

  /**
   * Appends the conversion of a number to a floating-point type. C rounds to the nearest value:
   *
   * <ul>
   *   <li>{@code ((_ to_fp 11 53) RNE f)} becomes {@code ( double ) f}
   *   <li>{@code ((_ to_fp 11 53) RNE x)} becomes {@code ( double ) ( int ) x}
   *   <li>{@code ((_ to_fp_unsigned 11 53) RNE x)} becomes {@code ( double ) ( unsigned int ) x}
   * </ul>
   */
  private boolean appendConversionToFloat(
      Formula pConversion, List<Formula> pArguments, boolean pSigned) {
    Optional<CSimpleType> type = floatTypeOf(pConversion);
    if (type.isEmpty()
        || pArguments.size() != 2
        || !roundsTo(pArguments.getFirst(), FloatingPointRoundingMode.NEAREST_TIES_TO_EVEN)) {
      return false;
    }
    Formula operand = pArguments.get(1);
    builder.append("( ").append(type.orElseThrow()).append(" ) ");
    return fmgr.getFormulaType(operand).isBitvectorType()
        ? appendValueOf(operand, pSigned)
        : floatTypeOf(operand).isPresent() && fmgr.visit(operand, this);
  }

  /**
   * Appends the conversion of a floating-point number to an integer, for which C rounds towards
   * zero: {@code ((_ fp.to_sbv 32) RTZ d)} becomes {@code ( int ) d}, and {@code ((_ fp.to_ubv 32)
   * RTZ d)} becomes {@code ( int ) ( unsigned int ) d}.
   */
  private boolean appendConversionToInteger(
      Formula pConversion, List<Formula> pArguments, boolean pSigned) {
    if (pArguments.size() != 2
        || !roundsTo(pArguments.getFirst(), FloatingPointRoundingMode.TOWARD_ZERO)) {
      return false;
    }
    int start = builder.length();
    int bitWidth = bitWidthOf(pConversion);
    if (integerTypeOf(bitWidth, pSigned).isEmpty() || !fmgr.visit(pArguments.get(1), this)) {
      return false;
    }
    return convertToBitWidth(start, bitWidth, pSigned)
        && (pSigned == isReadAsSigned(bitWidth)
            || convertToBitWidth(start, bitWidth, isReadAsSigned(bitWidth)));
  }

  /** Appends a comparison that only holds for NaN: {@code ( d != d )}. */
  private boolean appendIsNaN(Formula pFloat) {
    int start = builder.length();
    if (!fmgr.visit(pFloat, this)) {
      return false;
    }
    String operand = builder.substring(start);
    builder.insert(start, "( ").append(" != ").append(operand).append(" )");
    return true;
  }

  /**
   * Appends the bits that the given extraction extracts from the given operand: the operand shifted
   * right to the lowest extracted bit and converted to the bit-width of the extraction. A test of
   * the sign bit becomes a comparison with zero:
   *
   * <ul>
   *   <li>{@code ((_ extract 15 8) x)} becomes {@code ( unsigned char ) ( x >> 8 )}, or {@code (
   *       signed char ) ( x >> 8 )} below {@code bvslt}
   *   <li>{@code ((_ extract 31 0) ll)} becomes {@code ( int ) ll}
   *   <li>{@code ((_ extract 7 4) c)} becomes {@code ( ( ( unsigned char ) c >> 4 ) & 15 )}
   *   <li>{@code ((_ extract 31 31) x)} becomes {@code ( ( int ) x < 0 )}
   * </ul>
   */
  private boolean appendExtraction(Formula pExtraction, Formula pOperand) {
    OptionalInt lowestBit = lowestExtractedBit(pExtraction, pOperand);
    if (lowestBit.isEmpty()) {
      return false;
    }
    int start = builder.length();
    int bitWidth = bitWidthOf(pExtraction);
    int operandBitWidth = bitWidthOf(pOperand);
    boolean isSignBit = bitWidth == 1 && lowestBit.orElseThrow() == operandBitWidth - 1;
    if (isSignBit
        && !isReadAsSigned(bitWidth)
        && integerTypeOf(operandBitWidth, true).isPresent()) {
      builder.append("( ");
      if (!appendValueOf(pOperand, true)) {
        return false;
      }
      builder.append(" < 0 )");
      return true;
    }

    if (!fmgr.visit(pOperand, this)) {
      return false;
    }
    if (lowestBit.orElseThrow() > 0) {
      // the bits above the extracted ones do not matter, so the shift may be arithmetic
      builder.insert(start, "( ").append(" >> ").append(lowestBit.orElseThrow()).append(" )");
    }
    return convertToBitWidth(start, bitWidth, isReadAsSigned(bitWidth));
  }

  /**
   * Returns the index of the lowest bit that the given extraction extracts from the given operand.
   * JavaSMT does not provide the indices, so we search for the extraction of the operand that is
   * equal to the given one. For example, the lowest bit of {@code ((_ extract 15 8) x)} is 8.
   */
  private OptionalInt lowestExtractedBit(Formula pExtraction, Formula pOperand) {
    BitvectorFormulaManagerView bvmgr = fmgr.getBitvectorFormulaManager();
    BitvectorFormula operand = (BitvectorFormula) pOperand;
    int bitWidth = bitWidthOf(pExtraction);
    return IntStream.rangeClosed(0, bitWidthOf(pOperand) - bitWidth)
        .filter(lowestBit ->
            pExtraction.equals(bvmgr.extract(operand, lowestBit + bitWidth - 1, lowestBit)))
        .findFirst();
  }

  /**
   * Appends the concatenation of the given operands, the first one being the most significant: the
   * unsigned value of each operand, shifted left by the bit-width of the operands after it:
   *
   * <ul>
   *   <li>{@code (concat x y)} becomes {@code ( long long int ) ( ( ( unsigned long long int ) (
   *       unsigned int ) x << 32 ) | ( unsigned int ) y )}
   *   <li>{@code (concat ((_ extract 3 0) x) ((_ extract 3 0) y))} becomes {@code ( ( ( x & 15 ) <<
   *       4 ) | ( y & 15 ) )}, or {@code ( signed char ) ( ( ( x & 15 ) << 4 ) | ( y & 15 ) )}
   *       below {@code bvslt}
   * </ul>
   */
  private boolean appendConcatenation(Formula pConcatenation, List<Formula> pOperands) {
    int bitWidth = bitWidthOf(pConcatenation);
    String cast = "";
    if (bitWidth >= intWidthInBits) {
      // the shifts must not overflow
      Optional<CSimpleType> unsignedType = integerTypeOf(bitWidth, false);
      if (unsignedType.isEmpty()) {
        return false;
      }
      cast = "( " + unsignedType.orElseThrow() + " ) ";
    }

    int start = builder.length();
    int shift = bitWidth;
    for (Formula operand : pOperands) {
      builder.append(shift == bitWidth ? "( " : " | ");
      shift -= bitWidthOf(operand);
      int operandStart = builder.length();
      if (!appendValueOf(operand, false)) {
        return false;
      }
      if (shift > 0) {
        builder.insert(operandStart, "( " + cast).append(" << ").append(shift).append(" )");
      }
    }
    builder.append(" )");
    return !isReadAsSigned(bitWidth) || convertToBitWidth(start, bitWidth, true);
  }

  /**
   * Appends the value of the given bitvector, read as signed or unsigned number: {@code x} read as
   * unsigned becomes {@code ( unsigned int ) x}, and {@code c} read as signed becomes {@code (
   * signed char ) c}.
   */
  private boolean appendValueOf(Formula pBitvector, boolean pSigned) {
    int start = builder.length();
    boolean enclosingSignedness = bvSigned;
    bvSigned = pSigned;
    if (!fmgr.visit(pBitvector, this)) {
      return false;
    }
    bvSigned = enclosingSignedness;
    int bitWidth = bitWidthOf(pBitvector);
    // a narrow bitvector is already converted, cf. convertIfNarrowBitvector
    return bitWidth < intWidthInBits || convertToBitWidth(start, bitWidth, pSigned);
  }

  @Override
  public Boolean visitQuantifier(
      BooleanFormula pF,
      Quantifier pQuantifier,
      List<Formula> pBoundVariables,
      BooleanFormula pBody) {
    // No-OP; not relevant for the given use-cases
    return true;
  }

  public String getString() {
    String result = builder.toString();
    builder.setLength(0);
    return result;
  }
}
