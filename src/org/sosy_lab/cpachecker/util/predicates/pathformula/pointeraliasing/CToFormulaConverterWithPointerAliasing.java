// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Verify.verifyNotNull;
import static org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.CTypeUtils.checkIsSimplified;
import static org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.CTypeUtils.isSimpleType;

import com.google.common.base.Preconditions;
import com.google.common.collect.HashMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multimap;
import com.google.common.collect.Sets;
import java.io.PrintStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.common.log.LogManagerWithoutDuplicates;
import org.sosy_lab.cpachecker.cfa.KnownFunctionBehavior;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.c.CArraySubscriptExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CAssignment;
import org.sosy_lab.cpachecker.cfa.ast.c.CCastExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CCharLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpressionAssignmentStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CFieldReference;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCallExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializer;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerList;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializers;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CLeftHandSide;
import org.sosy_lab.cpachecker.cfa.ast.c.CParameterDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CRightHandSide;
import org.sosy_lab.cpachecker.cfa.ast.c.CRightHandSideVisitor;
import org.sosy_lab.cpachecker.cfa.ast.c.CSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CStringLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CTypeIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CTypeIdExpression.TypeIdOperator;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CDeclarationEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CFunctionCallEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CFunctionEntryNode;
import org.sosy_lab.cpachecker.cfa.model.c.CFunctionSummaryEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CReturnStatementEdge;
import org.sosy_lab.cpachecker.cfa.simplification.ExpressionSimplificationVisitor;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.cfa.types.Type;
import org.sosy_lab.cpachecker.cfa.types.c.CArrayType;
import org.sosy_lab.cpachecker.cfa.types.c.CBasicType;
import org.sosy_lab.cpachecker.cfa.types.c.CBitFieldType;
import org.sosy_lab.cpachecker.cfa.types.c.CComplexType.ComplexTypeKind;
import org.sosy_lab.cpachecker.cfa.types.c.CCompositeType;
import org.sosy_lab.cpachecker.cfa.types.c.CCompositeType.CCompositeTypeMemberDeclaration;
import org.sosy_lab.cpachecker.cfa.types.c.CDefaults;
import org.sosy_lab.cpachecker.cfa.types.c.CFunctionType;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.cfa.types.c.CPointerType;
import org.sosy_lab.cpachecker.cfa.types.c.CSimpleType;
import org.sosy_lab.cpachecker.cfa.types.c.CType;
import org.sosy_lab.cpachecker.cfa.types.c.CTypeQualifiers;
import org.sosy_lab.cpachecker.cfa.types.c.CTypes;
import org.sosy_lab.cpachecker.cfa.types.c.CVoidType;
import org.sosy_lab.cpachecker.core.AnalysisDirection;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.exceptions.UnsupportedCodeException;
import org.sosy_lab.cpachecker.util.BuiltinAtomicFunctions;
import org.sosy_lab.cpachecker.util.predicates.pathformula.ErrorConditions;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMap.SSAMapBuilder;
import org.sosy_lab.cpachecker.util.predicates.pathformula.SSAMapMerger.MergeResult;
import org.sosy_lab.cpachecker.util.predicates.pathformula.ctoformula.Constraints;
import org.sosy_lab.cpachecker.util.predicates.pathformula.ctoformula.CtoFormulaConverter;
import org.sosy_lab.cpachecker.util.predicates.pathformula.ctoformula.IsRelevantWithHavocAbstractionVisitor;
import org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.AssignmentHandler.SliceAssignment;
import org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.AssignmentOptions.ConversionType;
import org.sosy_lab.cpachecker.util.predicates.pathformula.pointeraliasing.PointerTargetSetBuilder.RealPointerTargetSetBuilder;
import org.sosy_lab.cpachecker.util.predicates.smt.ArrayFormulaManagerView;
import org.sosy_lab.cpachecker.util.predicates.smt.BooleanFormulaManagerView;
import org.sosy_lab.cpachecker.util.predicates.smt.FormulaManagerView;
import org.sosy_lab.cpachecker.util.variableclassification.VariableClassification;
import org.sosy_lab.java_smt.api.ArrayFormula;
import org.sosy_lab.java_smt.api.BitvectorFormula;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.Formula;
import org.sosy_lab.java_smt.api.FormulaType;

@SuppressWarnings("OvershadowingSubclassFields")
public class CToFormulaConverterWithPointerAliasing extends CtoFormulaConverter {

  // Overrides just for visibility in other classes of this package

  @SuppressWarnings("hiding")
  final LogManagerWithoutDuplicates logger = super.logger;

  @SuppressWarnings("hiding")
  final FormulaManagerView fmgr = super.fmgr;

  @SuppressWarnings("hiding")
  final BooleanFormulaManagerView bfmgr = super.bfmgr;

  @SuppressWarnings("hiding")
  final MachineModel machineModel = super.machineModel;

  @SuppressWarnings("hiding")
  final ShutdownNotifier shutdownNotifier = super.shutdownNotifier;

  @SuppressWarnings("hiding")
  final AnalysisDirection direction = super.direction;

  /**
   * Functions that the forward direction encodes but the backward direction cannot encode yet:
   *
   * <ul>
   *   <li>{@code strcpy} is encoded as knowledge that later comparisons use, but the backward
   *       direction visits these comparisons first.
   *   <li>Atomic builtins that read and write their target have several effects on the same edge,
   *       which the backward direction would have to encode in reverse order.
   * </ul>
   */
  private static final ImmutableSet<String> UNSUPPORTED_BACKWARD_FUNCTIONS =
      ImmutableSet.<String>builder()
          .add("strcpy")
          .addAll(BuiltinAtomicFunctions.getReadModifyWriteFunctionNames())
          .build();

  private final @Nullable ArrayFormulaManagerView afmgr;
  final TypeHandlerWithPointerAliasing typeHandler;
  final PointerTargetSetManager ptsMgr;

  final FormulaType<?> voidPointerFormulaType;
  final Formula nullPointer;
  private MemoryRegionManager regionMgr;

  public CToFormulaConverterWithPointerAliasing(
      final CFormulaEncodingWithPointerAliasingOptions pOptions,
      final FormulaManagerView formulaManagerView,
      final MachineModel pMachineModel,
      final Optional<VariableClassification> pVariableClassification,
      final LogManager logger,
      final ShutdownNotifier pShutdownNotifier,
      final TypeHandlerWithPointerAliasing pTypeHandler,
      final AnalysisDirection pDirection) {
    super(
        pOptions,
        formulaManagerView,
        pMachineModel,
        pVariableClassification,
        logger,
        pShutdownNotifier,
        pTypeHandler,
        pDirection);

    if (pDirection == AnalysisDirection.BACKWARD) {
      logger.log(
          Level.WARNING,
          "Support for pointer aliasing is a work-in-progress feature for backward analysis");
    }

    variableClassification = pVariableClassification;
    options = pOptions;
    typeHandler = pTypeHandler;

    if (options.useMemoryRegions()) {
      // create BnB regions here
      // get referenced fields and addressed fields from variable classification
      // use aliasingTypeHandler to simplify types
      regionMgr = buildBnBMemoryRegions();
    } else {
      // if !useMemoryRegions then create default regions - all in one for each type
      regionMgr = new DefaultRegionManager(pTypeHandler);
    }

    ptsMgr =
        new PointerTargetSetManager(this, options, fmgr, typeHandler, shutdownNotifier, regionMgr);
    afmgr = options.useArraysForHeap() ? fmgr.getArrayFormulaManager() : null;

    voidPointerFormulaType = typeHandler.getPointerType();
    nullPointer = fmgr.makeNumber(voidPointerFormulaType, 0);
  }

  private MemoryRegionManager buildBnBMemoryRegions() {
    if (!variableClassification.isPresent()) {
      return new BnBRegionManager(variableClassification, ImmutableListMultimap.of(), typeHandler);
    }
    VariableClassification var = variableClassification.orElseThrow();
    Multimap<CCompositeType, String> relevant = var.getRelevantFields();
    Multimap<CCompositeType, String> addressed = var.getAddressedFields();

    Multimap<CType, String> bnb = HashMultimap.create();
    for (Map.Entry<CCompositeType, String> p : relevant.entries()) {
      if (!addressed.containsEntry(p.getKey(), p.getValue())) {
        CType type = typeHandler.simplifyType(p.getKey());
        bnb.put(type, p.getValue());
      }
    }
    return new BnBRegionManager(
        variableClassification, ImmutableListMultimap.copyOf(bnb), typeHandler);
  }

