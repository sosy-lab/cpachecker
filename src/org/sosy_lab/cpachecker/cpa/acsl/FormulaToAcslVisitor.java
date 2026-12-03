// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.acsl;

import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslArraySubscriptTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslAstNode;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryPredicate.AcslBinaryPredicateOperator;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryTerm.AcslBinaryTermOperator;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryTermPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBooleanLiteralPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslBuiltinLogicType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslCType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslFunctionCallTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslFunctionDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslFunctionType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslIdPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslIdTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslIntegerLiteralTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslParameterDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPointerType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicateApplicationPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicateDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicateType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslRealLiteralTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslTernaryTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslType;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslUnaryPredicate;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslUnaryTerm;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslUnaryTerm.AcslUnaryTermOperator;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.cfa.types.c.CBasicType;
import org.sosy_lab.cpachecker.cfa.types.c.CSimpleType;
import org.sosy_lab.cpachecker.cfa.types.c.CTypeQualifiers;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView.FormulaTransformationVisitor;
import org.sosy_lab.java_smt.api.Formula;
import org.sosy_lab.java_smt.api.FormulaType;
import org.sosy_lab.java_smt.api.FormulaType.ArrayFormulaType;
import org.sosy_lab.java_smt.api.FunctionDeclaration;
import org.sosy_lab.java_smt.api.FunctionDeclarationKind;

/**
 * This visitor transforms a formula to an ACSL expression. The visitor returns the input formula
 * unchanged, and provides the corresponding ACSL expression is available via a separate method
 * {@link #getAcslExpressionForFormula(Formula)}.
 *
 * <p>Variables (like "foo::x") that contain a scope (like function-name "foo") are replaced by
 * their unscoped name (like "x").
 */
public class FormulaToAcslVisitor extends FormulaTransformationVisitor {

  private static final String FUNCTION_NAME_SEPARATOR = "::";
  private final FormulaManagerView fmgr;
  private final MachineModel machineModel;
  final FileLocation DUMMY_LOC = FileLocation.DUMMY;

  private final Map<Formula, AcslAstNode> cache = new HashMap<>();

  FormulaToAcslVisitor(FormulaManagerView pFmgr, MachineModel pModel) {
    super(pFmgr);
    this.fmgr = pFmgr;
    this.machineModel = pModel;
  }

  private AcslTerm getTerm(Formula f) {
    AcslAstNode node =
        Preconditions.checkNotNull(cache.get(f), "No ACSL expression in cache for formula %s", f);

    Preconditions.checkArgument(
        node instanceof AcslTerm,
        "Expected ACSL term for formula %s, but got %s",
        f,
        node.getClass().getSimpleName());

    return (AcslTerm) node;
  }

  private AcslPredicate getPredicate(Formula f) {
    AcslAstNode node =
        Preconditions.checkNotNull(cache.get(f), "No ACSL expression in cache for formula %s", f);

    Preconditions.checkArgument(
        node instanceof AcslPredicate,
        "Expected ACSL predicate for formula %s, but got %s",
        f,
        node.getClass().getSimpleName());

    return (AcslPredicate) node;
  }

  @Override
  public Formula visitFreeVariable(Formula f, String name) {
    String variableNameFull = name;
    //    if (name.startsWith("*")) {
    //      variableNameFull = name;
    //    } else {
    //      variableNameFull =
    //          name.substring(
    //              0,
    //              name.indexOf('@') == -1
    //                  ? name.length()
    //                  : name.indexOf('@')); // TODO das vielleicht nicht...
    //    }
    List<String> parts = Splitter.on(FUNCTION_NAME_SEPARATOR).splitToList(variableNameFull);
    final String variableName = (parts.size() == 2) ? parts.get(1) : variableNameFull;
    AcslType acslType = getAcslType(f);

    if (fmgr.getFormulaType(f).isBooleanType()) {
      AcslPredicateDeclaration declaration =
          new AcslPredicateDeclaration(
              DUMMY_LOC,
              new AcslPredicateType(ImmutableList.of(), false),
              variableName,
              variableName,
              ImmutableList.of(),
              ImmutableList.of());

      cache.put(f, new AcslIdPredicate(DUMMY_LOC, declaration));
    } else {
      AcslSimpleDeclaration declaration =
          new AcslVariableDeclaration(
              DUMMY_LOC, false, acslType, variableName, variableName, variableNameFull);

      cache.put(f, new AcslIdTerm(DUMMY_LOC, declaration));
    }

    return f;
  }

