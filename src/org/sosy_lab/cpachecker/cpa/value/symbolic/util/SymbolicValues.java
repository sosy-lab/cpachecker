// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.value.symbolic.util;

import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.BinarySymbolicExpression;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.ConstantSymbolicExpression;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.SymbolicIdentifier;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.SymbolicValue;
import org.sosy_lab.cpachecker.cpa.value.symbolic.type.UnarySymbolicExpression;
import org.sosy_lab.cpachecker.cpa.value.type.BooleanValue;
import org.sosy_lab.cpachecker.cpa.value.type.NumericValue;
import org.sosy_lab.cpachecker.cpa.value.type.Value;
import org.sosy_lab.cpachecker.util.floatingpoint.FloatValue;
import org.sosy_lab.cpachecker.util.states.MemoryLocation;
import org.sosy_lab.java_smt.api.FloatingPointNumber;
import org.sosy_lab.java_smt.api.Model.ValueAssignment;

/** Util class for {@link SymbolicValue}. */
public class SymbolicValues {

  private static final SymbolicIdentifierLocator identifierLocator =
      SymbolicIdentifierLocator.getInstance();

  /**
   * Returns whether the given constraints represent the same C code (string wise). This is the case
   * if two constraints are completely equal after replacing symbolic expressions with the program
   * variables they represent.
   *
   * <p>Example: <code>{@code s1 < 5}</code> is equal to <code>{@code s2 + 2 < 5}</code> in respect
   * to its meaning with <code>s1</code> and <code>s2</code> being symbolic identifiers, if both
   * constraints represent <code>{@code a < 5}</code> with <code>a</code> being a program variable.
   *
   * @param pValue1 the first symbolic value
   * @param pValue2 the second symbolic value
   * @return <code>true</code> if both symbolic values represent the same C code
   */
  public static boolean representSameCCodeExpression(
      final SymbolicValue pValue1, final SymbolicValue pValue2) {

    if (pValue1.getClass() != pValue2.getClass()) {
      final Optional<MemoryLocation> val1RepLoc = pValue1.getRepresentedLocation();
      final Optional<MemoryLocation> val2RepLoc = pValue2.getRepresentedLocation();

      return (val1RepLoc.isPresent() || val2RepLoc.isPresent()) && val1RepLoc.equals(val2RepLoc);
    }

    final Optional<MemoryLocation> maybeRepLocVal1 = pValue1.getRepresentedLocation();
    final Optional<MemoryLocation> maybeRepLocVal2 = pValue2.getRepresentedLocation();

    if (maybeRepLocVal1.isPresent() || maybeRepLocVal2.isPresent()) {
      return maybeRepLocVal1.equals(maybeRepLocVal2);
    }
    assert maybeRepLocVal1.equals(maybeRepLocVal2);

    switch (pValue1) {
      case SymbolicIdentifier _, ConstantSymbolicExpression _ -> {
        assert pValue2 instanceof SymbolicIdentifier
            || pValue2 instanceof ConstantSymbolicExpression;

        return maybeRepLocVal1.equals(maybeRepLocVal2);
      }
      case UnarySymbolicExpression unarySymbolicExpression -> {
        assert pValue2 instanceof UnarySymbolicExpression;

        final SymbolicValue val1Op = unarySymbolicExpression.getOperand();
        final SymbolicValue val2Op = ((UnarySymbolicExpression) pValue2).getOperand();

        return representSameCCodeExpression(val1Op, val2Op);
      }
      case BinarySymbolicExpression binarySymbolicExpression -> {
        assert pValue2 instanceof BinarySymbolicExpression;

        final SymbolicValue val1Op1 = binarySymbolicExpression.getOperand1();
        final SymbolicValue val1Op2 = binarySymbolicExpression.getOperand2();
        final SymbolicValue val2Op1 = ((BinarySymbolicExpression) pValue2).getOperand1();
        final SymbolicValue val2Op2 = ((BinarySymbolicExpression) pValue2).getOperand2();

        return representSameCCodeExpression(val1Op1, val2Op1)
            && representSameCCodeExpression(val1Op2, val2Op2);
      }
      default -> throw new AssertionError("Unhandled symbolic value type " + pValue1.getClass());
    }
  }

