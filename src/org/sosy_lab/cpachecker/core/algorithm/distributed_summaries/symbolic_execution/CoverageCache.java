// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * The answers of the coverage checks of all blocks.
 *
 * <p>Whether a condition adds states to the known ones depends on the condition and on the known
 * conditions alone, not on the block that asks: the memory axioms are the same in every solver
 * context, see {@link SymbolicMemoryModel#axioms()}. Blocks that share their entry receive the same
 * preconditions from the same predecessor, and blocks that share their exit receive the same
 * violation conditions, so every such block asks the same question. These checks are the most
 * expensive queries of the analysis, because the private variables of the known conditions are
 * quantified and the solver has to instantiate them, so answering the repetitions from here saves
 * the bulk of the solver time.
 *
 * <p>Two conditions over the same states differ in the numbers of their private variables, which a
 * counter hands out per analysis, see {@code SymbolicBlockAnalysis#freshPrivateName}. A key
 * therefore renumbers the private variables of a query in the order of their first occurrence,
 * which makes the queries of such conditions equal. Conditions are kept in SMT-LIB anyway, so a key
 * costs one pass over strings that the caller already holds.
 *
 * <p>The blocks that ask the same question usually ask it at the same time, because they receive
 * the same condition from the same block. A cache that only remembers finished checks would answer
 * none of them, so the first asker reserves the key and the others wait for its answer. Waiting
 * costs nothing: the alternative is to run the same query, which occupies a processor for as long.
 */
final class CoverageCache {

  /** A private variable, e.g. {@code __sbe!17#waterLevel!2}, up to its number. */
  private static final Pattern PRIVATE_NAME = Pattern.compile("__sbe!\\d+#");

  /** Separates the parts of a key, and cannot occur in SMT-LIB. */
  private static final char SEPARATOR = '\0';

  /** A check that a block runs, or ran, for this question. */
  @FunctionalInterface
  interface Check {
    boolean run() throws SolverException, InterruptedException;
  }

  private final Map<String, CompletableFuture<Boolean>> answers = new ConcurrentHashMap<>();
  private final SymbolicBlockExecutionStatistics statistics;

  CoverageCache(SymbolicBlockExecutionStatistics pStatistics) {
    statistics = pStatistics;
  }

  /**
   * The key of the question whether the given condition adds states to the known ones, all in
   * SMT-LIB. The known conditions are a disjunction, but they are passed in the order in which they
   * arrived, which is the same for all blocks that ask the same question.
   */
  static String keyOf(String pCondition, List<String> pKnown) {
    StringBuilder query = new StringBuilder(pCondition);
    for (String known : pKnown) {
      query.append(SEPARATOR).append(known);
    }
    return renumberPrivateVariables(query.toString());
  }

  /**
   * The answer to the question that {@code pKey} identifies: the answer another block gave or is
   * about to give, otherwise the answer of {@code pCheck}.
   */
  boolean answer(String pKey, Check pCheck) throws SolverException, InterruptedException {
    CompletableFuture<Boolean> answer = new CompletableFuture<>();
    CompletableFuture<Boolean> asked = answers.putIfAbsent(pKey, answer);
    if (asked != null) {
      statistics.coverageChecksAnswered.increment();
      return await(asked);
    }
    try {
      boolean covered = pCheck.run();
      answer.complete(covered);
      return covered;
    } catch (SolverException | InterruptedException | RuntimeException e) {
      // let the next block ask again instead of waiting forever
      answers.remove(pKey, answer);
      answer.completeExceptionally(e);
      throw e;
    }
  }

  /** The answer of the block that asked first, which may still be computing it. */
  private static boolean await(CompletableFuture<Boolean> pAnswer)
      throws SolverException, InterruptedException {
    try {
      return pAnswer.get();
    } catch (ExecutionException e) {
      // the block that asked first failed; its exception is handled there, so ask again here
      Throwable cause = e.getCause();
      if (cause instanceof SolverException solverException) {
        throw solverException;
      }
      if (cause instanceof InterruptedException interrupted) {
        throw interrupted;
      }
      throw new SolverException("Coverage check of another block failed", e);
    }
  }

  /** The query with its private variables numbered in the order of their first occurrence. */
  private static String renumberPrivateVariables(String pQuery) {
    Matcher occurrences = PRIVATE_NAME.matcher(pQuery);
    Map<String, String> renaming = new HashMap<>();
    StringBuilder renumbered = new StringBuilder(pQuery.length());
    while (occurrences.find()) {
      occurrences.appendReplacement(
          renumbered,
          renaming.computeIfAbsent(occurrences.group(), name -> "__sbe!" + renaming.size() + "#"));
    }
    occurrences.appendTail(renumbered);
    return renumbered.toString();
  }
}