  @Override
  public Formula visitConstant(Formula f, Object value) {
    AcslAstNode result =
        switch (value) {
          case Boolean b -> new AcslBooleanLiteralPredicate(DUMMY_LOC, b);
          case BigInteger i -> {
            FormulaType<?> type = fmgr.getFormulaType(f);

            BigInteger v = i;
            if (type.isBitvectorType()) {
              // TODO this is a simplification that can cause issues!
              //  There is currently no way to know if the bitvector used to be
              //  a signed or unsigned type in C. We assume it was signed and convert accordingly.
              int bitWidth = ((FormulaType.BitvectorType) type).getSize();
              v = toSigned(i, bitWidth);
            }

            yield new AcslIntegerLiteralTerm(DUMMY_LOC, AcslBuiltinLogicType.INTEGER, v);
          }
          case BigDecimal d -> new AcslRealLiteralTerm(DUMMY_LOC, AcslBuiltinLogicType.REAL, d);
          default ->
              throw new UnsupportedOperationException(
                  "Unsupported constant in SMT formula: " + value + " (" + value.getClass() + ")");
        };

    cache.put(f, result);
    return f;
  }

  @Override
  public Formula visitFunction(
      Formula f, List<Formula> newArgs, FunctionDeclaration<?> functionDeclaration) {

    AcslAstNode result =
        switch (functionDeclaration.getKind()) {
          case NOT ->
              new AcslUnaryPredicate(
                  DUMMY_LOC,
                  getPredicate(newArgs.getFirst()),
                  AcslUnaryPredicate.AcslUnaryExpressionOperator.NEGATION);
          case AND ->
              makeBinaryPredicate(newArgs, AcslBinaryPredicate.AcslBinaryPredicateOperator.AND);
          case OR ->
              makeBinaryPredicate(newArgs, AcslBinaryPredicate.AcslBinaryPredicateOperator.OR);
          case IMPLIES -> makeBinaryPredicate(newArgs, AcslBinaryPredicateOperator.IMPLICATION);

          case UMINUS, BV_NEG, FP_NEG ->
              new AcslUnaryTerm(
                  DUMMY_LOC,
                  getAcslType(f),
                  getTerm(newArgs.getFirst()),
                  AcslUnaryTermOperator.MINUS);

          case BV_NOT ->
              throw new UnsupportedOperationException(
                  "Bitwise complement is not currently an option in ACSL see Issue 1640");

          case BV_AND -> makeBinaryTerm(f, newArgs, AcslBinaryTermOperator.BINARY_AND);
          case BV_OR -> makeBinaryTerm(f, newArgs, AcslBinaryTermOperator.BINARY_OR);
          case BV_XOR -> makeBinaryTerm(f, newArgs, AcslBinaryTermOperator.BINARY_XOR);

          case ADD, BV_ADD, FP_ADD ->
              makeBinaryTerm(
                  f, newArgs, AcslBinaryTermOperator.PLUS, functionDeclaration.getKind());
          case SUB, BV_SUB, FP_SUB ->
              makeBinaryTerm(
                  f, newArgs, AcslBinaryTermOperator.MINUS, functionDeclaration.getKind());
          case MUL, BV_MUL, FP_MUL ->
              makeBinaryTerm(
                  f, newArgs, AcslBinaryTermOperator.MULTIPLY, functionDeclaration.getKind());
          case DIV, BV_SDIV, BV_UDIV, FP_DIV ->
              makeBinaryTerm(
                  f, newArgs, AcslBinaryTermOperator.DIVIDE, functionDeclaration.getKind());
          case MODULO, BV_SREM, BV_UREM ->
              makeBinaryTerm(f, newArgs, AcslBinaryTermOperator.MODULO);
          case BV_SHL -> makeBinaryTerm(f, newArgs, AcslBinaryTermOperator.SHIFT_LEFT);

          case EQ, BV_EQ, FP_EQ ->
              makeBinaryTermPredicate(
                  newArgs, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.EQUALS);
          case LT, BV_SLT, BV_ULT, FP_LT ->
              makeBinaryTermPredicate(
                  newArgs, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.LESS_THAN);
          case LTE, BV_SLE, BV_ULE, FP_LE ->
              makeBinaryTermPredicate(
                  newArgs, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.LESS_EQUAL);
          case GT, BV_SGT, BV_UGT, FP_GT ->
              makeBinaryTermPredicate(
                  newArgs, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.GREATER_THAN);
          case GTE, BV_SGE, BV_UGE, FP_GE ->
              makeBinaryTermPredicate(
                  newArgs, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.GREATER_EQUAL);

          case EQ_ZERO -> makeEqualsZero(newArgs.getFirst());
          case GTE_ZERO ->
              new AcslBinaryTermPredicate(
                  DUMMY_LOC,
                  getTerm(newArgs.getFirst()),
                  AcslIntegerLiteralTerm.ZERO,
                  AcslBinaryTermExpressionOperator.GREATER_EQUAL);

          case ITE ->
              new AcslTernaryTerm(
                  DUMMY_LOC,
                  getPredicate(newArgs.getFirst()),
                  getTerm(newArgs.get(1)),
                  getTerm(newArgs.get(2)));

          case FP_IS_ZERO -> makeEqualsZero(newArgs.getFirst());

          case FP_IS_NAN, FP_IS_INF, FP_ROUND_TO_INTEGRAL ->
              throw new UnsupportedOperationException("Not clear how to represent this in ACSL");

          case UF -> makeUninterpretedFunction(f, newArgs, functionDeclaration);

          case SELECT -> {
            AcslTerm original = getTerm(newArgs.get(1));
            AcslTerm simplified = simplifyArrayAddressCalculations(original);

            if (simplified != original) {
              yield simplified;
            }
            yield new AcslArraySubscriptTerm(
                DUMMY_LOC, getAcslType(f), getTerm(newArgs.getFirst()), getTerm(newArgs.get(1)));
          }
          case STORE ->
              new AcslBinaryTermPredicate(
                  DUMMY_LOC,
                  simplifyArrayAddressCalculations(getTerm(newArgs.get(1))),
                  getTerm(newArgs.get(2)),
                  AcslBinaryTermExpressionOperator.EQUALS);

          default ->
              throw new UnsupportedOperationException(
                  "Not clear how to represent function in ACSL. Kind: "
                      + functionDeclaration.getKind());
        };

    cache.put(f, result);
    return f;
  }

