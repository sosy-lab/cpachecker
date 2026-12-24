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
import static org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.THREAD_WILDCARD_VALUE;

import com.google.common.base.CharMatcher;
import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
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
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.c.CInitializerExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.ast.c.CVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.types.c.CNumericTypes;
import org.sosy_lab.cpachecker.core.algorithm.mpor.MPOROptions;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.Sequentialization;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationUtils;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.builder.SeqDeclarationBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorEncoding;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.partial_order_reduction.PartialOrderReductionPrecision;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.cpa.automaton.AutomatonWitnessV2ParserUtils;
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

  private static final Comparator<LocationRecord> BY_POSITION =
      Comparator.comparing(LocationRecord::getLine)
          .thenComparingInt(location -> location.getColumn().orElseThrow());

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

  /** Returns the source code from the location of {@code pUpdate} to the end of its line. */
  private static String sourceCodeAt(GhostUpdateRecord pUpdate) throws IOException {
    LocationRecord location = pUpdate.location();
    return Files.readAllLines(INPUT_PROGRAM, StandardCharsets.UTF_8)
        .get(location.getLine() - 1)
        .substring(location.getColumn().orElseThrow() - 1);
  }

  private ImmutableList<InvariantEntry> invariants() throws Exception {
    InvariantSetEntry invariantSet =
        Iterables.getOnlyElement(
            Iterables.filter(buildEntries(true, YAMLWitnessVersion.V2d1), InvariantSetEntry.class));
    return transformedImmutableListCopy(invariantSet.content, InvariantEntry.class::cast);
  }

  /** Returns the threads that the location invariants in {@code pFunction} allow to execute. */
  private ImmutableSet<Integer> allowedThreads(String pFunction) throws Exception {
    ImmutableList<InvariantEntry> invariants =
        invariants().stream()
            .filter(invariant -> invariant.getLocation().getFunction().equals(pFunction))
            .collect(toImmutableList());
    assertThat(invariants).isNotEmpty();
    ImmutableSet.Builder<Integer> rThreads = ImmutableSet.builder();
    for (InvariantEntry invariant : invariants) {
      ImmutableSet<Integer> comparedThreads = comparedThreads(invariant.getValue());
      // every invariant allows that the reduction forces no thread to execute next
      assertThat(comparedThreads).contains(THREAD_WILDCARD_VALUE);
      for (int thread : comparedThreads) {
        if (thread != THREAD_WILDCARD_VALUE) {
          rThreads.add(thread);
        }
      }
    }
    return rThreads.build();
  }

  /**
   * Returns the thread IDs that the location invariant {@code pInvariant} compares {@link
   * SequentializedPartialOrderReductionToWitness#NEXT_THREAD_NAME} with. The invariant must be a
   * disjunction of such comparisons.
   */
  private static ImmutableSet<Integer> comparedThreads(String pInvariant) {
    String comparison = NEXT_THREAD_NAME + " == ";
    ImmutableSet.Builder<Integer> rThreads = ImmutableSet.builder();
    for (String disjunct :
        Splitter.on(" || ").trimResults(CharMatcher.anyOf("()")).split(pInvariant)) {
      assertThat(disjunct).startsWith(comparison);
      rThreads.add(Integer.parseInt(disjunct.substring(comparison.length())));
    }
    return rThreads.build();
  }

  private static int lineContaining(String pKeyword) throws IOException {
    List<String> lines = Files.readAllLines(INPUT_PROGRAM, StandardCharsets.UTF_8);
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains(pKeyword)) {
        return i + 1;
      }
    }
    throw new AssertionError("no line contains " + pKeyword);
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
    GhostInstrumentationEntry ghosts = ghostInstrumentation();

    // the input program with the ghost variables declared, every ghost update performed right
    // before the statement at its location, and every invariant evaluated there, must be valid C,
    // i.e. the values may only use variables that are in scope at their location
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
    ImmutableSet<Integer> mainThreads = allowedThreads("main");
    ImmutableSet<Integer> writerThreads = allowedThreads("writer");
    ImmutableSet<Integer> sharedThreads = allowedThreads("shared");

    assertThat(mainThreads).containsExactly(0);
    assertThat(writerThreads).hasSize(1);
    // two threads execute shared, so a forced thread may execute it if it is either of them
    assertThat(sharedThreads).hasSize(2);
    assertThat(writerThreads).containsNoneIn(sharedThreads);
    assertThat(writerThreads).containsNoneIn(mainThreads);
    assertThat(sharedThreads).containsNoneIn(mainThreads);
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
    int writerThread = Iterables.getOnlyElement(allowedThreads("writer"));
    int line = lineContaining("x = 1;");
    GhostUpdateRecord update =
        Iterables.getOnlyElement(
            ghostInstrumentation(false).getContent().ghostUpdates().stream()
                .filter(u -> u.location().getLine() == line)
                .collect(toImmutableList()));

    // the writer continues with y = 1 unless another thread may still access y
    GhostVariableUpdateRecord nextThread = update.updates().getFirst();
    assertThat(nextThread.variable()).isEqualTo(NEXT_THREAD_NAME);
    assertThat(nextThread.value()).startsWith("(!(");
    assertThat(nextThread.value())
        .endsWith(" ? " + writerThread + " : " + THREAD_WILDCARD_VALUE + ")");
    // and it updates the bit vectors of what it can still reach
    assertThat(update.updates().size()).isGreaterThan(1);
  }

  @Test
  public void testGhostUpdatesTellApartTheBranchesOfAnIfStatement() throws Exception {
    int line = lineContaining("if (a == 1)");
    GhostUpdateRecord update =
        Iterables.getOnlyElement(
            ghostInstrumentation(false).getContent().ghostUpdates().stream()
                .filter(u -> u.location().getLine() == line)
                .collect(toImmutableList()));

    // the then branch continues the clause of the main thread, so it keeps the values, but the else
    // branch ends the main thread, so no thread is forced and nothing is reachable anymore
    assertThat(update.updates().getFirst())
        .isEqualTo(
            GhostVariableUpdateRecord.cExpression(
                NEXT_THREAD_NAME,
                "(a == 1 ? " + NEXT_THREAD_NAME + " : " + THREAD_WILDCARD_VALUE + ")"));
    assertThat(update.updates().size()).isGreaterThan(1);
    for (GhostVariableUpdateRecord bitVectorUpdate :
        update.updates().subList(1, update.updates().size())) {
      assertThat(bitVectorUpdate.value())
          .isEqualTo("(a == 1 ? " + bitVectorUpdate.variable() + " : 0)");
    }
  }

  @Test
  public void testGhostUpdatesAreOnlyAtStatementsThatValidatorsSupport() throws Exception {
    ImmutableSet.Builder<String> statements = ImmutableSet.builder();
    for (GhostUpdateRecord update : ghostInstrumentation().getContent().ghostUpdates()) {
      String statement = sourceCodeAt(update);
      statements.add(statement);
      if (!statement.startsWith("pthread_create(")) {
        // validators support only one ghost update per assignment
        assertWithMessage(statement).that(update.updates()).hasSize(1);
        assertThat(update.updates().getFirst().variable()).isEqualTo(NEXT_THREAD_NAME);
      }
    }
    // the clauses that end at the if statement and the return statements have no update
    assertThat(statements.build())
        .containsExactly("x = 1;", "pthread_create(&t3, 0, shared, 0);", "int a = y;");
  }

  @Test
  public void testGhostUpdateStatementTypes() throws Exception {
    CFA cfa =
        TestCfaUtils.makeCfaFromString(
            """
            typedef _Atomic int atomic_int;
            extern void __VERIFIER_atomic_begin(void);
            extern int pthread_join(unsigned long t, void **r);
            extern int nondet(void);
            extern void abort(void);
            atomic_int flag;
            int x;
            int main() {
              int y = 1;
              int z;
              x += 3;
              x = nondet();
              x++;
              flag = 4;
              __VERIFIER_atomic_begin();
              pthread_join(0, 0);
              x = pthread_join(1, 0);
              abort();
              return 0;
            }
            """);
    ImmutableMap<String, SequentializedGhostUpdateStatementType> expectedTypes =
        ImmutableMap.<String, SequentializedGhostUpdateStatementType>builder()
            .put("int y = 1;", SequentializedGhostUpdateStatementType.ASSIGNMENT)
            .put("int z;", SequentializedGhostUpdateStatementType.DECLARATION)
            .put("x += 3;", SequentializedGhostUpdateStatementType.ASSIGNMENT)
            .put("x = nondet();", SequentializedGhostUpdateStatementType.ASSIGNMENT)
            .put("x++;", SequentializedGhostUpdateStatementType.INCREMENT_OR_DECREMENT)
            .put("flag = 4;", SequentializedGhostUpdateStatementType.ATOMIC_ASSIGNMENT)
            .put(
                "__VERIFIER_atomic_begin();",
                SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_BEGIN)
            .put("pthread_join(0, 0);", SequentializedGhostUpdateStatementType.PTHREAD_JOIN)
            .put(
                "x = pthread_join(1, 0);",
                SequentializedGhostUpdateStatementType.OTHER_FUNCTION_CALL)
            .put("abort();", SequentializedGhostUpdateStatementType.OTHER_FUNCTION_CALL)
            .buildOrThrow();
    Set<String> foundStatements = new HashSet<>();
    for (CFAEdge edge : cfa.edges()) {
      SequentializedGhostUpdateStatementType expectedType =
          expectedTypes.get(edge.getRawStatement());
      if (expectedType != null) {
        foundStatements.add(edge.getRawStatement());
        assertWithMessage(edge.getRawStatement())
            .that(SequentializedGhostUpdateStatementType.of(edge))
            .isEqualTo(expectedType);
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
    assertThat(
            SequentializedPartialOrderReductionToWitness.toGhostVariableRecord(declaration).type())
        .isEqualTo("unsigned short");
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