  static String getFieldAccessName(
      final String base, final CCompositeTypeMemberDeclaration member) {
    return base + FIELD_NAME_SEPARATOR + member.getName();
  }

  static String getFieldAccessName(final String base, final CFieldReference fieldAccess) {
    return base + FIELD_NAME_SEPARATOR + fieldAccess.getFieldName();
  }

  /**
   * Creates a formula for the base address of a term.
   *
   * @param address The formula to create a base address for.
   * @return The base address for the formula.
   */
  Formula makeBaseAddressOfTerm(final Formula address) {
    if (options.useHavocAbstraction()) {
      return bfmgr.makeBoolean(true);
    }
    return ptsMgr.makePointerDereference("__BASE_ADDRESS_OF__", voidPointerFormulaType, address);
  }

  /**
   * Create a formula for an address of a base (a memory location).
   *
   * @param base The memory location
   * @param baseType The type of the memory location (not the type of the pointer to it)
   */
  Formula makeBaseAddress(final PointerBase base, final CType baseType) {
    return makeConstant(base.formulaEncoding(), CTypeUtils.getBaseType(baseType));
  }

  /**
   * Checks if a variable is only found with a single type.
   *
   * @param name The name of the variable.
   * @param type The type of the variable.
   * @param ssaSavedType The type of the variable as saved in the SSA map.
   */
  @Override
  protected void checkSsaSavedType(
      final String name, final CType type, final @Nullable CType ssaSavedType) {
    if (ssaSavedType != null && !ssaSavedType.equals(type)) {
      checkIsSimplified(ssaSavedType);
      checkIsSimplified(type);
      logger.logf(
          Level.FINEST,
          "Variable %s was found with multiple types! (Type1: %s, Type2: %s)",
          name,
          ssaSavedType,
          type);
    }
  }

  @Override
  public BooleanFormula makeSsaUpdateTerm(
      final String symbolName,
      final Type pSymbolType,
      final int oldIndex,
      final int newIndex,
      final PointerTargetSet pts)
      throws InterruptedException {
    checkArgument(oldIndex > 0 && newIndex > oldIndex);
    CType symbolType = (CType) pSymbolType;

    if (TypeHandlerWithPointerAliasing.isPointerAccessSymbol(symbolName)) {
      if (!options.useMemoryRegions()) {
        assert symbolName.equals(typeHandler.getPointerAccessNameForType(symbolType));
      } else {
        // TODO: find a better assertion for the memory regions case
      }
      if (options.useArraysForHeap()) {
        return makeSsaArrayMerger(symbolName, symbolType, oldIndex, newIndex);
      } else {
        return makeSsaUFMerger(symbolName, symbolType, oldIndex, newIndex, pts);
      }
    }
    return super.makeSsaUpdateTerm(symbolName, symbolType, oldIndex, newIndex, pts);
  }

  private BooleanFormula makeSsaArrayMerger(
      final String pFunctionName,
      final CType pReturnType,
      final int pOldIndex,
      final int pNewIndex) {

    final FormulaType<?> returnFormulaType = getFormulaTypeFromType(pReturnType);
    final ArrayFormula<?, ?> newArray =
        afmgr.makeArray(pFunctionName, pNewIndex, voidPointerFormulaType, returnFormulaType);
    final ArrayFormula<?, ?> oldArray =
        afmgr.makeArray(pFunctionName, pOldIndex, voidPointerFormulaType, returnFormulaType);
    return fmgr.makeEqual(newArray, oldArray);
  }

  private BooleanFormula makeSsaUFMerger(
      final String functionName,
      final CType returnType,
      final int oldIndex,
      final int newIndex,
      final PointerTargetSet pts)
      throws InterruptedException {

    final FormulaType<?> returnFormulaType = getFormulaTypeFromType(returnType);

    if (options.useQuantifiersOnArrays()) {
      Formula counter =
          fmgr.makeVariableWithoutSSAIndex(voidPointerFormulaType, functionName + "__counter");
      return fmgr.getQuantifiedFormulaManager()
          .forall(
              counter,
              makeRetentionConstraint(
                  functionName, oldIndex, newIndex, returnFormulaType, counter));
    }

    List<BooleanFormula> result = new ArrayList<>();
    for (final PointerTarget target : pts.getAllTargets(functionName)) {
      shutdownNotifier.shutdownIfNecessary();
      final Formula targetAddress = makeFormulaForTarget(target);
      result.add(
          makeRetentionConstraint(
              functionName, oldIndex, newIndex, returnFormulaType, targetAddress));
    }

    return bfmgr.and(result);
  }

  /**
   * Checks, whether a given variable has an SSA index or not.
   *
   * @param name The name of the variable.
   * @param type The type of the variable.
   * @param ssa The SSA map.
   * @return Whether a given variable has an SSA index or not.
   */
  boolean hasIndex(final String name, final CType type, final SSAMapBuilder ssa) {
    checkSsaSavedType(name, type, (CType) ssa.getType(name));
    return ssa.getIndex(name) > 0;
  }

  /**
   * Returns a formula for a dereference.
   *
   * @param type The type of the variable.
   * @param address The address formula of the variable that will be dereferenced.
   * @param ssa The SSA map.
   * @param errorConditions Additional error conditions.
   * @return A formula for the dereference of the variable.
   */
  Formula makeDereference(
      CType type,
      final Formula address,
      final SSAMapBuilder ssa,
      final ErrorConditions errorConditions,
      final MemoryRegion region) {
    if (errorConditions.isEnabled()) {
      errorConditions.addInvalidDerefCondition(fmgr.makeEqual(address, nullPointer));
      errorConditions.addInvalidDerefCondition(
          fmgr.makeLessThan(address, makeBaseAddressOfTerm(address), false));
    }
    return makeSafeDereference(type, address, ssa, region);
  }

  /**
   * Returns a formula for a safe dereference.
   *
   * @param type The type of the variable.
   * @param address The address formula of the variable that will be dereferenced.
   * @param ssa The SSA map.
   * @return A formula for a safe dereference of a variable.
   */
  Formula makeSafeDereference(
      CType type, final Formula address, final SSAMapBuilder ssa, final MemoryRegion region) {
    checkIsSimplified(type);
    final String ufName = regionMgr.getPointerAccessName(region);
    final int index = getExistingOrNewIndex(ufName, type, ssa);
    final FormulaType<?> returnType = getFormulaTypeFromType(type);
    return ptsMgr.makePointerDereference(ufName, returnType, index, address);
  }

  /**
   * Returns the value of a bit field given the value of its declared type at its address.
   *
   * @param value The value of the declared type of the bit field at its address.
   * @param bitFieldOffset The bit of this value at which the bit field starts.
   * @param bitFieldType The type of the bit field.
   * @return The value of the bit field.
   */
  Formula makeBitFieldValue(
      final Formula value, final int bitFieldOffset, final CType bitFieldType) {
    final CType declaredType = ((CBitFieldType) bitFieldType.getCanonicalType()).getType();
    final long bitSize = typeHandler.getExactBitSizeof(bitFieldType);
    checkArgument(
        bitFieldOffset + bitSize <= typeHandler.getExactBitSizeof(declaredType),
        "Bit field of type %s at bit %s does not fit into its declared type",
        bitFieldType,
        bitFieldOffset);
    final BitvectorFormula bits =
        verifyNotNull(makeValueReinterpretationToBitvector(declaredType, value));
    final int lsb = bitFieldOffset;
    final int msb = Math.toIntExact(lsb + bitSize - 1);
    return verifyNotNull(
        makeValueReinterpretationFromBitvector(
            bitFieldType, fmgr.getBitvectorFormulaManager().extract(bits, msb, lsb)));
  }

  Formula makeFormulaForTarget(final PointerTarget target) {
    return fmgr.makePlus(
        fmgr.makeVariableWithoutSSAIndex(voidPointerFormulaType, target.base().formulaEncoding()),
        fmgr.makeNumber(voidPointerFormulaType, target.offset()));
  }

  BooleanFormula makeRetentionConstraint(
      final String targetName,
      final int oldIndex,
      final int newIndex,
      final FormulaType<?> type,
      final Formula targetAddress) {
    return fmgr.assignment(
        ptsMgr.makePointerDereference(targetName, type, newIndex, targetAddress),
        ptsMgr.makePointerDereference(targetName, type, oldIndex, targetAddress));
  }

