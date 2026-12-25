// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableListCopy;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;
import static org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.NEXT_THREAD_NAME;
import static org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.NEXT_THREAD_VARIABLE;
import static org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.THREAD_WILDCARD_EXPRESSION;
import static org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.THREAD_WILDCARD_VALUE;

import com.google.common.base.Joiner;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.MoreCollectors;
import com.google.common.primitives.Ints;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.ConfigurationBuilder;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.CFACreator;
import org.sosy_lab.cpachecker.cfa.ast.AAstNode;
import org.sosy_lab.cpachecker.cfa.ast.AAstNode.AAstNodeRepresentation;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.c.CAstNode;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpression.BinaryOperator;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpressionBuilder;
import org.sosy_lab.cpachecker.cfa.ast.c.CDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCall;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCallAssignmentStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCallExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionCallStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CFunctionDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CIdExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CStatement;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.c.CDeclarationEdge;
import org.sosy_lab.cpachecker.cfa.types.c.CBasicType;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.cfa.types.c.CSimpleType;
import org.sosy_lab.cpachecker.cfa.types.c.CTypeQualifiers;
import org.sosy_lab.cpachecker.core.algorithm.mpor.MPOROptions;
import org.sosy_lab.cpachecker.core.algorithm.mpor.pthreads.PthreadFunctionType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.pthreads.PthreadObjectType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.pthreads.PthreadUtil;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.Sequentialization;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationUtils;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqDeclarationBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqExpressionBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqStatementBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.functions.SeqAssumeFunctionBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.functions.VerifierNondetFunctionType;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorEncoding;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.partial_order_reduction.PartialOrderReductionPrecision;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.MPORThreadBuilder;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonWitnessV2ParserUtils;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.util.cwriter.export.CConditionalExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExportExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CExpressionWrapper;
import org.sosy_lab.cpachecker.util.cwriter.export.CLogicalNotExpression;
import org.sosy_lab.cpachecker.util.cwriter.export.CLogicalOrExpression;
import org.sosy_lab.cpachecker.util.test.TestCfaUtils;
import org.sosy_lab.cpachecker.util.test.TestUtils;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.AbstractEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostVariableUpdateRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantSetEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.LocationRecord;

/**
 * Tests the export of the partial order reduction executeThreadsUntilConflict of a
 * sequentialization into a correctness witness for the concurrent input program.
 */
public class SequentializedARGToWitnessTest {

  /**
   * The concurrent input program that is sequentialized. Its main thread creates a thread that
   * executes {@code writer} first, and then two threads that both execute {@code shared}.
   */
  private static final Path INPUT_PROGRAM =
      Path.of("./test/programs/simple/concurrent/euc-ghost-witness.c");

  /** A program with statements of different {@link SequentializedGhostUpdateStatementType}s. */
  private static final Path STATEMENT_TYPES_PROGRAM_PATH =
      Path.of("./test/programs/mpor/ghost-update-statement-types.c");

  private static final Comparator<LocationRecord> BY_POSITION =
      Comparator.comparing(LocationRecord::getLine)
          .thenComparingInt(location -> location.getColumn().orElseThrow());

  // the threads of the input program, their IDs are assigned in the order of their creation

  private static final int MAIN_THREAD = MPORThreadBuilder.MAIN_THREAD_ID;

  private static final int WRITER_THREAD = MAIN_THREAD + 1;

  private static final int FIRST_SHARED_THREAD = MAIN_THREAD + 2;

  private static final int SECOND_SHARED_THREAD = MAIN_THREAD + 3;

  @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

  private CFA inputCfa;

  private SequentializationMapping mapping;

  @Before
  public void sequentializeInputProgram() throws Exception {
    Configuration config = mporConfiguration(false);
    LogManager logger = LogManager.createTestLogManager();
    ShutdownNotifier shutdownNotifier = ShutdownNotifier.createDummy();

    // this does not use TestCfaUtils because it overwrites the input file name, but the locations
    // in the witness refer to the input file.
    CFACreator cfaCreator = new CFACreator(config, logger, shutdownNotifier);
    inputCfa = cfaCreator.parseFileAndCreateCFA(ImmutableList.of(INPUT_PROGRAM.toString()));
    mapping =
        Sequentialization.tryBuildProgram(
                new MPOROptions(config),
                inputCfa,
                SequentializationUtils.of(inputCfa, config, logger, shutdownNotifier))
            .mapping();
  }

