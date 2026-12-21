// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization;

import static com.google.common.truth.Truth.assertThat;
import static org.sosy_lab.common.collect.Collections3.transformedImmutableSetCopy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.ConfigurationBuilder;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.CFACreator;
import org.sosy_lab.cpachecker.cfa.ast.AVariableDeclaration;
import org.sosy_lab.cpachecker.cfa.ast.c.CIntegerLiteralExpression;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFALabelNode;
import org.sosy_lab.cpachecker.core.algorithm.mpor.MPOROptions;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.Sequentialization.SequentializationResult;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.BlockOrigin;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ContextSwitch;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.GhostUpdate;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.SequentializedPartialOrderReductionInstrumentation;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ThreadClause;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ast.custom_statements.MultiSelectionStatementEncoding;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.ghost_elements.bit_vector.SeqBitVectorEncoding;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.nondeterminism.NondeterminismSource;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.partial_order_reduction.PartialOrderReductionPrecision;
import org.sosy_lab.cpachecker.core.algorithm.mpor.thread.CFAEdgeForThread;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.cwriter.export.CExpressionWrapper;
import org.sosy_lab.cpachecker.util.test.TestCfaUtils;
import org.sosy_lab.cpachecker.util.test.TestUtils;

/**
 * Tests that the {@link SequentializationMapping} of a sequentialization relates its elements back
 * to the input program, for the encodings that the sequentialization can be written in.
 */
@RunWith(Parameterized.class)
public class SequentializationMappingTest {

  /** The concurrent input program that is sequentialized. */
  private static final Path INPUT_PROGRAM =
      Path.of("./test/programs/simple/concurrent/pthread-lazy01.i");

  @Parameters(name = "{0}")
  public static List<Object[]> encodings() {
    return ImmutableList.of(
        new Object[] {"default", ImmutableMap.of()},
        new Object[] {
          "if-else chains",
          ImmutableMap.of(
              "selectionEncodingForStatements",
                  MultiSelectionStatementEncoding.IF_ELSE_CHAIN.name(),
              "selectionEncodingForThreads", MultiSelectionStatementEncoding.IF_ELSE_CHAIN.name(),
              "nondeterminismSource", NondeterminismSource.NEXT_THREAD_AND_NUM_STATEMENTS.name()),
        },
        new Object[] {
          "binary search trees",
          ImmutableMap.of(
              "selectionEncodingForStatements",
                  MultiSelectionStatementEncoding.BINARY_SEARCH_TREE.name(),
              "selectionEncodingForThreads",
                  MultiSelectionStatementEncoding.BINARY_SEARCH_TREE.name(),
              "nondeterminismSource", NondeterminismSource.NEXT_THREAD_AND_NUM_STATEMENTS.name()),
        },
        new Object[] {
          "dense bit vectors",
          ImmutableMap.of(
              "bitVectorEncoding", SeqBitVectorEncoding.HEXADECIMAL.name(),
              "executeThreadsUntilConflict", "true",
              "partialOrderReductionPrecision", PartialOrderReductionPrecision.ACCESS_ONLY.name()),
        },
        new Object[] {
          "sparse bit vectors",
          ImmutableMap.of(
              "bitVectorEncoding", SeqBitVectorEncoding.SPARSE.name(),
              "executeThreadsUntilConflict", "true",
              "partialOrderReductionPrecision",
                  PartialOrderReductionPrecision.READ_AND_WRITE.name()),
        },
        new Object[] {
          "sparse bit vectors with next_thread nondeterminism",
          ImmutableMap.of(
              "bitVectorEncoding", SeqBitVectorEncoding.SPARSE.name(),
              "executeThreadsUntilConflict", "true",
              "partialOrderReductionPrecision",
                  PartialOrderReductionPrecision.READ_AND_WRITE.name(),
              "nondeterminismSource", NondeterminismSource.NEXT_THREAD.name(),
              "selectionEncodingForThreads", MultiSelectionStatementEncoding.SWITCH_CASE.name()),
        },
        new Object[] {
          "array program counters and long names",
          ImmutableMap.of("scalarProgramCounters", "false", "shortVariableNames", "false"),
        });
  }