  private AcslTerm simplifyArrayAddressCalculations(AcslTerm pTerm) {
    if (pTerm instanceof AcslBinaryTerm bt && bt.getOperator() == AcslBinaryTermOperator.PLUS) {
      if (bt.getOperand1() instanceof AcslIdTerm arrayId
          && bt.getOperand2() instanceof AcslBinaryTerm indexbt
          && indexbt.getOperator() == AcslBinaryTermOperator.MULTIPLY) {
        if (indexbt.getOperand1() instanceof AcslIntegerLiteralTerm intLit
            && intLit.getValue().equals(BigInteger.valueOf(machineModel.getSizeofPtr()))) {
          return new AcslArraySubscriptTerm(
              DUMMY_LOC,
              new AcslPointerType(arrayId.getExpressionType()),
              arrayId,
              indexbt.getOperand2());
        }
      }
    }
    return pTerm; // no simplification possible
  }

  /**
   * This method provides access to the Acsl expression (as String) of the visited formula. The
   * method can be used to query Acsl expressions for all sub-formulas.
   *
   * @return the Acsl expression of a visited formula, or NULL, if the formula (or sub-formula) was
   *     not yet visited.
   */
  public AcslAstNode getAcslExpressionForFormula(Formula f) {
    return cache.get(f);
  }

  // Helpers:
  private AcslTerm makeBinaryTerm(
      Formula f,
      List<Formula> args,
      AcslBinaryTermOperator operator,
      FunctionDeclarationKind kind) {

    // skip first argument for FP operations, it represents the rounding-mode.
    int offset = kind.name().startsWith("FP_") ? 1 : 0;

    return new AcslBinaryTerm(
        DUMMY_LOC,
        getAcslType(f),
        getTerm(args.get(offset)),
        getTerm(args.get(offset + 1)),
        operator);
  }

  private AcslTerm makeBinaryTerm(Formula f, List<Formula> args, AcslBinaryTermOperator operator) {

    return new AcslBinaryTerm(
        DUMMY_LOC, getAcslType(f), getTerm(args.getFirst()), getTerm(args.get(1)), operator);
  }

  private AcslPredicate makeBinaryTermPredicate(
      List<Formula> args, AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator operator) {

    // Special case: for array store we see formulas like (= *int@x (store ...)) where store itself
    // creates the relevant ACSL predicates
    if (operator == AcslBinaryTermExpressionOperator.EQUALS
        && getTerm(args.getFirst()) instanceof AcslIdTerm
        && getTerm(args.getFirst()).toString().startsWith("*int@")) {
      return getPredicate(args.get(1));
    }

    return new AcslBinaryTermPredicate(
        DUMMY_LOC, getTerm(args.getFirst()), getTerm(args.get(1)), operator);
  }