  /**
   * Returns a configuration that sequentializes with executeThreadsUntilConflict and exports it
   * into the correctness witness if {@code pPartialOrderReduction} is set.
   */
  private static Configuration mporConfiguration(boolean pPartialOrderReduction) throws Exception {
    return mporConfiguration(pPartialOrderReduction, true);
  }

  private static Configuration mporConfiguration(
      boolean pPartialOrderReduction, boolean pDefaultGhostUpdates) throws Exception {
    ConfigurationBuilder config =
        TestUtils.configurationForTest()
            .setOption("analysis.algorithm.MPOR.executeThreadsUntilConflict", "true")
            .setOption(
                "analysis.algorithm.MPOR.bitVectorEncoding", SeqBitVectorEncoding.SPARSE.name())
            .setOption(
                "analysis.algorithm.MPOR.partialOrderReductionPrecision",
                PartialOrderReductionPrecision.READ_AND_WRITE.name())
            .setOption(
                "witness.yamlexporter.sequentializedPartialOrderReduction",
                String.valueOf(pPartialOrderReduction));
    if (!pDefaultGhostUpdates) {
      String allStatements = Joiner.on(',').join(SequentializedGhostUpdateStatementType.values());
      config
          .setOption("witness.yamlexporter.sequentializedGhostUpdateStatements", allStatements)
          .setOption(
              "witness.yamlexporter.sequentializedMultipleGhostUpdateStatements", allStatements);
    }
    return config.build();
  }

  private ImmutableList<AbstractEntry> buildEntries(
      boolean pPartialOrderReduction, YAMLWitnessVersion pWitnessVersion) throws Exception {
    return buildEntries(mporConfiguration(pPartialOrderReduction), pWitnessVersion);
  }

  private ImmutableList<AbstractEntry> buildEntries(
      Configuration pConfig, YAMLWitnessVersion pWitnessVersion) throws Exception {
    return new SequentializedARGToWitness(
            pConfig,
            inputCfa,
            mapping,
            Specification.alwaysSatisfied(),
            LogManager.createTestLogManager())
        .buildEntries(pWitnessVersion);
  }

  private GhostInstrumentationEntry ghostInstrumentation() throws Exception {
    return ghostInstrumentation(true);
  }

  private GhostInstrumentationEntry ghostInstrumentation(boolean pDefaultGhostUpdates)
      throws Exception {
    return Iterables.getOnlyElement(
        Iterables.filter(
            buildEntries(mporConfiguration(true, pDefaultGhostUpdates), YAMLWitnessVersion.V2d1),
            GhostInstrumentationEntry.class));
  }

  /**
   * Returns the only edge of the input program whose statement is in the line of a ghost update.
   */
  private CFAEdge edgeAt(GhostUpdateRecord pUpdate) {
    return Iterables.getOnlyElement(
        inputCfa.edges().stream()
            .filter(edge -> edge.getRawAST().isPresent())
            .filter(edge ->
                edge.getFileLocation().getStartingLineInOrigin() == pUpdate.location().getLine())
            .collect(toImmutableList()));
  }

  /**
   * Returns the only ghost update, if they are placed at all types of statements, that is in the
   * line of {@code pStatement}, which is a statement or the condition of an {@code if} statement.
   */
  private GhostUpdateRecord ghostUpdateAt(CAstNode pStatement) throws Exception {
    // both branches of an if statement have the same condition
    int line =
        inputCfa.edges().stream()
            .filter(edge -> edge.getRawAST().equals(Optional.of(pStatement)))
            .map(edge -> edge.getFileLocation().getStartingLineInOrigin())
            .distinct()
            .collect(MoreCollectors.onlyElement());
    return ghostInstrumentation(false).getContent().ghostUpdates().stream()
        .filter(update -> update.location().getLine() == line)
        .collect(MoreCollectors.onlyElement());
  }