  @Parameter(0)
  public String encodingName;

  @Parameter(1)
  public ImmutableMap<String, String> encodingOptions;

  private CFA inputCfa;

  private CFA outputCfa;

  private SequentializationMapping mapping;

  @Before
  public void sequentializeInputProgram() throws Exception {
    ConfigurationBuilder configBuilder = TestUtils.configurationForTest();
    for (Entry<String, String> option : encodingOptions.entrySet()) {
      configBuilder.setOption("analysis.algorithm.MPOR." + option.getKey(), option.getValue());
    }
    Configuration config = configBuilder.build();
    LogManager logger = LogManager.createTestLogManager();
    ShutdownNotifier shutdownNotifier = ShutdownNotifier.createDummy();

    // this does not use TestCfaUtils because it overwrites the input file name, but the unit tests
    // here check the input file name.
    CFACreator cfaCreator = new CFACreator(config, logger, shutdownNotifier);
    inputCfa = cfaCreator.parseFileAndCreateCFA(ImmutableList.of(INPUT_PROGRAM.toString()));

    SequentializationResult result =
        Sequentialization.tryBuildProgram(
            new MPOROptions(config),
            inputCfa,
            SequentializationUtils.of(inputCfa, config, logger, shutdownNotifier));
    mapping = result.mapping();
    outputCfa = TestCfaUtils.makeCfaFromString(result.program());
  }

