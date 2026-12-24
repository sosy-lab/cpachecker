// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.util.yamlwitnessexport;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.logging.Level;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.io.PathTemplate;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.ast.c.CBinaryExpressionBuilder;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping;
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.SequentializedPartialOrderReductionInstrumentation;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.SequentializedPartialOrderReductionToWitness.GhostWitness;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.AbstractEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.GhostInstrumentationEntry.GhostInstrumentationContent;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.InvariantSetEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.MetadataRecord;

/**
 * Exports a correctness witness for a proof that was found by analyzing a sequentialization of a
 * concurrent program. The witness holds no invariant of the analysis, because every invariant of
 * the sequentialization is expressed over locations and variables that the concurrent input program
 * does not have. Only the metadata, which refers to the input program, is exported, and optionally
 * the partial order reduction of the sequentialization, see {@link
 * #sequentializedPartialOrderReduction}.
 */
@Options(prefix = "witness.yamlexporter")
public class SequentializedARGToWitness extends AbstractARGToCorrectnessWitness {

  @Option(
      secure = true,
      description =
          "Export the partial order reduction of a sequentialization into the correctness"
              + " witness for the concurrent input program, as ghost variables, ghost updates and"
              + " location invariants. The location invariants only hold in the executions that"
              + " the reduction keeps, i.e. they are meant to be assumed by a validator. This"
              + " requires that the sequentialization uses a partial order reduction that can be"
              + " exported, and a witness version of at least 2.1.")
  private boolean sequentializedPartialOrderReduction = false;

  @Option(
      secure = true,
      description =
          "The types of statements at which the partial order reduction of a sequentialization is"
              + " exported as ghost updates. The reduction in the witness is weaker if statements"
              + " are excluded. By default, these are the statements at which Ultimate GemCutter"
              + " accepts ghost updates.")
  private ImmutableSet<SequentializedGhostUpdateStatementType> sequentializedGhostUpdateStatements =
      ImmutableSet.of(
          SequentializedGhostUpdateStatementType.ASSIGNMENT,
          SequentializedGhostUpdateStatementType.PTHREAD_COND_WAIT,
          SequentializedGhostUpdateStatementType.PTHREAD_CREATE,
          SequentializedGhostUpdateStatementType.PTHREAD_JOIN,
          SequentializedGhostUpdateStatementType.PTHREAD_MUTEX_LOCK,
          SequentializedGhostUpdateStatementType.PTHREAD_MUTEX_UNLOCK,
          SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_RDLOCK,
          SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_UNLOCK,
          SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_WRLOCK,
          SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_BEGIN,
          SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_END);

  @Option(
      secure = true,
      description =
          "The types of statements in sequentializedGhostUpdateStatements at which several ghost"
              + " variables may be updated. At all others, only the ghost variable for the thread"
              + " that has to execute next is updated, which makes the reduction in the witness"
              + " weaker. By default, these are the statements at which Ultimate GemCutter accepts"
              + " several ghost updates.")
  private ImmutableSet<SequentializedGhostUpdateStatementType>
      sequentializedMultipleGhostUpdateStatements =
          ImmutableSet.of(
              SequentializedGhostUpdateStatementType.PTHREAD_COND_WAIT,
              SequentializedGhostUpdateStatementType.PTHREAD_CREATE,
              SequentializedGhostUpdateStatementType.PTHREAD_JOIN,
              SequentializedGhostUpdateStatementType.PTHREAD_MUTEX_LOCK,
              SequentializedGhostUpdateStatementType.PTHREAD_MUTEX_UNLOCK,
              SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_RDLOCK,
              SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_UNLOCK,
              SequentializedGhostUpdateStatementType.PTHREAD_RWLOCK_WRLOCK,
              SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_BEGIN,
              SequentializedGhostUpdateStatementType.VERIFIER_ATOMIC_END);

  private final SequentializationMapping mapping;

  /** The partial order reduction to export, computed on first use. */
  private final Supplier<Optional<GhostWitness>> ghostWitness =
      Suppliers.memoize(this::buildGhostWitness);

