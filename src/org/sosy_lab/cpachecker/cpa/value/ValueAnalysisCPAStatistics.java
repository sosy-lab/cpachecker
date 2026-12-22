// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.value;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.FileOption;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.common.io.IO;
import org.sosy_lab.common.io.PathTemplate;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.defaults.precision.VariableTrackingPrecision;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;
import org.sosy_lab.cpachecker.util.statistics.StatTimer;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.AbstractYAMLWitnessExporter;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.YAMLWitnessVersion;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.MetadataRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.PrecisionExchangeEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.PrecisionExchangeSetEntry;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.ProducerRecord;
import org.sosy_lab.cpachecker.util.yamlwitnessexport.model.TaskRecord;

@Options(prefix = "cpa.value")
public class ValueAnalysisCPAStatistics implements Statistics {

  private Optional<MetadataRecord> metadataRecord;

  @Option(secure = true, description = "target file to hold the exported precision")
  @FileOption(FileOption.Type.OUTPUT_FILE)
  private Path precisionFile = null;

  @Option(secure = true, description = "target file to hold the witness based precision")
  @FileOption(FileOption.Type.OUTPUT_FILE)
  private Path witnessPrecisionFile = null;

  @Option(
      secure = true,
      description =
          "template for target files, e.g., loopInvPrec%s.txt, "
              + "to hold the exported loop invariants")
  @FileOption(FileOption.Type.OUTPUT_FILE)
  private PathTemplate loopInvariantsFiles = null;

  private enum LoopInvExport {
    ALWAYS,
    IF_NOT_FALSE,
    IF_TRUE,
    IF_UNKNOWN
  }

  @Option(secure = true, description = "configure when to export loop invariants")
  private LoopInvExport exportLoopInvariants = LoopInvExport.IF_TRUE;

  @Option(
      secure = true,
      description =
          "configure whether to export all loop invariants into one file or "
              + "to split the export into one file per type")
  private boolean splitLoopInvariantsInExport = false;

  private final LongAdder iterations = new LongAdder();
  private final StatCounter assumptions = new StatCounter("Number of assumptions");
  private final StatCounter deterministicAssumptions =
      new StatCounter("Number of deterministic assumptions");
  private final ValueAnalysisCPA cpa;
  private final CFA cfa;
  private final LogManager logger;
  private final ValueAnalysisResultToLoopInvariants loopInvGenExporter;

  final StatTimer transferTime = new StatTimer("Time for transfer relation");
  private final StatTimer precisionExportTime = new StatTimer("Time for exporting the precision");
  private final StatTimer witnessExportTime =
      new StatTimer("Time for exporting the precision as witness");

  public ValueAnalysisCPAStatistics(
      ValueAnalysisCPA cpa,
      final CFA cfa,
      Configuration config,
      final LogManager pLogger,
      final ShutdownNotifier pShutdownNotifier,
      Specification pSpecification)
      throws InvalidConfigurationException {
    this.cpa = cpa;
    this.cfa = cfa;
    logger = pLogger;

    config.inject(this, ValueAnalysisCPAStatistics.class);

    if (loopInvariantsFiles != null) {
      loopInvGenExporter =
          new ValueAnalysisResultToLoopInvariants(
              cfa.getAllLoopHeads().orElse(null), config, logger, pShutdownNotifier, cfa);
    } else {
      loopInvGenExporter = null;
    }

    // Creating the metadata hashes every input file, so only do it when it is exported
    metadataRecord = Optional.empty();
    if (witnessPrecisionFile != null) {
      try {
        metadataRecord =
            Optional.of(
                MetadataRecord.createMetadataRecord(
                    ProducerRecord.getProducerRecord(config),
                    TaskRecord.getTaskDescription(cfa, pSpecification),
                    YAMLWitnessVersion.V2d2));
      } catch (IOException e) {
        logger.logUserException(
            Level.WARNING,
            e,
            "Could not create metadata record for exporting the precision as a witness");
      }
    }
  }

  @Override
  public String getName() {
    return "ValueAnalysisCPA";
  }

