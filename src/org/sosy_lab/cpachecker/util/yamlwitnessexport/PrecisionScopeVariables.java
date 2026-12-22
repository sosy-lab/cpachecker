// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import static com.google.common.base.Preconditions.checkArgument;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;

import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import com.google.common.collect.FluentIterable;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.ast.AParameterDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.AVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.AbstractSimpleDeclaration;
import org.sosy_lab.cpachecker.cfa.model.ADeclarationEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.util.CFATraversal;
import org.sosy_lab.cpachecker.util.CFATraversal.DefaultCFAVisitor;
import org.sosy_lab.cpachecker.util.CFATraversal.TraversalProcess;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.ast.AstCfaRelation;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.PrecisionScope;

/**
 * The variables of the input program that the scopes of a precision witness can name, by their
 * names in the input program. Such a name denotes the same variable everywhere in its scope.
 */
public final class PrecisionScopeVariables {

  private final CFA cfa;
  private final AstCfaRelation astCfaRelation;
  private final Supplier<ImmutableMap<String, AbstractSimpleDeclaration>> globalVariables;
  private final Supplier<ImmutableSetMultimap<String, AbstractSimpleDeclaration>>
      declaredVariablesPerFunction;
  private final Supplier<ImmutableSet<CFANode>> loopHeads;
  private final Supplier<ImmutableListMultimap<String, ADeclarationEdge>> localDeclarations;

  /** Requires the relation of the CFA to the AST of the program, i.e., a program in C. */
  public PrecisionScopeVariables(CFA pCfa) {
    checkArgument(pCfa.getAstCfaRelation() != null, "No relation of the CFA to the AST");
    cfa = pCfa;
    astCfaRelation = pCfa.getAstCfaRelation();
    globalVariables =
        Suppliers.memoize(() ->
            byUniqueName(
                FluentIterable.from(astCfaRelation.getGlobalVariables().orElseThrow())
                    // A static local variable or a static one of a file has another name
                    .filter(variable -> variable.getName().equals(variable.getOrigName()))));
    localDeclarations = Suppliers.memoize(() -> localDeclarations(pCfa));
    declaredVariablesPerFunction =
        Suppliers.memoize(() ->
            declaredVariablesPerFunction(pCfa, astCfaRelation, localDeclarations.get().values()));
    loopHeads = Suppliers.memoize(() -> PrecisionScope.loopHeadsOf(pCfa));
  }

  private static ImmutableListMultimap<String, ADeclarationEdge> localDeclarations(CFA pCfa) {
    return CFAUtils.allEdges(pCfa)
        .filter(ADeclarationEdge.class)
        .filter(edge -> edge.getDeclaration() instanceof AVariableDeclaration)
        .index(edge -> edge.getDeclaration().getQualifiedName());
  }

  private static ImmutableSetMultimap<String, AbstractSimpleDeclaration>
      declaredVariablesPerFunction(
          CFA pCfa, AstCfaRelation pAstCfaRelation, Iterable<ADeclarationEdge> pDeclarations) {
    // Many nodes have the same set, and the set after a declaration includes the one before it.
    // Without skipping these, the effort is quadratic for a function with many declarations.
    Set<Set<AVariableDeclaration>> included = Sets.newIdentityHashSet();
    for (ADeclarationEdge edge : pDeclarations) {
      CFANode node = edge.getPredecessor();
      Set<AVariableDeclaration> before = pAstCfaRelation.getDeclaredLocalVariablesByCfaNode(node);
      // Otherwise, the set before can have variables of a block that ended there
      boolean allInScope = before == pAstCfaRelation.getAstLocalVariablesInScopeByCfaNode(node);
      if (allInScope
          && edge.getDeclaration() instanceof AVariableDeclaration variable
          && pAstCfaRelation
              .getDeclaredLocalVariablesByCfaNode(edge.getSuccessor())
              .contains(variable)) {
        included.add(before);
      }
    }

    ImmutableSetMultimap.Builder<String, AbstractSimpleDeclaration> variables =
        ImmutableSetMultimap.builder();
    for (CFANode node : pCfa.nodes()) {
      Set<AVariableDeclaration> localVariables =
          pAstCfaRelation.getDeclaredLocalVariablesByCfaNode(node);
      if (included.add(localVariables)) {
        variables.putAll(node.getFunctionName(), localVariables);
      }
      variables.putAll(
          node.getFunctionName(), pAstCfaRelation.getDeclaredParametersByCfaNode(node));
    }
    return variables.build();
  }