  private AcslPredicate makeBinaryPredicate(
      List<Formula> args, AcslBinaryPredicate.AcslBinaryPredicateOperator operator) {
    return new AcslBinaryPredicate(
        DUMMY_LOC, getPredicate(args.getFirst()), getPredicate(args.get(1)), operator);
  }

  private AcslPredicate makeEqualsZero(Formula operand) {
    return new AcslBinaryTermPredicate(
        DUMMY_LOC,
        getTerm(operand),
        AcslIntegerLiteralTerm.ZERO,
        AcslBinaryTermPredicate.AcslBinaryTermExpressionOperator.EQUALS);
  }

  private AcslAstNode makeUninterpretedFunction(
      Formula f, List<Formula> args, FunctionDeclaration<?> declaration) {

    // Try to deal with special CPAchecker-internal UFs see FormulaToCExpressionVisitor
    return switch (declaration.getName()) {
      case "_&_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.BINARY_AND);
      case "_!!_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.BINARY_OR);
      case "_^_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.BINARY_XOR);
      case "_<<_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.SHIFT_LEFT);
      case "_>>_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.SHIFT_RIGHT);
      case "_%_" -> makeBinaryTerm(f, args, AcslBinaryTermOperator.MODULO);
      case "_~_" ->
          throw new UnsupportedOperationException(
              "Bitwise complement is not currently an option in ACSL see Issue 1640");
      default -> {
        ImmutableList<AcslType> parameterTypes =
            args.stream().map(this::getAcslType).collect(ImmutableList.toImmutableList());

        ImmutableList.Builder<AcslParameterDeclaration> parameterBuilder = ImmutableList.builder();
        for (int i = 0; i < parameterTypes.size(); i++) {
          parameterBuilder.add(
              new AcslParameterDeclaration(DUMMY_LOC, parameterTypes.get(i), "param" + i));
        }
        ImmutableList<AcslParameterDeclaration> parameters = parameterBuilder.build();

        // TODO, what if it is a predicate, not a term (for now lets hope this is not the case)
        ImmutableList<AcslTerm> argumentTerms =
            args.stream().map(this::getTerm).collect(ImmutableList.toImmutableList());

        AcslType returnType = getAcslType(declaration.getType());

        if (fmgr.getFormulaType(f).isBooleanType()) { // Predicate
          AcslPredicateDeclaration predicateDeclaration =
              new AcslPredicateDeclaration(
                  DUMMY_LOC,
                  new AcslPredicateType(parameterTypes, false),
                  declaration.getName(),
                  declaration.getName(),
                  ImmutableList.of(),
                  parameters);

          yield new AcslPredicateApplicationPredicate(
              DUMMY_LOC, predicateDeclaration, argumentTerms);
        } else { // Function
          AcslFunctionDeclaration functionDeclaration =
              new AcslFunctionDeclaration(
                  DUMMY_LOC,
                  new AcslFunctionType(returnType, parameterTypes, false),
                  declaration.getName(),
                  declaration.getName(),
                  ImmutableList.of(),
                  parameters);

          AcslIdTerm functionName = new AcslIdTerm(DUMMY_LOC, functionDeclaration);

          yield new AcslFunctionCallTerm(
              DUMMY_LOC, returnType, functionName, argumentTerms, functionDeclaration);
        }
      }
    };
  }

  private AcslType getAcslType(Formula f) {
    FormulaType<?> type = fmgr.getFormulaType(f);
    return getAcslType(type);
  }

  private AcslType getAcslType(FormulaType<?> type) {

    if (type.isBooleanType()) {
      return AcslBuiltinLogicType.BOOLEAN;
    }
    if (type.isIntegerType()) {
      return AcslBuiltinLogicType.INTEGER;
    }
    if (type.isRationalType()) {
      return AcslBuiltinLogicType.REAL;
    }
    if (type.isBitvectorType()) {
      return new AcslCType(
          new CSimpleType(
              CTypeQualifiers.NONE,
              CBasicType.INT,
              false,
              false,
              true,
              false,
              false,
              false,
              false));
    }
    if (type.isArrayType()) {
      AcslType elementType = getAcslType(((ArrayFormulaType<?, ?>) type).getElementType());
      return new AcslPointerType(elementType);
    }
    throw new UnsupportedOperationException("Cannot convert formula type to ACSL type: " + type);
  }

  private BigInteger toSigned(BigInteger value, int bitWidth) {
    BigInteger maxValue = BigInteger.ONE.shiftLeft(bitWidth);
    if (value.compareTo(maxValue.shiftRight(1)) >= 0) {
      return value.subtract(maxValue);
    }
    return value;
  }
}