  @Override
  public void printStatistics(PrintStream out, Result result, UnmodifiableReachedSet reached) {
    StatInt numberOfVariables = new StatInt(StatKind.AVG, "Number of variables per state");
    StatInt numberOfGlobalVariables =
        new StatInt(StatKind.AVG, "Number of global variables per state");

    for (AbstractState currentAbstractState : reached) {
      ValueAnalysisState currentState =
          AbstractStates.extractStateByType(currentAbstractState, ValueAnalysisState.class);

      numberOfVariables.setNextValue(currentState.getSize());
      numberOfGlobalVariables.setNextValue(currentState.getNumberOfGlobalVariables());
    }

    StatisticsWriter writer = StatisticsWriter.writingStatisticsTo(out);
    writer.put(numberOfVariables);
    writer.put(numberOfGlobalVariables);

    if (precisionFile != null || witnessPrecisionFile != null) {
      exportPrecision(reached);
    }

    writer
        .put(assumptions)
        .put(deterministicAssumptions)
        .put("Level of Determinism", getCurrentLevelOfDeterminism() + "%");

    if (loopInvariantsFiles != null && shouldExportLoopInvariants(result)) {
      if (splitLoopInvariantsInExport) {
        loopInvGenExporter.generateAndExportLoopInvariantsAsOnePredicatePrecisionPerType(
            reached, loopInvariantsFiles);
        out.println();
        out.print("Invariant Generation Statistics");
        out.println();
        loopInvGenExporter.writeInvariantStatistics(StatisticsWriter.writingStatisticsTo(out));
      } else {
        try (Writer w =
            IO.openOutputFile(loopInvariantsFiles.getPath(""), Charset.defaultCharset())) {
          loopInvGenExporter.generateAndExportLoopInvariantsAsPredicatePrecision(reached, w);
          out.println();
          out.print("Invariant Generation Statistics");
          out.println();
          loopInvGenExporter.writeInvariantStatistics(StatisticsWriter.writingStatisticsTo(out));
        } catch (IOException e) {
          logger.logUserException(Level.WARNING, e, "Could not write loop invariants to file");
        }
      }
    }

    writer
        .spacer()
        .put(transferTime)
        .putIfUpdatedAtLeastOnce(cpa.precisionImportTime)
        .putIfUpdatedAtLeastOnce(precisionExportTime)
        .putIfUpdatedAtLeastOnce(witnessExportTime);
  }

  private boolean shouldExportLoopInvariants(final Result result) {
    return switch (exportLoopInvariants) {
      case ALWAYS -> true;
      case IF_NOT_FALSE -> result != Result.FALSE;
      case IF_TRUE -> result == Result.TRUE;
      case IF_UNKNOWN -> result == Result.UNKNOWN;
    };
  }

  /**
   * This method exports the precision to file.
   *
   * @param reached the set of reached states.
   */
  private void exportPrecision(UnmodifiableReachedSet reached) {
    Preconditions.checkArgument(precisionFile != null || witnessPrecisionFile != null);
    VariableTrackingPrecision consolidatedPrecision =
        VariableTrackingPrecision.joinVariableTrackingPrecisionsInReachedSet(reached);
    if (precisionFile != null) {
      precisionExportTime.start();
      try (Writer writer = IO.openOutputFile(precisionFile, Charset.defaultCharset())) {
        consolidatedPrecision.serialize(writer);
      } catch (IOException e) {
        cpa.getLogger()
            .logUserException(Level.WARNING, e, "Could not write value-analysis precision to file");
      } finally {
        precisionExportTime.stop();
      }
      logger.log(
          Level.INFO,
          "Time for exporting the value precision:",
          precisionExportTime.getConsumedTime());
    }
    if (witnessPrecisionFile != null && metadataRecord.isPresent()) {
      witnessExportTime.start();
      List<PrecisionExchangeEntry> entries = consolidatedPrecision.asWitnessEntries(cfa);
      PrecisionExchangeSetEntry precisionExchangeSetEntry =
          new PrecisionExchangeSetEntry(metadataRecord.orElseThrow(), ImmutableList.of(), entries);
      AbstractYAMLWitnessExporter.exportEntries(
          ImmutableList.of(precisionExchangeSetEntry), witnessPrecisionFile, logger);
      witnessExportTime.stop();
      logger.log(
          Level.INFO,
          "Time for exporting the value precision as witness:",
          witnessExportTime.getConsumedTime());
    }
  }

  void incrementIterations() {
    iterations.increment();
  }

  void incrementAssumptions() {
    assumptions.inc();
  }

  void incrementDeterministicAssumptions() {
    deterministicAssumptions.inc();
  }

  int getCurrentNumberOfIterations() {
    return iterations.intValue();
  }

  int getCurrentLevelOfDeterminism() {
    if (assumptions.getValue() == 0) {
      return 100;
    } else {
      return (int)
          Math.round((deterministicAssumptions.getValue() * 100) / (double) assumptions.getValue());
    }
  }
}