  /**
   * Maps the names in the input program to the variables, but leaves out a name of several
   * variables and the variables CPAchecker introduced.
   */
  private static ImmutableMap<String, AbstractSimpleDeclaration> byUniqueName(
      Iterable<? extends AbstractSimpleDeclaration> pVariables) {
    SequencedMap<String, AbstractSimpleDeclaration> variablesByName = new LinkedHashMap<>();
    Set<String> ambiguousNames = new HashSet<>();
    for (AbstractSimpleDeclaration variable : pVariables) {
      if (isIntroducedByCpachecker(variable)) {
        continue;
      }
      AbstractSimpleDeclaration other =
          variablesByName.putIfAbsent(variable.getOrigName(), variable);
      // The same variable can be declared by several objects
      if (other != null && !other.getQualifiedName().equals(variable.getQualifiedName())) {
        ambiguousNames.add(variable.getOrigName());
      }
    }
    variablesByName.keySet().removeAll(ambiguousNames);
    return ImmutableMap.copyOf(variablesByName);
  }

  /** The global variables, which the global scope names. */
  public ImmutableMap<String, AbstractSimpleDeclaration> globalVariables() {
    return globalVariables.get();
  }

  /**
   * The variables the scope of the given function names, which are in scope at all its locations:
   * its parameters and the global variables, if no local variable of the function hides them.
   */
  public ImmutableMap<String, AbstractSimpleDeclaration> variablesIn(String pFunction) {
    Set<AbstractSimpleDeclaration> declared = declaredVariablesPerFunction.get().get(pFunction);
    ImmutableSet<String> declaredNames =
        transformedImmutableSetCopy(declared, AbstractSimpleDeclaration::getOrigName);
    return ImmutableMap.<String, AbstractSimpleDeclaration>builder()
        .putAll(Maps.filterValues(byUniqueName(declared), AParameterDeclaration.class::isInstance))
        .putAll(Maps.filterKeys(globalVariables(), name -> !declaredNames.contains(name)))
        .buildOrThrow();
  }

  /**
   * The variables in scope at the given node, which the scope of its location names, or nothing if
   * they are unknown.
   */
  public Optional<ImmutableMap<String, AbstractSimpleDeclaration>> variablesAt(CFANode pNode) {
    return astCfaRelation
        .getVariablesAndParametersInScope(pNode)
        .map(variables ->
            byUniqueName(
                // The global variables of the relation include the static local variables of all
                // functions, which CPAchecker renamed
                variables.filter(variable ->
                    variable.getName().equals(variable.getOrigName())
                        || declaredVariablesPerFunction
                            .get()
                            .containsEntry(pNode.getFunctionName(), variable))));
  }

  /** A node at which a location scope starts that names the given variable. */
  public record NamedVariable(AVariableDeclaration variable, CFANode node) {}

  /**
   * The given local variable with the first node after its declaration at which a location scope
   * starts that names the variable, or nothing if the variable goes out of scope before.
   *
   * @param pQualifiedName the name of the variable in CPAchecker, e.g., {@code main::i}
   */
  public Optional<NamedVariable> firstNodeNamingAfterDeclaration(String pQualifiedName) {
    return localDeclarations.get().get(pQualifiedName).stream()
        .filter(edge -> !isIntroducedByCpachecker((AVariableDeclaration) edge.getDeclaration()))
        .map(edge ->
            firstNodeNaming(edge.getSuccessor(), (AVariableDeclaration) edge.getDeclaration()))
        .flatMap(Optional::stream)
        .findFirst();
  }

  private Optional<NamedVariable> firstNodeNaming(CFANode pStart, AVariableDeclaration pVariable) {
    List<CFANode> naming = new ArrayList<>(1);
    CFATraversal.dfs()
        .ignoreFunctionCalls()
        .traverseOnce(
            pStart,
            new DefaultCFAVisitor() {
              @Override
              public TraversalProcess visitNode(CFANode pNode) {
                if (PrecisionScope.localPrecisionScopeFor(pNode, cfa, loopHeads.get()).isEmpty()) {
                  return TraversalProcess.CONTINUE;
                }
                if (!astCfaRelation
                    .getAstLocalVariablesInScopeByCfaNode(pNode)
                    .contains(pVariable)) {
                  // The block of the variable ended
                  return TraversalProcess.SKIP;
                }
                naming.add(pNode);
                return TraversalProcess.ABORT;
              }
            });
    return naming.stream().findFirst().map(node -> new NamedVariable(pVariable, node));
  }

  private static boolean isIntroducedByCpachecker(AbstractSimpleDeclaration pVariable) {
    return pVariable.getName().contains("__CPAchecker_");
  }
}