  /**
   * Returns the condition under which the partial order reduction of the sequentialization forces
   * the thread that executes {@code pStatement} to continue afterwards.
   */
  private CExportExpression continuationConditionAfter(CStatement pStatement) {
    return mapping
        .partialOrderReductionInstrumentation()
        .orElseThrow()
        .clausesByLabel()
        .values()
        .stream()
        .flatMap(clause -> clause.contextSwitches().stream())
        .filter(contextSwitch ->
            contextSwitch
                .originalEdge()
                .flatMap(edge -> edge.cfaEdge.getRawAST())
                .equals(Optional.of(pStatement)))
        .map(contextSwitch -> contextSwitch.continuationCondition().orElseThrow())
        .distinct()
        .collect(MoreCollectors.onlyElement());
  }

  /** Returns the declaration in {@code pCfa} that has the given type and qualified name. */
  private static <T extends CDeclaration> T findDeclaration(
      CFA pCfa, Class<T> pDeclarationClass, String pQualifiedName) {
    return pCfa.edges().stream()
        .filter(CDeclarationEdge.class::isInstance)
        .map(edge -> ((CDeclarationEdge) edge).getDeclaration())
        .filter(pDeclarationClass::isInstance)
        .map(pDeclarationClass::cast)
        .filter(declaration -> declaration.getQualifiedName().equals(pQualifiedName))
        .findFirst()
        .orElseThrow();
  }

  private static CIdExpression findVariable(CFA pCfa, String pQualifiedName) {
    return SeqExpressionBuilder.buildIdExpression(
        findDeclaration(pCfa, CVariableDeclaration.class, pQualifiedName));
  }

  /** Returns a call to the function that {@code pCfa} declares with the given name. */
  private static CFunctionCallExpression buildFunctionCall(
      CFA pCfa, String pFunctionName, CExpression... pParameters) {
    CFunctionDeclaration function =
        findDeclaration(pCfa, CFunctionDeclaration.class, pFunctionName);
    return new CFunctionCallExpression(
        FileLocation.DUMMY,
        function.getType().getReturnType(),
        SeqExpressionBuilder.buildIdExpression(function),
        ImmutableList.copyOf(pParameters),
        function);
  }

  private ImmutableList<InvariantEntry> invariants() throws Exception {
    InvariantSetEntry invariantSet =
        Iterables.getOnlyElement(
            Iterables.filter(buildEntries(true, YAMLWitnessVersion.V2d1), InvariantSetEntry.class));
    return transformedImmutableListCopy(invariantSet.content, InvariantEntry.class::cast);
  }

  /** Returns the values of the location invariants in {@code pFunction} without duplicates. */
  private ImmutableSet<String> invariantValues(String pFunction) throws Exception {
    return invariants().stream()
        .filter(invariant -> invariant.getLocation().getFunction().equals(pFunction))
        .map(InvariantEntry::getValue)
        .collect(ImmutableSet.toImmutableSet());
  }

  /**
   * Returns the invariant that the partial order reduction forces either no thread or one of {@code
   * pThreadIds} to execute next.
   */
  private String invariantAllowing(int... pThreadIds) throws UnrecognizedCodeException {
    CBinaryExpressionBuilder binaryExpressionBuilder =
        new CBinaryExpressionBuilder(inputCfa.getMachineModel(), LogManager.createTestLogManager());
    ImmutableList.Builder<CExportExpression> comparisons = ImmutableList.builder();
    for (int value : Ints.concat(new int[] {THREAD_WILDCARD_VALUE}, pThreadIds)) {
      comparisons.add(
          new CExpressionWrapper(
              binaryExpressionBuilder.buildBinaryExpression(
                  NEXT_THREAD_VARIABLE,
                  SeqExpressionBuilder.buildIntegerLiteralExpression(value),
                  BinaryOperator.EQUALS)));
    }
    return new CLogicalOrExpression(comparisons.build())
        .toASTString(AAstNodeRepresentation.ORIGINAL_NAMES);
  }

  @Test
  public void testWithoutPartialOrderReductionTheWitnessIsEmpty() throws Exception {
    AbstractEntry entry = Iterables.getOnlyElement(buildEntries(false, YAMLWitnessVersion.V2d1));
    assertThat(entry).isInstanceOf(InvariantSetEntry.class);
    assertThat(((InvariantSetEntry) entry).content).isEmpty();
  }