  /**
   * Creates an exporter for the input program of a sequentialization.
   *
   * @param pOriginalCfa the CFA of the concurrent input program, i.e. {@code
   *     MporSequentialization#originalCfa()}, which the metadata and all locations refer to
   * @param pMapping relates the elements of the sequentialization to the input program
   */
  public SequentializedARGToWitness(
      Configuration pConfig,
      CFA pOriginalCfa,
      SequentializationMapping pMapping,
      Specification pSpecification,
      LogManager pLogger)
      throws InvalidConfigurationException {
    super(pConfig, pOriginalCfa, pSpecification, pLogger);
    pConfig.inject(this, SequentializedARGToWitness.class);
    mapping = pMapping;
  }

  /**
   * Exports the witness for every requested witness version. Since the witness does not use any
   * information from the analysis, {@code pRootState} and {@code pReachedSet} are unused at the
   * moment.
   */
  @Override
  public void export(
      ARGState pRootState, UnmodifiableReachedSet pReachedSet, PathTemplate pOutputFileTemplate)
      throws IOException {
    logger.log(
        Level.WARNING,
        "Cannot export the invariants of the analysis in correctness witnesses for sequentialized "
            + "C programs yet.");
    for (YAMLWitnessVersion witnessVersion : ImmutableSet.copyOf(witnessVersions)) {
      ImmutableList<AbstractEntry> entries = buildEntries(witnessVersion);
      Path witness = pOutputFileTemplate.getPath(witnessVersion.toString());
      if (!exportEntries(entries, witness)) {
        continue;
      }
      if (entries.stream().anyMatch(GhostInstrumentationEntry.class::isInstance)) {
        logger.logf(
            Level.INFO,
            "Exported the partial order reduction of the sequentialization to the correctness"
                + " witness %s.",
            witness);
      } else {
        logger.logf(
            Level.INFO,
            "Exported a trivial correctness witness without any content to %s.",
            witness);
      }
    }
  }

  @VisibleForTesting
  ImmutableList<AbstractEntry> buildEntries(YAMLWitnessVersion pWitnessVersion) throws IOException {

    MetadataRecord metadata = getMetadata(pWitnessVersion);
    Optional<GhostWitness> witness = ghostWitness.get();
    if (witness.isEmpty()) {
      return ImmutableList.of(new InvariantSetEntry(metadata, ImmutableList.of()));
    }
    if (pWitnessVersion.equals(YAMLWitnessVersion.V2)) {
      logger.log(
          Level.WARNING,
          "Witness version 2.0 does not support ghost variables, so the partial order reduction"
              + " of the sequentialization is not exported in it.");
      return ImmutableList.of(new InvariantSetEntry(metadata, ImmutableList.of()));
    }
    GhostWitness ghosts = witness.orElseThrow();
    return ImmutableList.of(
        new InvariantSetEntry(metadata, ImmutableList.copyOf(ghosts.invariants())),
        new GhostInstrumentationEntry(
            metadata,
            new GhostInstrumentationContent(ghosts.ghostVariables(), ghosts.ghostUpdates())));
  }

  /**
   * Returns the partial order reduction of the sequentialization in terms of the input program, or
   * an empty {@link Optional} if it is not exported.
   */
  private Optional<GhostWitness> buildGhostWitness() {
    if (!sequentializedPartialOrderReduction) {
      return Optional.empty();
    }
    Optional<SequentializedPartialOrderReductionInstrumentation> instrumentation =
        mapping.partialOrderReductionInstrumentation();
    if (instrumentation.isEmpty()) {
      logger.log(
          Level.WARNING,
          "The sequentialization of this concurrent program does not use a partial order"
              + " reduction that can be exported in the correctness witness.");
      return Optional.empty();
    }
    try {
      return Optional.of(
          new SequentializedPartialOrderReductionToWitness(
                  mapping,
                  instrumentation.orElseThrow(),
                  getASTStructure(),
                  new CBinaryExpressionBuilder(cfa.getMachineModel(), logger),
                  sequentializedGhostUpdateStatements,
                  sequentializedMultipleGhostUpdateStatements)
              .buildGhostWitness());
    } catch (UnrecognizedCodeException e) {
      logger.logUserException(
          Level.WARNING,
          e,
          "The partial order reduction of the sequentialization cannot be exported in the"
              + " correctness witness");
      return Optional.empty();
    }
  }
}