  /**
   * Returns the lines of {@link #INPUT_PROGRAM} that contain {@code pKeyword}, so that the tests do
   * not have to be updated whenever the input program changes.
   */
  private static ImmutableList<Integer> linesContaining(String pKeyword) throws IOException {
    ImmutableList<String> lines =
        ImmutableList.copyOf(Files.readAllLines(INPUT_PROGRAM, StandardCharsets.UTF_8));
    ImmutableList.Builder<Integer> rLines = ImmutableList.builder();
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains(pKeyword)) {
        rLines.add(i + 1);
      }
    }
    ImmutableList<Integer> rResult = rLines.build();
    assertThat(rResult).isNotEmpty();
    return rResult;
  }

  @Test
  public void testBlockOriginsCoverAllLabelsOfOutputProgram() {
    ImmutableMap<String, BlockOrigin> blockOrigins = mapping.blockOriginsByLabel();

    assertThat(blockOrigins).isNotEmpty();
    // every label of the output program that belongs to a block must be mapped back, otherwise
    // statements of the counterexample cannot be assigned to a thread
    ImmutableSet<String> labels =
        CFAUtils.allEdges(outputCfa)
            .transform(edge -> Objects.requireNonNull(edge).getSuccessor())
            .filter(CFALabelNode.class)
            .transform(node -> Objects.requireNonNull(node).getLabel())
            .filter(label -> Objects.requireNonNull(label).matches("T[0-9]+_[0-9]+"))
            .toSet();
    assertThat(labels).isNotEmpty();
    assertThat(blockOrigins.keySet()).containsAtLeastElementsIn(labels);

    // all input program edges of a block belong to the thread of that block
    for (BlockOrigin blockOrigin : blockOrigins.values()) {
      assertThat(blockOrigin.originalEdgeByStatement()).isNotEmpty();
      assertThat(blockOrigin.threadId()).isAtLeast(0);
    }
  }

  @Test
  public void testThreadCreationEdgesAreFromInputProgram() throws IOException {
    ImmutableMap<CFAEdgeForThread, Integer> creationEdges = mapping.threadIdByCreationEdge();

    // every pthread_create of the input program creates exactly one thread here, the main thread
    // is created by no edge
    ImmutableList<Integer> pthreadCreateLines = linesContaining("pthread_create(");
    assertThat(creationEdges).hasSize(pthreadCreateLines.size());
    ImmutableList<Integer> creationLines =
        creationEdges.keySet().stream()
            .map(edge -> edge.cfaEdge.getFileLocation().getStartingLineInOrigin())
            .sorted()
            .collect(ImmutableList.toImmutableList());
    assertThat(creationLines).isEqualTo(pthreadCreateLines);
    for (CFAEdgeForThread creationEdge : creationEdges.keySet()) {
      assertThat(creationEdge.cfaEdge.getRawStatement()).contains("pthread_create");
      assertThat(CFAUtils.allEdges(inputCfa).toSet()).contains(creationEdge.cfaEdge);
    }
  }

  @Test
  public void testSubstitutedVariablesMapBackToInputProgram() {
    assertThat(mapping.isSubstituteToOriginalDeclarationsMapEmpty()).isFalse();
    // every global variable declared in the input program itself, as opposed to in a header it
    // includes, must have a substitute in the sequentialization
    ImmutableSet<String> originalNames = mapping.getOriginalNames();
    boolean checkedAny = false;
    for (AVariableDeclaration global : CFAUtils.getGlobalVariableDeclarations(inputCfa)) {
      if (global.getFileLocation().getFileName().equals(INPUT_PROGRAM)) {
        assertThat(originalNames).contains(global.getName());
        checkedAny = true;
      }
    }
    assertThat(checkedAny).isTrue();
  }

  @Test
  public void testPartialOrderReductionInstrumentationMatchesOutputProgram() {
    Optional<SequentializedPartialOrderReductionInstrumentation> instrumentation =
        mapping.partialOrderReductionInstrumentation();
    // only a sequentialization that uses executeThreadsUntilConflict has the instrumentation
    assertThat(instrumentation.isPresent())
        .isEqualTo(encodingOptions.containsKey("executeThreadsUntilConflict"));
    if (instrumentation.isEmpty()) {
      return;
    }

    // the ghost variables are bit vectors that the output program declares
    ImmutableSet<String> ghostVariables =
        transformedImmutableSetCopy(
            instrumentation.orElseThrow().ghostVariables(),
            declaration -> Objects.requireNonNull(declaration).getName());
    assertThat(ghostVariables).isNotEmpty();
    assertThat(ghostVariables).hasSize(instrumentation.orElseThrow().ghostVariables().size());
    ImmutableSet<String> outputGlobals =
        transformedImmutableSetCopy(
            CFAUtils.getGlobalVariableDeclarations(outputCfa),
            declaration -> Objects.requireNonNull(declaration).getName());
    assertThat(outputGlobals).containsAtLeastElementsIn(ghostVariables);

    // every clause is a block of the output program, and executed by the thread of that block
    ImmutableMap<String, ThreadClause> clauses = instrumentation.orElseThrow().clausesByLabel();
    assertThat(clauses).isNotEmpty();
    ImmutableSet<CFAEdge> inputEdges = CFAUtils.allEdges(inputCfa).toSet();
    boolean foundConflictCondition = false;
    for (Entry<String, ThreadClause> clause : clauses.entrySet()) {
      BlockOrigin blockOrigin = mapping.blockOriginsByLabel().get(clause.getKey());
      assertThat(blockOrigin).isNotNull();
      assertThat(clause.getValue().threadId()).isEqualTo(blockOrigin.threadId());
      assertThat(clause.getValue().contextSwitches()).isNotEmpty();

      for (ContextSwitch contextSwitch : clause.getValue().contextSwitches()) {
        // a context switch continues in a clause of the same thread
        if (contextSwitch.targetLabel().isPresent()) {
          ThreadClause target = clauses.get(contextSwitch.targetLabel().orElseThrow());
          assertThat(target).isNotNull();
          assertThat(target.threadId()).isEqualTo(clause.getValue().threadId());
        }
        if (contextSwitch.originalEdge().isPresent()) {
          assertThat(inputEdges).contains(contextSwitch.originalEdge().orElseThrow().cfaEdge);
        }
        for (GhostUpdate ghostUpdate : contextSwitch.ghostUpdates()) {
          assertThat(ghostVariables).contains(ghostUpdate.variable().getName());
        }
        if (contextSwitch.continuationCondition().isPresent()
            && !contextSwitch
                .continuationCondition()
                .orElseThrow()
                .equals(new CExpressionWrapper(CIntegerLiteralExpression.ONE))) {
          foundConflictCondition = true;
        }
      }
    }
    // the threads of the input program access the same variables, so at least one context switch
    // depends on whether the next statement conflicts with another thread
    assertThat(foundConflictCondition).isTrue();
  }
}