  @Test
  public void testWitnessVersion2d0HasNoGhostVariables() throws Exception {
    AbstractEntry entry = Iterables.getOnlyElement(buildEntries(true, YAMLWitnessVersion.V2));
    assertThat(entry).isInstanceOf(InvariantSetEntry.class);
    assertThat(((InvariantSetEntry) entry).content).isEmpty();
  }

  @Test
  public void testGhostUpdatesOnlyUseDeclaredGhostVariables() throws Exception {
    GhostInstrumentationEntry ghosts = ghostInstrumentation();
    List<GhostVariableRecord> variables = ghosts.getContent().ghostVariables();

    // the thread that EUC forces to execute next comes first, and no thread is forced initially
    assertThat(variables.getFirst().name()).isEqualTo(NEXT_THREAD_NAME);
    assertThat(variables.getFirst().initial().value())
        .isEqualTo(String.valueOf(THREAD_WILDCARD_VALUE));
    ImmutableSet<String> names =
        transformedImmutableSetCopy(variables, v -> Objects.requireNonNull(v).name());
    assertThat(names).hasSize(variables.size());

    assertThat(ghosts.getContent().ghostUpdates()).isNotEmpty();
    for (GhostUpdateRecord update : ghosts.getContent().ghostUpdates()) {
      ImmutableList<String> updatedVariables =
          transformedImmutableListCopy(update.updates(), u -> Objects.requireNonNull(u).variable());
      // every update decides anew which thread EUC forces to execute next
      assertThat(updatedVariables.getFirst()).isEqualTo(NEXT_THREAD_NAME);
      assertThat(updatedVariables).containsNoDuplicates();
      assertThat(names).containsAtLeastElementsIn(updatedVariables);
    }
  }

  @Test
  public void testGhostValuesAreCExpressionsAtTheirLocation() throws Exception {
    // this method intentionally works on strings instead of AST classes, since the witness parser
    // works on strings, not structured data.

    // the input program with the ghost variables declared, every ghost update performed right
    // before the statement at its location, and every invariant evaluated there, must be valid C,
    // i.e. the values may only use variables that are in scope at their location
    GhostInstrumentationEntry ghosts = ghostInstrumentation();
    TreeMap<LocationRecord, String> insertions = new TreeMap<>(BY_POSITION);
    for (GhostUpdateRecord update : ghosts.getContent().ghostUpdates()) {
      StringBuilder insertion = new StringBuilder();
      for (GhostVariableUpdateRecord variableUpdate : update.updates()) {
        insertion.append(variableUpdate.variable()).append(" = ");
        insertion.append(variableUpdate.value()).append("; ");
      }
      insertions.merge(update.location(), insertion.toString(), String::concat);
    }
    for (InvariantEntry invariant : invariants()) {
      insertions.merge(
          invariant.getLocation(), "(void) (" + invariant.getValue() + "); ", String::concat);
    }
    List<String> lines = new ArrayList<>(Files.readAllLines(INPUT_PROGRAM, StandardCharsets.UTF_8));
    // insert from the end, so that the positions of the other insertions stay the same
    for (Entry<LocationRecord, String> insertion : insertions.reversed().entrySet()) {
      int lineIndex = insertion.getKey().getLine() - 1;
      int columnIndex = insertion.getKey().getColumn().orElseThrow() - 1;
      String line = lines.get(lineIndex);
      lines.set(
          lineIndex,
          line.substring(0, columnIndex) + insertion.getValue() + line.substring(columnIndex));
    }
    StringBuilder program = new StringBuilder();
    for (GhostVariableRecord variable : ghosts.getContent().ghostVariables()) {
      program.append(variable.type()).append(' ').append(variable.name());
      program.append(" = ").append(variable.initial().value()).append(";\n");
    }
    program.append(String.join("\n", lines)).append('\n');

    assertThat(TestCfaUtils.makeCfaFromString(program.toString())).isNotNull();
  }