  /**
   * Whether a variable is always encoded via its address, even if the pointer-target set does not
   * contain its base.
   *
   * <p>Backward construction reaches the uses of a variable before the place where its address is
   * taken, so the pointer-target set need not know the base yet. Writes through a pointer would
   * then not affect the variable. Always using the aliased location of an addressed variable avoids
   * this.
   */
  boolean isAlwaysAliased(CSimpleDeclaration pDeclaration) {
    if (direction != AnalysisDirection.BACKWARD) {
      return false;
    }
    return switch (pDeclaration) {
      case CDeclaration declaration -> isAddressedVariable(declaration);
      case CParameterDeclaration parameter ->
          isAddressedVariable(parameter.asVariableDeclaration());
      default -> false;
    };
  }

  /**
   * Checks, whether a variable declaration is addressed or not.
   *
   * @param var The variable declaration to check.
   * @return Whether the variable declaration is addressed or not.
   */
  private boolean isAddressedVariable(CDeclaration var) {
    return !variableClassification.isPresent()
        || variableClassification
            .orElseThrow()
            .getAddressedVariables()
            .contains(var.getQualifiedName());
  }

  /**
   * Declares a shared base on a declaration.
   *
   * @param declaration The declaration.
   * @param originalDeclaration the declaration used to determine if the base corresponds to a
   *     function parameter (needed to distinguish real (non-moving) arrays from pointers)
   * @param constraints Additional constraints.
   * @param pts The underlying pointer target set.
   */
  private void declareSharedBase(
      final CDeclaration declaration,
      final CSimpleDeclaration originalDeclaration,
      final CFAEdge edge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException {
    assert declaration.getType().equals(originalDeclaration.getType());
    CType type = typeHandler.getSimplifiedType(declaration);
    CType decayedType = typeHandler.getSimplifiedType(originalDeclaration);
    if (originalDeclaration instanceof CParameterDeclaration && decayedType instanceof CArrayType) {
      decayedType = new CPointerType(CTypeQualifiers.NONE, ((CArrayType) decayedType).getType());
    }
    Formula size;
    if (decayedType.isIncomplete()) {
      size = null;
    } else {
      size = getSizeExpression(decayedType, edge, function, ssa, pts, constraints, errorConditions);
    }

    PointerBase base = new PointerBase(declaration);
    if (CTypeUtils.containsArray(type, originalDeclaration)) {
      pts.addNextBaseAddressConstraints(base, type, size, false, constraints);
      pts.addBase(base, type);

    } else if (isAddressedVariable(declaration) || !CTypeUtils.isSimpleType(decayedType)) {
      pts.addNextBaseAddressConstraints(base, type, size, false, constraints);
      if (options.useConstraintOptimization()) {
        pts.prepareBase(base, type);
      } else {
        pts.addBase(base, type);
      }
    }
  }

  Formula getSizeExpression(
      final CType type,
      final CFAEdge edge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException {

    if (type.hasKnownConstantSize()) {
      // shortcut for common case instead of using visitor in else branch
      return fmgr.makeNumber(voidPointerFormulaType, typeHandler.getExactSizeof(type));
    } else {
      return buildTerm(
          new CTypeIdExpression(
              FileLocation.DUMMY, CNumericTypes.SIZE_T, TypeIdOperator.SIZEOF, type),
          edge,
          function,
          ssa,
          pts,
          constraints,
          errorConditions);
    }
  }

  /**
   * Adds constraints for the value import.
   *
   * @param address A formula for the current address.
   * @param base The variable as memory region.
   * @param baseType The type of the base of the variable.
   * @param fields A list of fields of the composite type.
   * @param ssa The SSA map.
   * @param constraints Additional constraints.
   */
  void addValueImportConstraints(
      final Formula address,
      final PointerBase base,
      final CType baseType,
      final List<CompositeField> fields,
      final SSAMapBuilder ssa,
      final Constraints constraints,
      @Nullable final MemoryRegion region) {

    assert !CTypeUtils.containsArrayOutsideFunctionParameter(baseType)
        : "Array access can't be encoded as a variable";

    if (baseType instanceof CCompositeType compositeType) {
      assert compositeType.getKind() != ComplexTypeKind.ENUM
          : "Enums are not composite: " + compositeType;
      for (final CCompositeTypeMemberDeclaration memberDeclaration : compositeType.getMembers()) {
        final OptionalLong offset = typeHandler.getOffset(compositeType, memberDeclaration);
        if (!offset.isPresent()) {
          continue; // TODO this loses values of bit fields that do not fit into a cell
        }
        final CType memberType = typeHandler.getSimplifiedType(memberDeclaration);
        final PointerBase newBase =
            new PointerBase(getFieldAccessName(base.name(), memberDeclaration));
        if (isRelevantField(compositeType, memberDeclaration)) {
          fields.add(CompositeField.of(compositeType, memberDeclaration));
          MemoryRegion newRegion = regionMgr.makeMemoryRegion(compositeType, memberDeclaration);
          if (memberType instanceof CBitFieldType) {
            addBitFieldValueImportConstraint(
                address,
                offset.orElseThrow(),
                newBase,
                compositeType,
                memberDeclaration,
                newRegion,
                ssa,
                constraints);
            continue;
          }
          addValueImportConstraints(
              fmgr.makePlus(address, fmgr.makeNumber(voidPointerFormulaType, offset.orElseThrow())),
              newBase,
              memberType,
              fields,
              ssa,
              constraints,
              newRegion);
        }
      }
    } else if (!(baseType instanceof CFunctionType) && !baseType.isIncomplete()) {
      if (hasIndex(base.name(), baseType, ssa)) {
        // This adds a constraint *a = a for the case where we previously tracked
        // a variable directly and now via its address (we do not want to loose
        // the value previously stored in the variable).
        // Make sure to not add invalid-deref constraints for this dereference
        MemoryRegion newRegion = region;
        if (newRegion == null) {
          newRegion = regionMgr.makeMemoryRegion(baseType);
        }
        constraints.addConstraint(
            fmgr.assignment(
                makeSafeDereference(baseType, address, ssa, newRegion),
                makeVariable(base.name(), baseType, ssa)));
      }
    }

    // Delete SSA index to signal that baseName should not be used anymore.
    ssa.deleteVariable(base.name());
  }

  /**
   * Adds the constraint for the value import of a bit field, which is imported into the value of
   * its declared type at its address. This address is {@code address} plus {@code byteOffset}, the
   * offset in bytes of the first byte of the bit field within its composite.
   */
  private void addBitFieldValueImportConstraint(
      final Formula address,
      final long byteOffset,
      final PointerBase base,
      final CCompositeType compositeType,
      final CCompositeTypeMemberDeclaration member,
      final MemoryRegion region,
      final SSAMapBuilder ssa,
      final Constraints constraints) {
    final CType bitFieldType = typeHandler.getSimplifiedType(member);
    if (!hasIndex(base.name(), bitFieldType, ssa)) {
      return;
    }
    final int bitFieldOffset =
        Math.toIntExact(
            typeHandler.getBitOffset(compositeType, member)
                - byteOffset * machineModel.getSizeofCharInBits());
    final Formula value =
        makeSafeDereference(
            region.getType(),
            fmgr.makePlus(address, fmgr.makeNumber(voidPointerFormulaType, byteOffset)),
            ssa,
            region);
    constraints.addConstraint(
        fmgr.assignment(
            makeBitFieldValue(value, bitFieldOffset, bitFieldType),
            makeVariable(base.name(), bitFieldType, ssa)));
  }

  /**
   * Whether the contents of a char array should be initialized from its string-literal initializer
   * even though {@link
   * CFormulaEncodingWithPointerAliasingOptions#handleStringLiteralInitializers()} is disabled. This
   * is the case for relevant arrays that are not longer than the strings that builtin functions
   * like strlen, strcmp, and strcpy handle precisely, because only then can these functions profit
   * from the contents, and the cost is bounded.
   */
  private boolean isShortRelevantStringInitializer(
      CVariableDeclaration declaration, CArrayType arrayType) {
    OptionalInt length = arrayType.getLengthAsInt();
    return length.isPresent()
        && length.orElseThrow() <= options.maxPreciseStrFunctionSize() + 1
        && CTypes.isCharacterType(arrayType.getType())
        && isRelevantVariable(declaration);
  }

  /**
   * Expands a string literal to an array of characters.
   *
   * @param assignments The list of assignments.
   * @return An assignment statement.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   */
  private static List<CExpressionAssignmentStatement> expandStringLiterals(
      final List<CExpressionAssignmentStatement> assignments) throws UnrecognizedCodeException {
    final List<CExpressionAssignmentStatement> result = new ArrayList<>();
    for (CExpressionAssignmentStatement assignment : assignments) {
      final CExpression rhs = assignment.getRightHandSide();
      if (rhs instanceof CStringLiteralExpression cStringLiteralExpression) {
        final CExpression lhs = assignment.getLeftHandSide();
        final CType lhsType = lhs.getExpressionType().getCanonicalType();
        final CArrayType lhsArrayType;
        if (lhsType instanceof CArrayType cArrayType) {
          lhsArrayType = cArrayType;
        } else if (lhsType instanceof CPointerType) {
          // A pointer gets the address of the literal, it does not point to a copy of it.
          result.add(assignment);
          continue;
        } else {
          throw new UnrecognizedCodeException("Assigning string literal to " + lhsType, assignment);
        }

        List<CCharLiteralExpression> chars =
            cStringLiteralExpression.expandStringLiteral(lhsArrayType);

        int offset = 0;
        for (CCharLiteralExpression e : chars) {
          result.add(
              new CExpressionAssignmentStatement(
                  assignment.getFileLocation(),
                  new CArraySubscriptExpression(
                      lhs.getFileLocation(),
                      lhsArrayType.getType(),
                      lhs,
                      new CIntegerLiteralExpression(
                          lhs.getFileLocation(), CNumericTypes.INT, BigInteger.valueOf(offset))),
                  e));
          offset++;
        }
      } else {
        result.add(assignment);
      }
    }
    return result;
  }

  /**
   * Returns the assignment of the null character that terminates the string in an array with a
   * string-literal initializer, e.g., {@code s[5] = '\0'} for {@code char s[] = "hello"}. If the
   * contents of such an array are not tracked, this single store still bounds functions like {@code
   * strlen} on it, which could otherwise return any value.
   *
   * @return the assignment, or nothing if the position of the terminator is not known or the array
   *     has no room for it (e.g., {@code char s[5] = "hello"})
   */
  private static Optional<SliceAssignment> makeStringTerminatorAssignment(
      CIdExpression array, CArrayType arrayType, CInitializer initializer) {
    if (!CTypes.isCharacterType(arrayType.getType())
        || !(initializer instanceof CInitializerExpression initializerExpression)
        || !(initializerExpression.getExpression() instanceof CStringLiteralExpression literal)) {
      return Optional.empty();
    }
    String content = literal.getContentWithoutNullTerminator();
    OptionalInt length = arrayType.getLengthAsInt();
    if (length.isEmpty() || content.length() >= length.orElseThrow()) {
      return Optional.empty();
    }
    FileLocation location = array.getFileLocation();
    CArraySubscriptExpression terminator =
        new CArraySubscriptExpression(
            location,
            arrayType.getType(),
            array,
            new CIntegerLiteralExpression(
                location, CNumericTypes.INT, BigInteger.valueOf(content.length())));
    CCharLiteralExpression nullCharacter =
        new CCharLiteralExpression(location, CNumericTypes.SIGNED_CHAR, '\0');
    return Optional.of(
        new SliceAssignment(
            new SliceExpression(terminator),
            Optional.of(terminator),
            Optional.of(new SliceExpression(nullCharacter))));
  }

  /**
   * Expands an assignment list.
   *
   * @param declaration The declaration of the variable.
   * @param explicitAssignments A list of explicit assignments to the variable.
   * @return A list of assignment statements.
   */
  private List<CExpressionAssignmentStatement> expandAssignmentList(
      final CVariableDeclaration declaration,
      final List<CExpressionAssignmentStatement> explicitAssignments) {
    final CType variableType = typeHandler.getSimplifiedType(declaration);
    final CLeftHandSide lhs =
        new CIdExpression(
            declaration.getFileLocation(), variableType, declaration.getName(), declaration);
    final Set<String> alreadyAssigned = new HashSet<>();
    for (CExpressionAssignmentStatement statement : explicitAssignments) {
      alreadyAssigned.add(statement.getLeftHandSide().toString());
    }
    final List<CExpressionAssignmentStatement> defaultAssignments = new ArrayList<>();
    expandAssignmentList(variableType, lhs, alreadyAssigned, defaultAssignments);
    defaultAssignments.addAll(explicitAssignments);
    return defaultAssignments;
  }

  /**
   * Expands an assignment list.
   *
   * @param type The type of the assignment.
   * @param lhs The left hand side of the assignment.
   * @param alreadyAssigned A set of already assigned values.
   * @param defaultAssignments A list of the default assignments.
   */
  private void expandAssignmentList(
      CType type,
      final CLeftHandSide lhs,
      final Set<String> alreadyAssigned,
      final List<CExpressionAssignmentStatement> defaultAssignments) {
    if (alreadyAssigned.contains(lhs.toString())) {
      return;
    }

    checkIsSimplified(type);
    if (type instanceof CArrayType arrayType) {
      final CType elementType = checkIsSimplified(arrayType.getType());
      final OptionalInt length = arrayType.getLengthAsInt();
      if (length.isPresent()) {
        final int l = Math.min(length.orElseThrow(), options.maxArrayLength());
        for (int i = 0; i < l; i++) {
          final CLeftHandSide newLhs =
              new CArraySubscriptExpression(
                  lhs.getFileLocation(),
                  elementType,
                  lhs,
                  new CIntegerLiteralExpression(
                      lhs.getFileLocation(), CNumericTypes.INT, BigInteger.valueOf(i)));
          expandAssignmentList(elementType, newLhs, alreadyAssigned, defaultAssignments);
        }
      }
    } else if (type instanceof CCompositeType compositeType) {
      if (compositeType.getKind() == ComplexTypeKind.UNION) {
        // If it is a union, we must make sure that the first member is initialized,
        // but only if none of the members appear in alreadyAssigned.
        // The way it is currently implemented this is very difficult to check,
        // so for now we initialize none of the union members to be safe.
        // TODO: add implicit initializers for union members
        return;
      }
      for (final CCompositeTypeMemberDeclaration memberDeclaration : compositeType.getMembers()) {
        final CType memberType = memberDeclaration.getType();
        final CLeftHandSide newLhs =
            new CFieldReference(
                lhs.getFileLocation(), memberType, memberDeclaration.getName(), lhs, false);
        expandAssignmentList(memberType, newLhs, alreadyAssigned, defaultAssignments);
      }
    } else {
      assert isSimpleType(type);
      if (type.equals(CPointerType.POINTER_TO_CHAR)
          && alreadyAssigned.contains(lhs.toString() + "[0]")) {
        // A string constant has been assigned to this char pointer
        return;
      }
      CExpression initExp =
          ((CInitializerExpression) CDefaults.forType(machineModel, type, lhs.getFileLocation()))
              .getExpression();
      defaultAssignments.add(
          new CExpressionAssignmentStatement(lhs.getFileLocation(), lhs, initExp));
    }
  }

  /**
   * Creates a builder for pointer target sets.
   *
   * @param pts The current pointer target set.
   * @return A builder for pointer target sets.
   */
  @Override
  protected PointerTargetSetBuilder createPointerTargetSetBuilder(PointerTargetSet pts) {
    return new RealPointerTargetSetBuilder(pts, typeHandler, ptsMgr, options, regionMgr);
  }

  /**
   * Merges two sets of pointer targets.
   *
   * @param pPts1 The first set of pointer targets.
   * @param pPts2 The second set of pointer targets.
   * @param pSsa The SSAMap to use.
   * @return A set of pointer targets merged from both.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  public MergeResult<PointerTargetSet> mergePointerTargetSets(
      PointerTargetSet pPts1, PointerTargetSet pPts2, SSAMapBuilder pSsa)
      throws InterruptedException {
    return ptsMgr.mergePointerTargetSets(pPts1, pPts2, pSsa);
  }

  /**
   * Creates a visitor for right hand side expressions.
   *
   * @param pEdge The current edge of the CFA.
   * @param pFunction The name of the current function.
   * @param pSsa The SSA map.
   * @param pPts The underlying set of pointer targets.
   * @param pConstraints Additional constraints.
   * @param pErrorConditions Additional error conditions.
   * @return A visitor for right hand side expressions.
   */
  @Override
  protected CRightHandSideVisitor<Formula, UnrecognizedCodeException> createCRightHandSideVisitor(
      CFAEdge pEdge,
      String pFunction,
      SSAMapBuilder pSsa,
      PointerTargetSetBuilder pPts,
      Constraints pConstraints,
      ErrorConditions pErrorConditions) {

    CExpressionVisitorWithPointerAliasing rhsVisitor =
        new CExpressionVisitorWithPointerAliasing(
            this, pEdge, pFunction, pSsa, pConstraints, pErrorConditions, pPts, regionMgr);
    return rhsVisitor.asFormulaVisitor();
  }

  /**
   * Creates a formula for a {@code return} statement in C code.
   *
   * @param assignment The (optional) assignment done at the return statement.
   * @param returnEdge The return edge of the CFA.
   * @param function The name of the current function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set.
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A formula for a return statement.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makeReturn(
      final Optional<CAssignment> assignment,
      final CReturnStatementEdge returnEdge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {
    BooleanFormula result =
        super.makeReturn(assignment, returnEdge, function, ssa, pts, constraints, errorConditions);

    if (assignment.isPresent()) {
      final CVariableDeclaration returnVariableDeclaraton =
          ((CFunctionEntryNode) returnEdge.getSuccessor().getEntryNode())
              .getReturnVariable()
              .orElseThrow();

      declareSharedBase(
          returnVariableDeclaraton,
          returnVariableDeclaraton,
          returnEdge,
          function,
          ssa,
          pts,
          constraints,
          errorConditions);
    }
    return result;
  }

  /**
   * Creates a formula for an assignment.
   *
   * @param lhs the left-hand-side of the assignment
   * @param lhsForChecking a left-hand-side of the assignment (for most cases: {@code lhs ==
   *     lhsForChecking}), that is used to check if the assignment is important. If the assignment
   *     is not important, we return TRUE.
   * @param rhs the right-hand-side of the assignment
   * @param edge The current edge in the CFA.
   * @param function The name of the current function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set.
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A formula for the assignment.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makeAssignment(
      final CLeftHandSide lhs,
      final CLeftHandSide lhsForChecking,
      CRightHandSide rhs,
      final CFAEdge edge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {

    checkNotNull(lhs);
    checkNotNull(lhsForChecking);
    checkNotNull(rhs);

    // This corresponds to an argument passed as function parameter of array type
    // (this is the only case when arrays can be "assigned" explicitly, not as structure members)
    // In this case the parameter is treated as pointer
    // In other places this case should be distinguished by calling containsArray with the
    // second CDeclaration parameter, but makeAssignment (in AssignmentHandler) only considers
    // types (not declarations),  so we make an explicit conversion to
    // a pointer here to avoid complicating the (already non-trivial) logic in makeAssignment.
    // Note that makeCastFromArrayToPointerIfNecessary won't initially handle this because it only
    // converts the RHS to make it compatible with the LHS, but in this case *both* sides should
    // be converted to pointers
    CType lhsType = typeHandler.getSimplifiedType(lhs);
    boolean forcePointerAssignment = false;
    if (isArrayAssignment(lhs, lhsType)) {
      forcePointerAssignment = true;
      // note that it is necessary to make the new pointer lhsType here because of the possible rhs
      // cast to lhsType immediately after
      lhsType = new CPointerType(lhsType.getQualifiers(), ((CArrayType) lhsType).getType());
    }

    if (rhs instanceof CExpression) {
      rhs = makeCastFromArrayToPointerIfNecessary((CExpression) rhs, lhsType);
    }

    // perform as slice assignment from LHS to RHS
    SliceExpression assignmentLhs = new SliceExpression(lhs);
    SliceExpression assignmentRhs = new SliceExpression(rhs);
    SliceAssignment assignment =
        new SliceAssignment(assignmentLhs, Optional.of(lhsForChecking), Optional.of(assignmentRhs));

    // use normal assignment options with cast conversion, force pointer assignment if necessary,
    // leave everything else as-is
    AssignmentOptions assignmentOptions =
        new AssignmentOptions.Builder(ConversionType.CAST)
            .setForcePointerAssignment(forcePointerAssignment)
            .build();

    AssignmentHandler assignmentHandler =
        new AssignmentHandler(
            this,
            edge,
            function,
            ssa,
            pts,
            constraints,
            errorConditions,
            regionMgr,
            assignmentOptions);

    return assignmentHandler.assign(ImmutableList.of(assignment));
  }

  /** Is the left-hand-side an array and do we allow to assign a value to it? */
  private boolean isArrayAssignment(final CLeftHandSide lhs, final CType lhsType) {
    if (lhs instanceof CIdExpression cIdExpression && lhsType instanceof CArrayType) {
      CSimpleDeclaration declaration = cIdExpression.getDeclaration();

      // in function-calls we allow LHS to be of array-type.
      if (declaration instanceof CParameterDeclaration) {
        return true;
      }

      // when encoding global variables (maybe of array-type), we also allow re-assignments.
      if (options.useParameterVariablesForGlobals()
          && declaration instanceof CVariableDeclaration cVariableDeclaration
          && cVariableDeclaration.isGlobal()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Creates a log message string from a given message and the current CFA edge.
   *
   * @param msg The message string.
   * @param edge The current CFA edge.
   * @return A log message string.
   */
  private static String getLogMessage(final String msg, final CFAEdge edge) {
    return edge.getFileLocation() + ": " + msg + ": " + edge.getDescription();
  }

  /**
   * Logs a message for debugging purpose.
   *
   * @param msg The message to be logged.
   * @param edge The current edge in the CFA.
   */
  private void logDebug(final String msg, final CFAEdge edge) {
    logger.log(Level.ALL, () -> getLogMessage(msg, edge));
  }

  /**
   * Creates a formula for declarations in the C code.
   *
   * @param declarationEdge The declaration edge in the CFA.
   * @param function The name of the current function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set.
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A formula for a declaration in C code.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makeDeclaration(
      final CDeclarationEdge declarationEdge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {

    // TODO merge with super-class method

    if (!(declarationEdge.getDeclaration() instanceof CVariableDeclaration declaration)) {
      // function declaration, typedef etc.
      logDebug("Ignoring declaration", declarationEdge);
      return bfmgr.makeTrue();
    }

    // makeFreshIndex(variableName, declaration.getType(), ssa); // TODO: Make sure about
    // correctness of SSA indices without this trick!

    CType declarationType = typeHandler.getSimplifiedType(declaration);

    if (!isRelevantVariable(declaration) && !isAddressedVariable(declaration)) {
      // The variable is unused
      logDebug("Ignoring declaration of unused variable", declarationEdge);
      return bfmgr.makeTrue();
    }

    checkForLargeArray(declarationEdge, declarationType);

    if (errorConditions.isEnabled()) {
      final Formula address = makeBaseAddress(new PointerBase(declaration), declarationType);
      constraints.addConstraint(fmgr.makeEqual(makeBaseAddressOfTerm(address), address));
    }

    // if there is an initializer associated to this variable,
    // take it into account
    final CInitializer initializer = declaration.getInitializer();

    // Fixing unsized array declarations
    if (declarationType instanceof CArrayType arrayType && arrayType.getLength() == null) {
      final Integer actualLength;
      if (initializer instanceof CInitializerList initList) {
        actualLength = initList.getInitializers().size();
      } else if (initializer instanceof CInitializerExpression initExp
          && initExp.getExpression() instanceof CStringLiteralExpression initStringLiteral) {
        actualLength = initStringLiteral.getSize();
      } else {
        actualLength = null;
      }

      if (actualLength != null) {
        declarationType =
            new CArrayType(
                declarationType.getQualifiers(),
                arrayType.getType(),
                new CIntegerLiteralExpression(
                    declaration.getFileLocation(),
                    machineModel.getSizeType(),
                    BigInteger.valueOf(actualLength)));

        declaration =
            new CVariableDeclaration(
                declaration.getFileLocation(),
                declaration.isGlobal(),
                declaration.getCStorageClass(),
                declarationType,
                declaration.getName(),
                declaration.getOrigName(),
                declaration.getQualifiedName(),
                initializer,
                declaration.hasThreadLocalStorage());
      }
    }

    declareSharedBase(
        declaration,
        declaration,
        declarationEdge,
        function,
        ssa,
        pts,
        constraints,
        errorConditions);

    if (options.useParameterVariablesForGlobals() && declaration.isGlobal()) {
      globalDeclarations.add(declaration);
    }

    final CIdExpression lhs = new CIdExpression(declaration.getFileLocation(), declaration);

    CType lhsType = typeHandler.getSimplifiedType(declaration);

    // An array with a string initializer is an object of its own, with an address different from
    // the literal and from other arrays. It gets the contents of the literal if
    // handleStringLiteralInitializers is enabled or if it is short and relevant (cf.
    // isShortRelevantStringInitializer), otherwise its contents are nondeterministic.
    final boolean expandStringLiteral;
    final boolean untrackedStringInitializer;
    if (initializer instanceof CInitializerExpression initializerExpression
        && initializerExpression.getExpression() instanceof CStringLiteralExpression
        && lhsType instanceof CArrayType arrayType) {
      expandStringLiteral =
          options.handleStringLiteralInitializers()
              || isShortRelevantStringInitializer(declaration, arrayType);
      untrackedStringInitializer = !expandStringLiteral;
    } else {
      expandStringLiteral = options.handleStringLiteralInitializers();
      untrackedStringInitializer = false;
    }

    // use normal assignment options with cast conversion, use old SSA indices if aliased as this is
    // an initialization assignment, leave everything else as-is
    AssignmentOptions assignmentOptions =
        new AssignmentOptions.Builder(ConversionType.CAST)
            .setUseOldSSAIndicesIfAliased(true)
            .build();
    final AssignmentHandler assignmentHandler =
        new AssignmentHandler(
            this,
            declarationEdge,
            function,
            ssa,
            pts,
            constraints,
            errorConditions,
            regionMgr,
            assignmentOptions);

    final BooleanFormula result;
    if (initializer instanceof CInitializerExpression || initializer == null) {

      final SliceExpression lhsSlice = new SliceExpression(lhs);

      if (initializer != null) {
        if (expandStringLiteral) {
          // TODO: see if this can be simplified, this block is just copied from the case
          // (initializer instanceof CInitializerList). Both cases might be unifyable by using
          // CInitializers.convertToAssignments
          List<CExpressionAssignmentStatement> assignments =
              CInitializers.convertToAssignments(declaration, declarationEdge);
          // Special handling for string literal initializers -- convert them into character arrays
          assignments = expandStringLiterals(assignments);
          return assignmentHandler.initializationAssign(lhs, declarationType, assignments);
        }

        Optional<SliceExpression> rhsSlice =
            untrackedStringInitializer
                ? Optional.empty()
                : Optional.of(
                    new SliceExpression(((CInitializerExpression) initializer).getExpression()));
        SliceAssignment assignment = new SliceAssignment(lhsSlice, Optional.of(lhs), rhsSlice);
        // perform a slice assignment to lhs from rhs
        BooleanFormula initialization = assignmentHandler.assign(ImmutableList.of(assignment));
        if (untrackedStringInitializer) {
          Optional<SliceAssignment> terminator =
              makeStringTerminatorAssignment(lhs, (CArrayType) lhsType, initializer);
          if (terminator.isPresent()) {
            initialization =
                bfmgr.and(
                    initialization,
                    assignmentHandler.assign(ImmutableList.of(terminator.orElseThrow())));
          }
        }
        result = initialization;

      } else if (isRelevantVariable(declaration) && !declarationType.isIncomplete()) {
        // perform a slice assignment of nondet value to lhs
        SliceAssignment assignment =
            new SliceAssignment(lhsSlice, Optional.of(lhs), Optional.empty());
        result = assignmentHandler.assign(ImmutableList.of(assignment));
      } else {
        result = bfmgr.makeTrue();
      }

    } else if (initializer instanceof CInitializerList) {

      List<CExpressionAssignmentStatement> assignments =
          CInitializers.convertToAssignments(declaration, declarationEdge);
      if (options.handleStringLiteralInitializers()) {
        // Special handling for string literal initializers -- convert them into character arrays
        assignments = expandStringLiterals(assignments);
      }
      if (options.handleImplicitInitialization()) {
        assignments = expandAssignmentList(declaration, assignments);
      }
      result = assignmentHandler.initializationAssign(lhs, declarationType, assignments);

    } else {
      throw new UnrecognizedCodeException("Unrecognized initializer", declarationEdge, initializer);
    }

    return result;
  }

  /**
   * Creates a predicate formula for an expression and its truth assumption.
   *
   * @param e The expression.
   * @param truthAssumption The assumption for the truth of the expression.
   * @param edge The current edge in the CFA.
   * @param function The name of the current function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set.
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A predicate formula for an expression and its truth assumption.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makePredicate(
      final CExpression e,
      final boolean truthAssumption,
      final CFAEdge edge,
      final String function,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {
    final CType expressionType = typeHandler.getSimplifiedType(e);
    CExpressionVisitorWithPointerAliasing ev =
        new CExpressionVisitorWithPointerAliasing(
            this, edge, function, ssa, constraints, errorConditions, pts, regionMgr);
    BooleanFormula result = toBooleanFormula(ev.asValueFormula(e.accept(ev), expressionType));

    if (options.deferUntypedAllocations()) {
      DynamicMemoryHandler memoryHandler =
          new DynamicMemoryHandler(
              this, edge, function, ssa, pts, constraints, errorConditions, regionMgr);
      memoryHandler.handleDeferredAllocationsInAssume(e, ev.getLearnedPointerTypes());
    }

    if (!truthAssumption) {
      result = bfmgr.not(result);
    }

    if (options.useHavocAbstraction()) {
      if (!e.accept(new IsRelevantWithHavocAbstractionVisitor(this))) {
        result = bfmgr.makeBoolean(true);
      }
    }

    pts.addEssentialFields(ev.getInitializedFields());
    pts.addEssentialFields(ev.getUsedFields());
    return result;
  }

  /**
   * Creates a formula for a function call.
   *
   * @param edge The function call edge in the CFA.
   * @param callerFunction The name of the caller function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set.
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A formula representing the function call.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makeFunctionCall(
      final CFunctionCallEdge edge,
      final String callerFunction,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {

    final CFunctionEntryNode entryNode = edge.getSuccessor();

    for (CParameterDeclaration formalParameter : entryNode.getFunctionParameters()) {
      final CVariableDeclaration formalDeclaration = formalParameter.asVariableDeclaration();
      final CVariableDeclaration declaration;
      if (options.useParameterVariables()) {
        CParameterDeclaration tmpParameter =
            new CParameterDeclaration(
                formalParameter.getFileLocation(),
                formalParameter.getType(),
                formalParameter.getName() + PARAM_VARIABLE_NAME);
        tmpParameter.setQualifiedName(formalParameter.getQualifiedName() + PARAM_VARIABLE_NAME);
        declaration = tmpParameter.asVariableDeclaration();
      } else {
        declaration = formalDeclaration;
      }
      declareSharedBase(
          declaration,
          formalParameter,
          edge,
          entryNode.getFunctionName(),
          ssa,
          pts,
          constraints,
          errorConditions);
    }

    BooleanFormula result =
        super.makeFunctionCall(edge, callerFunction, ssa, pts, constraints, errorConditions);

    return result;
  }

  /**
   * Handles the return from a function of the program that is known to behave like {@code memset}
   * with guards (see {@link KnownFunctionBehavior#MEMSET_WITH_GUARDS}) additionally like a call to
   * {@code memset}. This sets the typed memory of the destination, which a byte-wise implementation
   * in the body of the function only writes as {@code char}s.
   *
   * <p>The call edge still leads into the function, so its body is analyzed as before. This is
   * necessary because the known behavior only describes what the function does when it returns
   * normally: its guards may stop the program, and these paths have to stay the same. Moreover,
   * other analyses (e.g., value analysis) do not use the known behavior and only see the body, so
   * skipping it would require to change the CFA for all analyses. The additional {@code memset}
   * only adds the typed view of the bytes that the body has just written:
   *
   * <ul>
   *   <li>It is applied at the return edge, i.e., only if the function returns normally. If a guard
   *       stops the program (e.g., because the destination is {@code NULL}), it does not happen.
   *   <li>It uses the values of the parameters {@code s} and {@code c}, which the function never
   *       changes (guaranteed by the detection), so they are the values from the call, converted to
   *       the types of the parameters like C does. Only the type that the destination points to is
   *       taken from the argument of the caller.
   *   <li>It writes exactly the bytes that the body writes: the count is the argument of the
   *       caller, converted to the type of the parameter, and it has to be a constant that is a
   *       multiple of the size of the type of the destination. Otherwise nothing is done, because
   *       the {@code memset} handling would round up to whole elements. The {@code memset} handling
   *       converts the value to {@code unsigned char} like the body.
   *   <li>If the destination is too small, the body has already written out of bounds, and the
   *       {@code memset} here writes at the same addresses. An analysis of memory safety finds this
   *       in the body.
   *   <li>No arithmetic overflow can happen in the function itself: the detection only accepts a
   *       counter whose type can hold every value of the count.
   * </ul>
   *
   * <p>Nothing is done if the destination has no type besides bytes at this call (e.g., a wrapper
   * that passes on its {@code void *} parameter), because then the body already writes it, and the
   * typed destination is only known at the outer call.
   */
  private void handleReturnOfKnownMemset(
      final CFunctionSummaryEdge summaryEdge,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws InterruptedException {
    CFunctionEntryNode entryNode = summaryEdge.getFunctionEntry();
    CFunctionCallExpression call = summaryEdge.getExpression().getFunctionCallExpression();
    List<CExpression> arguments = call.getParameterExpressions();
    List<CParameterDeclaration> parameters = entryNode.getFunctionParameters();
    if (options.useByteArrayForHeap() || arguments.size() != 3 || parameters.size() != 3) {
      return;
    }
    Optional<CType> destinationTarget = typedDestinationTarget(arguments.getFirst());
    if (destinationTarget.isEmpty()
        || !destinationTarget.orElseThrow().hasKnownConstantSize()
        || !(parameters.get(2).getType().getCanonicalType() instanceof CSimpleType countType)) {
      return;
    }

    // The count as the function sees it, i.e., converted to the type of its parameter, if the
    // argument is a constant (evaluated like in C).
    CExpression countAsParameter =
        new CCastExpression(FileLocation.DUMMY, countType, arguments.get(2))
            .accept(new ExpressionSimplificationVisitor(machineModel, logger));
    Optional<BigInteger> count =
        countAsParameter instanceof CIntegerLiteralExpression literal
            ? Optional.of(literal.getValue())
            : Optional.empty();
    long elementSize = typeHandler.getExactSizeof(destinationTarget.orElseThrow());
    if (count.isEmpty()
        || count.orElseThrow().signum() <= 0
        || !count.orElseThrow().mod(BigInteger.valueOf(elementSize)).equals(BigInteger.ZERO)) {
      logger.logfOnce(
          Level.FINE,
          "%s: Call to %s is not handled like memset, because its count is not a constant multiple"
              + " of the size of %s",
          summaryEdge.getFileLocation(),
          entryNode.getFunctionName(),
          destinationTarget.orElseThrow());
      return;
    }

    // memset((T *) s, c, count) with the parameters s and c of the function
    CExpression destination =
        new CCastExpression(
            FileLocation.DUMMY,
            new CPointerType(CTypeQualifiers.NONE, destinationTarget.orElseThrow()),
            new CIdExpression(FileLocation.DUMMY, parameters.getFirst()));
    CFunctionCallExpression memsetCall =
        new CFunctionCallExpression(
            call.getFileLocation(),
            call.getExpressionType(),
            call.getFunctionNameExpression(),
            ImmutableList.of(
                destination,
                new CIdExpression(FileLocation.DUMMY, parameters.get(1)),
                new CIntegerLiteralExpression(FileLocation.DUMMY, countType, count.orElseThrow())),
            call.getDeclaration());
    MemoryManipulationFunctionHandler memoryFunctionHandler =
        new MemoryManipulationFunctionHandler(
            this,
            summaryEdge,
            entryNode.getFunctionName(),
            ssa,
            pts,
            constraints,
            errorConditions,
            regionMgr);
    try {
      memoryFunctionHandler.handleMemoryAssignmentFunction("memset", memsetCall);
    } catch (UnrecognizedCodeException e) {
      // The body of the function still models the call, only less precisely.
      logger.logfOnce(
          Level.WARNING,
          "%s: Cannot handle call to %s like memset: %s",
          summaryEdge.getFileLocation(),
          entryNode.getFunctionName(),
          e.getMessage());
    }
  }

  /**
   * The type that the given destination of a memset points to, if it has a type besides bytes,
   * i.e., it is not (after removing a cast to {@code void *}) a pointer to {@code void} or to a
   * character type. For a pointer to an array, this is the type of its elements.
   */
  private static Optional<CType> typedDestinationTarget(CExpression pDestination) {
    CExpression destination = pDestination;
    if (destination instanceof CCastExpression cast
        && cast.getCastType().getCanonicalType() instanceof CPointerType castType
        && castType.getType().getCanonicalType() instanceof CVoidType) {
      destination = cast.getOperand();
    }
    if (!(CTypes.adjustFunctionOrArrayType(destination.getExpressionType().getCanonicalType())
        instanceof CPointerType pointerType)) {
      return Optional.empty();
    }
    CType target = pointerType.getType().getCanonicalType();
    while (target instanceof CArrayType arrayType) {
      target = arrayType.getType().getCanonicalType();
    }
    if (target instanceof CVoidType
        || (target instanceof CSimpleType simpleType && simpleType.getType() == CBasicType.CHAR)) {
      return Optional.empty();
    }
    return Optional.of(target);
  }

  /**
   * Creates a formula for a function exit.
   *
   * @param summaryEdge The function's summary edge in the CFA.
   * @param calledFunction The name of the called function.
   * @param ssa The SSA map.
   * @param pts The underlying pointer target set
   * @param constraints Additional constraints.
   * @param errorConditions Additional error conditions.
   * @return A formula for the function exit.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   * @throws InterruptedException If the execution was interrupted.
   */
  @Override
  protected BooleanFormula makeExitFunction(
      final CFunctionSummaryEdge summaryEdge,
      final String calledFunction,
      final SSAMapBuilder ssa,
      final PointerTargetSetBuilder pts,
      final Constraints constraints,
      final ErrorConditions errorConditions)
      throws UnrecognizedCodeException, InterruptedException {

    // The function returns normally, so if it is known to behave like memset, we can now also set
    // the typed memory of the destination (before the result of the call is assigned, as in C).
    if (summaryEdge
        .getFunctionEntry()
        .getKnownBehavior()
        .equals(Optional.of(KnownFunctionBehavior.MEMSET_WITH_GUARDS))) {
      handleReturnOfKnownMemset(summaryEdge, ssa, pts, constraints, errorConditions);
    }

    final BooleanFormula result =
        super.makeExitFunction(summaryEdge, calledFunction, ssa, pts, constraints, errorConditions);

    if (options.revealAllocationTypeFromLHS() || options.deferUntypedAllocations()) {
      DynamicMemoryHandler memoryHandler =
          new DynamicMemoryHandler(
              this, summaryEdge, calledFunction, ssa, pts, constraints, errorConditions, regionMgr);
      memoryHandler.handleDeferredAllocationInFunctionExit(calledFunction);
    }

    return result;
  }

  @SuppressWarnings("hiding") // same instance with narrower type
  final CFormulaEncodingWithPointerAliasingOptions options;

  private final Optional<VariableClassification> variableClassification;

  private static final String FIELD_NAME_SEPARATOR = "$";

  // Overrides just for visibility in other classes of this package

  /**
   * Evaluates the return type of a function call.
   *
   * @param pFuncCallExp The function call expression.
   * @param pEdge The edge in the CFA.
   * @return The type of the function call.
   * @throws UnrecognizedCodeException If the C code was unrecognizable.
   */
  @Override
  protected CType getReturnType(CFunctionCallExpression pFuncCallExp, CFAEdge pEdge)
      throws UnrecognizedCodeException {
    return typeHandler.simplifyType(super.getReturnType(pFuncCallExp, pEdge));
  }

  /**
   * Creates an expression for a cast from an array to a pointer type. This cast is only done, if
   * necessary.
   *
   * @param pExp The expression to get casted.
   * @param pTargetType The target type of the cast.
   * @return A pointer expression for the casted array expression.
   */
  @Override
  protected CExpression makeCastFromArrayToPointerIfNecessary(CExpression pExp, CType pTargetType) {
    return super.makeCastFromArrayToPointerIfNecessary(pExp, pTargetType);
  }

  /** {@inheritDoc} */
  @Override
  protected Formula makeCast(
      CType pFromType, CType pToType, Formula pFormula, Constraints constraints, CFAEdge pEdge)
      throws UnrecognizedCodeException {
    return super.makeCast(pFromType, pToType, pFormula, constraints, pEdge);
  }

  /** {@inheritDoc} */
  @Override
  protected @Nullable Formula makeValueReinterpretation(
      CType pFromType, CType pToType, Formula pFormula) {
    return super.makeValueReinterpretation(pFromType, pToType, pFormula);
  }

  /** {@inheritDoc} */
  @Override
  protected @Nullable BitvectorFormula makeValueReinterpretationToBitvector(
      CType pFromType, Formula pFormula) {
    return super.makeValueReinterpretationToBitvector(pFromType, pFormula);
  }

  /** {@inheritDoc} */
  @Override
  protected @Nullable Formula makeValueReinterpretationFromBitvector(
      CType pToType, BitvectorFormula pFormula) {
    return super.makeValueReinterpretationFromBitvector(pToType, pFormula);
  }

  /** {@inheritDoc} */
  @Override
  protected Formula makeConstant(String pName, CType pType) {
    return super.makeConstant(pName, pType);
  }

  /** {@inheritDoc} */
  @Override
  protected Formula makeVariable(String pName, CType pType, SSAMapBuilder pSsa) {
    return super.makeVariable(pName, typeHandler.simplifyType(pType), pSsa);
  }

  /** {@inheritDoc} */
  @Override
  public Formula makeFormulaForUninstantiatedVariable(
      String pVarName, CType pType, PointerTargetSet pContextPTS, boolean forcePointerDereference) {
    Preconditions.checkArgument(!(pType instanceof CFunctionType));

    final Formula address;
    final PointerBase base = new PointerBase(pVarName);

    if (forcePointerDereference) {
      address = fmgr.makeVariable(getFormulaTypeFromType(CTypeUtils.getBaseType(pType)), pVarName);

    } else if (pContextPTS.isActualBase(base)
        || CTypeUtils.containsArrayOutsideFunctionParameter(pType)) {
      address = makeBaseAddress(base, pType);

    } else {
      return super.makeFormulaForUninstantiatedVariable(
          pVarName, pType, pContextPTS, forcePointerDereference);
    }

    checkIsSimplified(pType);
    final MemoryRegion region = regionMgr.makeMemoryRegion(pType);
    final String ufName = regionMgr.getPointerAccessName(region);
    final FormulaType<?> returnType = getFormulaTypeFromType(pType);
    return ptsMgr.makePointerDereference(ufName, returnType, address);
  }

  /** {@inheritDoc} */
  @Override
  public Formula makeFormulaForVariable(
      SSAMap pContextSSA, PointerTargetSet pContextPTS, String pVarName, CType pType) {
    Preconditions.checkArgument(!(pType instanceof CFunctionType));
    final Formula formula;
    final SSAMapBuilder ssa = pContextSSA.builder();

    final PointerBase base = new PointerBase(pVarName);
    if (pContextPTS.isActualBase(base) || CTypeUtils.containsArrayOutsideFunctionParameter(pType)) {

      final Formula address = makeBaseAddress(base, pType);
      final MemoryRegion region = regionMgr.makeMemoryRegion(pType);
      formula = makeSafeDereference(pType, address, ssa, region);

    } else {
      formula = makeVariable(pVarName, pType, ssa);
    }

    if (!ssa.build().equals(pContextSSA)) {
      throw new IllegalArgumentException(
          "we cannot apply the SSAMap changes to the point where the information would be needed."
              + " Possible problems: uninitialized variables could be in more formulas which get"
              + " conjuncted and then we get unsatisfiable formulas as a result.\n"
              + " difference in SSA variables: "
              + Sets.difference(ssa.allVariables(), pContextSSA.allVariables()));
    }

    return formula;
  }

  /** {@inheritDoc} */
  @Override
  protected Formula buildTerm(
      CRightHandSide pExp,
      CFAEdge pEdge,
      String pFunction,
      SSAMapBuilder pSsa,
      PointerTargetSetBuilder pPts,
      Constraints pConstraints,
      ErrorConditions pErrorConditions)
      throws UnrecognizedCodeException {
    return super.buildTerm(pExp, pEdge, pFunction, pSsa, pPts, pConstraints, pErrorConditions);
  }

  /** {@inheritDoc} */
  @Override
  protected Formula makeFreshVariable(String pName, CType pType, SSAMapBuilder pSsa) {
    return super.makeFreshVariable(pName, typeHandler.simplifyType(pType), pSsa);
  }

  /** {@inheritDoc} */
  @Override
  public int getExistingOrNewIndex(String pName, CType pType, SSAMapBuilder pSsa) {
    if (TypeHandlerWithPointerAliasing.isPointerAccessSymbol(pName)) {
      // Types of pointer-target variables in SSAMap need special treatment
      // (signed and unsigned types need to be treated as equal).
      // SSAMap requires canonical types, which will add a signed modifier, but that is irrelevant.
      pType = typeHandler.simplifyTypeForPointerAccess(pType).getCanonicalType();
    }
    return super.getExistingOrNewIndex(pName, pType, pSsa);
  }

  /**
   * Rejects calls to functions that cannot be encoded in the direction of this converter, unless
   * the user explicitly allowed the function. This needs to be checked before any special handling
   * of functions, because these functions are supported in the forward direction.
   */
  void checkFunctionIsSupportedInDirection(
      final String pFunctionName, final CFunctionCallExpression pCall, final CFAEdge pEdge)
      throws UnsupportedCodeException {
    if (direction != AnalysisDirection.BACKWARD
        || !UNSUPPORTED_BACKWARD_FUNCTIONS.contains(pFunctionName)) {
      return;
    }
    if (!options.isAllowedUnsupportedFunction(pFunctionName)) {
      throw new UnsupportedCodeException(
          pFunctionName + " in backward formula construction with pointer aliasing", pEdge, pCall);
    }
    logger.logfOnce(
        Level.WARNING,
        "Program contains calls to function %s, which is unsupported in backward direction, result"
            + " may be wrong.",
        pFunctionName);
  }

  /** {@inheritDoc} */
  @Override
  protected int getFreshIndex(String pName, CType pType, SSAMapBuilder pSsa) {
    if (TypeHandlerWithPointerAliasing.isPointerAccessSymbol(pName)) {
      // Types of pointer-target variables in SSAMap need special treatment (cf. above).
      pType = typeHandler.simplifyTypeForPointerAccess(pType).getCanonicalType();
    }
    return super.getFreshIndex(pName, pType, pSsa);
  }

  /** {@inheritDoc} */
  @Override
  protected int makeFreshIndex(String pName, CType pType, SSAMapBuilder pSsa) {
    if (TypeHandlerWithPointerAliasing.isPointerAccessSymbol(pName)) {
      // Types of pointer-target variables in SSAMap need special treatment (cf. above).
      pType = typeHandler.simplifyTypeForPointerAccess(pType).getCanonicalType();
    }
    return super.makeFreshIndex(pName, pType, pSsa);
  }

  /**
   * Checks, whether a left hand side is relevant for the analysis.
   *
   * @param pLhs The left hand side to check.
   * @return Whether a left hand side is relevant for the analysis.
   */
  @Override
  protected boolean isRelevantLeftHandSide(CLeftHandSide pLhs, Optional<CRightHandSide> pRhs) {
    return super.isRelevantLeftHandSide(pLhs, pRhs);
  }

  protected boolean isRelevantField(
      CCompositeType pCompositeType, CCompositeTypeMemberDeclaration pField) {
    return super.isRelevantField(pCompositeType, pField.getName());
  }

  /** {@inheritDoc} */
  @Override
  protected Formula makeNondet(
      String pVarName, CType pType, SSAMapBuilder pSsa, Constraints pConstraints) {
    return super.makeNondet(pVarName, typeHandler.simplifyType(pType), pSsa, pConstraints);
  }

  /** {@inheritDoc} */
  @Override
  protected CExpression convertLiteralToFloatIfNecessary(CExpression pExp, CType pTargetType) {
    return super.convertLiteralToFloatIfNecessary(pExp, pTargetType);
  }

  @Override
  public void printStatistics(PrintStream out) {
    regionMgr.printStatistics(out);
  }
}
