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
import org.sosy_lab.cpachecker.core.algorithm.mpor.sequentialization.SequentializationMapping.ExecuteUntilConflictInstrumentation;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.exceptions.UnrecognizedCodeException;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.ExecuteUntilConflictToWitness.GhostWitness;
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
          "Export the partial order reduction executeThreadsUntilConflict of a sequentialization"
              + " into the correctness witness for the concurrent input program, as ghost"
              + " variables, ghost updates and location invariants. The location invariants only"
              + " hold in the executions that the reduction keeps, i.e. they are meant to be"
              + " assumed by a validator. This requires that the sequentialization uses"
              + " executeThreadsUntilConflict, and a witness version of at least 2.1.")
  private boolean sequentializedPartialOrderReduction = false;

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
      exportEntries(
          buildEntries(witnessVersion), pOutputFileTemplate.getPath(witnessVersion.toString()));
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
    Optional<ExecuteUntilConflictInstrumentation> instrumentation =
        mapping.executeUntilConflictInstrumentation();
    if (instrumentation.isEmpty()) {
      logger.log(
          Level.WARNING,
          "The partial order reduction of the sequentialization cannot be exported in the"
              + " correctness witness, because the sequentialization of this concurrent program"
              + " does not use executeThreadsUntilConflict.");
      return Optional.empty();
    }
    GhostWitness witness;
    try {
      witness =
          new ExecuteUntilConflictToWitness(
                  mapping,
                  instrumentation.orElseThrow(),
                  getASTStructure(),
                  new CBinaryExpressionBuilder(cfa.getMachineModel(), logger))
              .buildGhostWitness();
    } catch (UnrecognizedCodeException e) {
      logger.logUserException(
          Level.WARNING,
          e,
          "The partial order reduction of the sequentialization cannot be exported in the"
              + " correctness witness");
      return Optional.empty();
    }
    logger.logf(
        Level.INFO,
        "Exporting the partial order reduction of the sequentialization: %d of %d context switches"
            + " have a ghost update, %d ghost updates may force a thread to continue.",
        witness.statistics().contextSwitchesWithGhostUpdate(),
        witness.statistics().contextSwitches(),
        witness.statistics().forcingGhostUpdates());
    logger.log(
        Level.FINE,
        "Context switches without ghost update:",
        witness.statistics().edgesWithoutGhostUpdate());
    return Optional.of(witness);
  }
}