  @Test
  public void testInvariantsAllowTheThreadsThatExecuteTheFunction() throws Exception {
    assertThat(invariantValues("main")).containsExactly(invariantAllowing(MAIN_THREAD));
    assertThat(invariantValues("writer")).containsExactly(invariantAllowing(WRITER_THREAD));
    // two threads execute shared, so a forced thread may execute it if it is either of them
    assertThat(invariantValues("shared"))
        .containsExactly(invariantAllowing(FIRST_SHARED_THREAD, SECOND_SHARED_THREAD));
  }

  @Test
  public void testSharedFunctionDoesNotForceAThread() throws Exception {
    ImmutableList<GhostUpdateRecord> sharedUpdates =
        ghostInstrumentation(false).getContent().ghostUpdates().stream()
            .filter(update -> update.location().getFunction().equals("shared"))
            .collect(toImmutableList());

    // a ghost update cannot know which of the two threads executes it
    assertThat(sharedUpdates).isNotEmpty();
    for (GhostUpdateRecord update : sharedUpdates) {
      assertThat(update.updates())
          .containsExactly(
              GhostVariableUpdateRecord.cExpression(
                  NEXT_THREAD_NAME, String.valueOf(THREAD_WILDCARD_VALUE)));
    }
  }

  @Test
  public void testWriterContinuesIfItDoesNotConflict() throws Exception {
    CStatement statement =
        SeqStatementBuilder.buildExpressionAssignmentStatement(
            findVariable(inputCfa, "x"), CIntegerLiteralExpression.ONE);
    GhostUpdateRecord update = ghostUpdateAt(statement);

    // the writer continues with y = 1 unless another thread may still access y
    GhostVariableUpdateRecord nextThread = update.updates().getFirst();
    assertThat(nextThread.variable()).isEqualTo(NEXT_THREAD_NAME);
    CExportExpression noConflict = continuationConditionAfter(statement);
    assertThat(noConflict).isInstanceOf(CLogicalNotExpression.class);
    assertThat(nextThread.value())
        .isEqualTo(
            new CConditionalExpression(
                    noConflict,
                    new CExpressionWrapper(
                        SeqExpressionBuilder.buildIntegerLiteralExpression(WRITER_THREAD)),
                    THREAD_WILDCARD_EXPRESSION)
                .toASTString(AAstNodeRepresentation.ORIGINAL_NAMES));
    // and it updates the bit vectors of what it can still reach
    assertThat(update.updates().size()).isGreaterThan(1);
  }

  @Test
  public void testGhostUpdatesTellApartTheBranchesOfAnIfStatement() throws Exception {
    CBinaryExpression ifCondition =
        new CBinaryExpressionBuilder(inputCfa.getMachineModel(), LogManager.createTestLogManager())
            .buildBinaryExpression(
                findVariable(inputCfa, "main::a"),
                CIntegerLiteralExpression.ONE,
                BinaryOperator.EQUALS);
    GhostUpdateRecord update = ghostUpdateAt(ifCondition);
    CExportExpression condition = new CExpressionWrapper(ifCondition);

    // the then branch continues the clause of the main thread, so it keeps the values, but the else
    // branch ends the main thread, so no thread is forced and nothing is reachable anymore
    assertThat(update.updates().getFirst())
        .isEqualTo(
            GhostVariableUpdateRecord.cExpression(
                NEXT_THREAD_NAME,
                new CConditionalExpression(
                        condition,
                        new CExpressionWrapper(NEXT_THREAD_VARIABLE),
                        THREAD_WILDCARD_EXPRESSION)
                    .toASTString(AAstNodeRepresentation.ORIGINAL_NAMES)));
    assertThat(update.updates().size()).isGreaterThan(1);
    for (GhostVariableUpdateRecord bitVectorUpdate :
        update.updates().subList(1, update.updates().size())) {
      CIdExpression bitVector =
          TestCfaUtils.makeVariable(bitVectorUpdate.variable(), CNumericTypes.UNSIGNED_INT);
      assertThat(bitVectorUpdate.value())
          .isEqualTo(
              new CConditionalExpression(
                      condition,
                      new CExpressionWrapper(bitVector),
                      new CExpressionWrapper(CIntegerLiteralExpression.ZERO))
                  .toASTString(AAstNodeRepresentation.ORIGINAL_NAMES));
    }
  }

