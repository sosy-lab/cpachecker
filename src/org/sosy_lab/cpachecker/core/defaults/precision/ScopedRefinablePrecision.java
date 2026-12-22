// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.defaults.precision;

import static com.google.common.base.Preconditions.checkArgument;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;

import com.google.common.base.Joiner;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableCollection;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.Multimap;
import com.google.common.collect.Multimaps;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map.Entry;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.Language;
import org.sosy_lab.cpachecker.cfa.ast.AbstractSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.types.MachineModel;
import org.sosy_lab.cpachecker.cfa.types.Type;
import org.sosy_lab.cpachecker.util.states.MemoryLocation;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.PrecisionScopeVariables;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.FunctionPrecisionScope;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GlobalPrecisionScope;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.PrecisionExchangeEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.PrecisionScope;

public class ScopedRefinablePrecision extends RefinablePrecision {

  /** the collection that determines which variables are tracked within a specific scope */
  private final ImmutableSortedSet<MemoryLocation> rawPrecision;

  ScopedRefinablePrecision(VariableTrackingPrecision pBaseline) {
    super(pBaseline);
    rawPrecision = ImmutableSortedSet.of();
  }

  private ScopedRefinablePrecision(
      VariableTrackingPrecision pBaseline, Iterable<MemoryLocation> pRawPrecision) {
    super(pBaseline);
    rawPrecision = ImmutableSortedSet.copyOf(pRawPrecision);
  }

  public ImmutableCollection<MemoryLocation> getRawPrecision() {
    return rawPrecision;
  }

  @Override
  public ScopedRefinablePrecision withIncrement(Multimap<CFANode, MemoryLocation> increment) {
    if (rawPrecision.containsAll(increment.values())) {
      return this;
    } else {
      Iterable<MemoryLocation> refinedPrec = Iterables.concat(rawPrecision, increment.values());
      return new ScopedRefinablePrecision(super.getBaseline(), refinedPrec);
    }
  }

  @Override
  public void serialize(Writer writer) throws IOException {

    List<String> globals = new ArrayList<>();
    String previousScope = null;

    for (MemoryLocation variable : rawPrecision) {
      if (variable.isOnFunctionStack()) {
        String functionName = variable.getFunctionName();
        if (!functionName.equals(previousScope)) {
          writer.write("\n" + functionName + ":\n");
        }
        writer.write(variable.getExtendedQualifiedName() + "\n");

        previousScope = functionName;
      } else {
        globals.add(variable.getExtendedQualifiedName());
      }
    }

    if (previousScope != null) {
      writer.write("\n");
    }

    writer.write("*:\n" + Joiner.on("\n").join(globals));
  }

  @Override
  public List<PrecisionExchangeEntry> asWitnessEntries(CFA pCfa) {
    if (pCfa.getLanguage() != Language.C || pCfa.getAstCfaRelation() == null) {
      return ImmutableList.of();
    }
    PrecisionScopeVariables variables = new PrecisionScopeVariables(pCfa);
    MachineModel machineModel = pCfa.getMachineModel();

    MemoryLocationEntriesBuilder entries = new MemoryLocationEntriesBuilder();
    entries.add(
        new GlobalPrecisionScope(),
        asCExpressions(
            Iterables.filter(rawPrecision, variable -> !variable.isOnFunctionStack()),
            variables.globalVariables(),
            machineModel));

    ImmutableListMultimap<String, MemoryLocation> functionWideVariables =
        Multimaps.index(
            Iterables.filter(rawPrecision, MemoryLocation::isOnFunctionStack),
            MemoryLocation::getFunctionName);
    ImmutableSet<CFANode> loopHeads = PrecisionScope.loopHeadsOf(pCfa);
    for (Entry<String, Collection<MemoryLocation>> functionEntry :
        functionWideVariables.asMap().entrySet()) {
      ImmutableMap<String, AbstractSimpleDeclaration> functionVariables =
          variables.variablesIn(functionEntry.getKey());
      entries.add(
          new FunctionPrecisionScope(functionEntry.getKey()),
          asCExpressions(functionEntry.getValue(), functionVariables, machineModel));

      ImmutableSet<String> namedByFunction =
          transformedImmutableSetCopy(
              functionVariables.values(), AbstractSimpleDeclaration::getQualifiedName);
      for (MemoryLocation location : functionEntry.getValue()) {
        if (!namedByFunction.contains(location.getQualifiedName())) {
          // One location is enough, a precision of scopes reads it back for the whole function
          variables
              .firstNodeNamingAfterDeclaration(location.getQualifiedName())
              .ifPresent(named ->
                  entries.add(
                      PrecisionScope.localPrecisionScopeFor(named.node(), pCfa, loopHeads)
                          .orElseThrow(),
                      asCExpressions(
                          ImmutableList.of(location),
                          ImmutableMap.of(named.variable().getOrigName(), named.variable()),
                          machineModel)));
        }
      }
    }

    return entries.build();
  }

  @Override
  public VariableTrackingPrecision join(VariableTrackingPrecision pConsolidatedPrecision) {
    Preconditions.checkArgument(getClass().equals(pConsolidatedPrecision.getClass()));
    ScopedRefinablePrecision consolidatedPrecision =
        (ScopedRefinablePrecision) pConsolidatedPrecision;
    checkArgument(super.getBaseline().equals(consolidatedPrecision.getBaseline()));

    Iterable<MemoryLocation> joinedPrec =
        Iterables.concat(rawPrecision, consolidatedPrecision.rawPrecision);
    return new ScopedRefinablePrecision(super.getBaseline(), joinedPrec);
  }

  @Override
  public int getSize() {
    return rawPrecision.size();
  }

  @Override
  public String toString() {
    return rawPrecision.toString();
  }

  @Override
  public boolean isEmpty() {
    return rawPrecision.isEmpty();
  }

  @Override
  public boolean isTracking(MemoryLocation pVariable, Type pType, CFANode pLocation) {
    return super.isTracking(pVariable, pType, pLocation) && rawPrecision.contains(pVariable);
  }

  @Override
  public boolean tracksTheSameVariablesAs(VariableTrackingPrecision pOtherPrecision) {
    return pOtherPrecision.getClass().equals(getClass())
        && super.getBaseline().equals(((ScopedRefinablePrecision) pOtherPrecision).getBaseline())
        && rawPrecision.equals(((ScopedRefinablePrecision) pOtherPrecision).rawPrecision);
  }

  @Override
  public boolean equals(Object pObj) {
    return super.equals(pObj)
        && pObj instanceof ScopedRefinablePrecision other
        && rawPrecision.equals(other.rawPrecision);
  }

  @Override
  public int hashCode() {
    return super.hashCode() * 31 + rawPrecision.hashCode();
  }
}