  public static boolean representSameSymbolicMeaning(
      final SymbolicValue pValue1, final SymbolicValue pValue2) {

    if (pValue1.getClass() != pValue2.getClass()) {
      return false;
    }

    return switch (pValue1) {
      case SymbolicIdentifier symbolicIdentifier -> {
        assert pValue2 instanceof SymbolicIdentifier;
        yield symbolicIdentifier.getId() == ((SymbolicIdentifier) pValue2).getId();
      }
      case ConstantSymbolicExpression constantSymbolicExpression -> {
        assert pValue2 instanceof ConstantSymbolicExpression;
        final Value innerVal1 = constantSymbolicExpression.getValue();
        final Value innerVal2 = ((ConstantSymbolicExpression) pValue2).getValue();
        if (innerVal1 instanceof SymbolicValue symVal1
            && innerVal2 instanceof SymbolicValue symVal2) {
          yield representSameSymbolicMeaning(symVal1, symVal2);

        } else {
          yield innerVal1.equals(innerVal2);
        }
      }
      case UnarySymbolicExpression unarySymbolicExpression -> {
        assert pValue2 instanceof UnarySymbolicExpression;
        final SymbolicValue val1Op = unarySymbolicExpression.getOperand();
        final SymbolicValue val2Op = ((UnarySymbolicExpression) pValue2).getOperand();
        yield representSameSymbolicMeaning(val1Op, val2Op);
      }
      case BinarySymbolicExpression binarySymbolicExpression -> {
        assert pValue2 instanceof BinarySymbolicExpression;
        final SymbolicValue val1Op1 = binarySymbolicExpression.getOperand1();
        final SymbolicValue val1Op2 = binarySymbolicExpression.getOperand2();
        final SymbolicValue val2Op1 = ((BinarySymbolicExpression) pValue2).getOperand1();
        final SymbolicValue val2Op2 = ((BinarySymbolicExpression) pValue2).getOperand2();
        yield representSameSymbolicMeaning(val1Op1, val2Op1)
            && representSameSymbolicMeaning(val1Op2, val2Op2);
      }
      default -> throw new AssertionError("Unhandled symbolic value type " + pValue1.getClass());
    };
  }

  public static Collection<SymbolicIdentifier> getContainedSymbolicIdentifiers(
      final SymbolicValue pValue) {
    return pValue.accept(identifierLocator);
  }

  public static Collection<SymbolicIdentifier> getContainedSymbolicIdentifiers(
      final Collection<? extends SymbolicValue> pValues) {
    Collection<SymbolicIdentifier> ret = new HashSet<>();

    for (SymbolicValue v : pValues) {
      ret.addAll(getContainedSymbolicIdentifiers(v));
    }

    return ret;
  }

  public static boolean isSymbolicTerm(String pTerm) {
    // TODO: is it valid to get the variable name? use the visitor instead?
    return SymbolicIdentifier.Converter.getInstance().isSymbolicEncoding(pTerm);
  }

  /**
   * Converts the given String encoding of a {@link SymbolicIdentifier} to the corresponding <code>
   * SymbolicIdentifier</code>.
   *
   * @param pTerm a <code>String</code> encoding of a <code>SymbolicIdentifier</code>
   * @return the <code>SymbolicIdentifier</code> representing the given encoding
   * @throws IllegalArgumentException if given String does not match the expected String encoding
   */
  public static SymbolicIdentifier convertTermToSymbolicIdentifier(String pTerm)
      throws IllegalArgumentException {
    return SymbolicIdentifier.Converter.getInstance().convertToIdentifier(pTerm);
  }

  /**
   * Converts the given String encoding of a {@link SymbolicIdentifier} to the corresponding <code>
   * SymbolicIdentifier but with {@link MemoryLocation} being null.</code>.
   *
   * @param pTerm a <code>String</code> encoding of a <code>SymbolicIdentifier</code>
   * @return the <code>SymbolicIdentifier</code> representing the given encoding
   * @throws IllegalArgumentException if given String does not match the expected String encoding
   */
  public static SymbolicIdentifier convertTermToSymbolicIdentifierWithoutMemLoc(String pTerm)
      throws IllegalArgumentException {
    return SymbolicIdentifier.Converter.getInstance().convertToIdentifierWithoutMemLoc(pTerm);
  }

  public static Value convertToValue(ValueAssignment assignment) {
    Object value = assignment.getValue();
    switch (value) {
      case Number number -> {
        return new NumericValue(number);
      }
      case FloatingPointNumber floatingPointNumber -> {
        // Unlike other numbers, the value of a floating-point formula does not implement Number.
        return new NumericValue(FloatValue.fromFloatingPointNumber(floatingPointNumber));
      }
      case Boolean b -> {
        return BooleanValue.valueOf(b);
      }
      default -> throw new AssertionError("Unexpected value " + value);
    }
  }
}