  @Test
  public void testGhostUpdatesAreOnlyAtStatementsThatValidatorsSupport() throws Exception {
    ImmutableSet.Builder<AAstNode> threadCreations = ImmutableSet.builder();
    ImmutableSet.Builder<AAstNode> otherStatements = ImmutableSet.builder();
    for (GhostUpdateRecord update : ghostInstrumentation().getContent().ghostUpdates()) {
      CFAEdge edge = edgeAt(update);
      AAstNode statement = edge.getRawAST().orElseThrow();
      if (PthreadUtil.isCallToPthreadFunction(edge, PthreadFunctionType.PTHREAD_CREATE)) {
        threadCreations.add(statement);
      } else {
        otherStatements.add(statement);
        // validators support only one ghost update per assignment
        assertWithMessage(statement.toASTString()).that(update.updates()).hasSize(1);
        assertThat(update.updates().getFirst().variable()).isEqualTo(NEXT_THREAD_NAME);
      }
    }
    // the clauses that end at the if statement and the return statements have no update
    CFunctionCall threadCreation =
        (CFunctionCall) Iterables.getOnlyElement(threadCreations.build());
    assertThat(PthreadUtil.extractPthreadObject(threadCreation, PthreadObjectType.PTHREAD_T))
        .isEqualTo(findVariable(inputCfa, "main::t3"));
    assertThat(otherStatements.build())
        .containsExactly(
            SeqStatementBuilder.buildExpressionAssignmentStatement(
                findVariable(inputCfa, "x"), CIntegerLiteralExpression.ONE),
            findDeclaration(inputCfa, CVariableDeclaration.class, "main::a"));
  }

  @Test
  public void testGhostUpdateStatementTypes() throws Exception {
    CFA cfa = TestCfaUtils.makeCfaFromFile(STATEMENT_TYPES_PROGRAM_PATH.toString());
    CBinaryExpressionBuilder binaryExpressionBuilder =
        new CBinaryExpressionBuilder(cfa.getMachineModel(), LogManager.createTestLogManager());
    CIdExpression flag = findVariable(cfa, "flag");
    CIdExpression x = findVariable(cfa, "x");
    CIntegerLiteralExpression zero = CIntegerLiteralExpression.ZERO;
    CIntegerLiteralExpression one = CIntegerLiteralExpression.ONE;

    ImmutableMap<CAstNode, SequentializedGhostUpdateStatementType> expectedTypes =
        ImmutableMap.<CAstNode, SequentializedGhostUpdateStatementType>builder()
            // int y = 1;
            .put(
                findDeclaration(cfa, CVariableDeclaration.class, "main::y"),
                SequentializedGhostUpdateStatementType.ASSIGNMENT)
            // int z;
            .put(
                findDeclaration(cfa, CVariableDeclaration.class, "main::z"),
                SequentializedGhostUpdateStatementType.DECLARATION)
            // x += 3;
            .put(
                SeqStatementBuilder.buildExpressionAssignmentStatement(
                    x,
                    binaryExpressionBuilder.buildBinaryExpression(
                        x,
                        SeqExpressionBuilder.buildIntegerLiteralExpression(3),
                        BinaryOperator.PLUS)),
                SequentializedGhostUpdateStatementType.ASSIGNMENT)
            // x = __VERIFIER_nondet_int();
            .put(
                new CFunctionCallAssignmentStatement(
                    FileLocation.DUMMY,
                    x,
                    buildFunctionCall(cfa, VerifierNondetFunctionType.INT.getName())),
                SequentializedGhostUpdateStatementType.ASSIGNMENT)
            // x++;
            .put(
                SeqStatementBuilder.buildIncrementStatement(x, binaryExpressionBuilder),
                SequentializedGhostUpdateStatementType.INCREMENT_OR_DECREMENT)
            // flag = 4;
            .put(
                SeqStatementBuilder.buildExpressionAssignmentStatement(
                    flag, SeqExpressionBuilder.buildIntegerLiteralExpression(4)),
                SequentializedGhostUpdateStatementType.ATOMIC_ASSIGNMENT)
            // __VERIFIER_atomic_begin();
            .put(
                new CFunctionCallStatement(
                    FileLocation.DUMMY,
                    buildFunctionCall(cfa, PthreadFunctionType.VERIFIER_ATOMIC_BEGIN.name)),
                SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_BEGIN)
            // pthread_join(0, 0);
            .put(
                new CFunctionCallStatement(
                    FileLocation.DUMMY,
                    buildFunctionCall(cfa, PthreadFunctionType.PTHREAD_JOIN.name, zero, zero)),
                SequentializedGhostUpdateStatementType.PTHREAD_JOIN)
            // x = pthread_join(1, 0);
            .put(
                new CFunctionCallAssignmentStatement(
                    FileLocation.DUMMY,
                    x,
                    buildFunctionCall(cfa, PthreadFunctionType.PTHREAD_JOIN.name, one, zero)),
                SequentializedGhostUpdateStatementType.OTHER_FUNCTION_CALL)
            // abort();
            .put(
                new CFunctionCallStatement(
                    FileLocation.DUMMY,
                    buildFunctionCall(
                        cfa, SeqAssumeFunctionBuilder.ABORT_FUNCTION_DECLARATION.getName())),
                SequentializedGhostUpdateStatementType.OTHER_FUNCTION_CALL)
            .buildOrThrow();

    Set<AAstNode> foundStatements = new HashSet<>();
    for (CFAEdge edge : cfa.edges()) {
      Optional<AAstNode> statement = edge.getRawAST();
      if (statement.isPresent() && expectedTypes.containsKey(statement.orElseThrow())) {
        foundStatements.add(statement.orElseThrow());
        assertWithMessage(edge.getRawStatement())
            .that(SequentializedGhostUpdateStatementType.of(edge))
            .isEqualTo(expectedTypes.get(statement.orElseThrow()));
      }
    }
    assertThat(foundStatements).isEqualTo(expectedTypes.keySet());
  }

  @Test
  public void testUnsignedShortGhostVariableHasTypeThatValidatorsSupport() {
    CVariableDeclaration declaration =
        SeqDeclarationBuilder.buildVariableDeclaration(
            true,
            CNumericTypes.UNSIGNED_SHORT_INT,
            "ghost",
            new CInitializerExpression(FileLocation.DUMMY, CIntegerLiteralExpression.ZERO));
    // the same type, but without the optional "int" that validators do not support
    CSimpleType expectedType =
        new CSimpleType(
            CTypeQualifiers.NONE,
            CBasicType.UNSPECIFIED,
            /* pIsLong= */ false,
            /* pIsShort= */ true,
            /* pIsSigned= */ false,
            /* pIsUnsigned= */ true,
            /* pIsComplex= */ false,
            /* pIsImaginary= */ false,
            /* pIsLongLong= */ false);
    assertThat(expectedType.getCanonicalType()).isEqualTo(CNumericTypes.UNSIGNED_SHORT_INT);
    assertThat(
            SequentializedPartialOrderReductionToWitness.toGhostVariableRecord(declaration).type())
        .isEqualTo(expectedType.toString());
  }

  @Test
  public void testExportedWitnessIsParsable() throws Exception {
    SequentializedARGToWitness exporter =
        new SequentializedARGToWitness(
            mporConfiguration(true),
            inputCfa,
            mapping,
            Specification.alwaysSatisfied(),
            LogManager.createTestLogManager());
    ImmutableList<AbstractEntry> entries = exporter.buildEntries(YAMLWitnessVersion.V2d2);
    Path witness = temporaryFolder.newFile("witness.yml").toPath();
    assertThat(exporter.exportEntries(entries, witness)).isTrue();

    List<AbstractEntry> parsedEntries = AutomatonWitnessV2ParserUtils.parseYAML(witness);
    assertThat(AutomatonWitnessV2ParserUtils.getWitnessVersion(parsedEntries))
        .hasValue(YAMLWitnessVersion.V2d2);
    assertThat(parsedEntries).hasSize(2);
    assertThat(parsedEntries.get(1)).isEqualTo(entries.get(1));
    assertThat(((InvariantSetEntry) parsedEntries.getFirst()).content)
        .hasSize(((InvariantSetEntry) entries.getFirst()).content.size());
  }
}
