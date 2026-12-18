// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries;

import java.io.PrintStream;
import java.util.concurrent.TimeUnit;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.common.time.TimeSpan;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.DssBlockAnalysisStatistics;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.distributed_cpa.DssThreadCpuTimer;
import org.sosy_lab.cpachecker.core.interfaces.Statistics;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.util.statistics.StatCounter;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;
import org.sosy_lab.cpachecker.util.statistics.StatisticsWriter;

/** Statistics collected by a single DSS analysis worker. */
public class DssSingleWorkerStatistics implements Statistics {

  /** Keys defining the statistics that are collected for a single DSS analysis worker. */
  public enum StatisticsKey {
    INITIALIZED_ANALYSES("number of initialized block analyses", false),
    SERIALIZATION_COUNT("number of serialized states", false),
    DESERIALIZATION_COUNT("number of deserialized states", false),
    PROCEED_COUNT("number of proceeded states", false),
    SERIALIZATION_TIME("time spent serializing states", true),
    DESERIALIZATION_TIME("time spent deserializing states", true),
    PROCEED_TIME("time spent processing states", true),
    BLOCK_ANALYSIS_COUNT("number of block analyses", false),
    BLOCK_ANALYSIS_TIME("time spent in block analyses", true),
    STORE_PRECONDITION_STATES_COUNT("number of precondition states stored", false),
    STORE_PRECONDITION_STATES_TIME("time spent in storing precondition states", true),
    STORE_VIOLATION_CONDITION_STATES_COUNT("number of violation condition states stored", false),
    STORE_VIOLATION_CONDITION_STATES_TIME("time spent in storing violation condition states", true),
    COVERAGE_COUNT("number of state comparisons", false),
    COVERAGE_TIME("time spent comparing states", true),
    VIOLATION_CONDITION_COUNT("number of violation conditions computed", false),
    VIOLATION_CONDITION_TIME("time spent computing violation conditions", true),
    SERIALIZED_STATES_SIZE("serialized states size (chars)", false),
    SOURCE_FIRST_EXPLORATION("source cache misses: new source", false),
    SOURCE_CHANGED_PRECONDITION("source cache misses: changed precondition", false),
    SOURCE_CHANGED_PRECISION("source cache misses: changed precision", false),
    SOURCE_NEW_CONDITIONS("source cache misses: new conditions", false),
    SOURCE_CACHE_HIT("source cache hits", false),
    SPECULATIVE_ANALYSES("speculative block analyses", false),
    CONDITION_CHECKS("conditions submitted to block analyses", false),
    REMOVE_COVERED_TIME("time spent removing covered summaries", true),
    BUSY_CPU_TIME("worker busy CPU time", true);

    private final String label;
    private final boolean formatAsTime;

    StatisticsKey(String pLabel, boolean pFormatAsTime) {
      label = pLabel;
      formatAsTime = pFormatAsTime;
    }

    public String getLabel() {
      return label;
    }

    public boolean isFormattedAsTime() {
      return formatAsTime;
    }
  }

  /** Why a partial-replace source needs exploration, or why its cached result suffices. */
  public enum SourceRefreshCause {
    FIRST_EXPLORATION,
    CHANGED_PRECONDITION,
    CHANGED_PRECISION,
    NEW_CONDITIONS,
    CACHE_HIT
  }

  private long firstSourceExplorations;
  private long changedPreconditions;
  private long changedPrecisions;
  private long newConditions;
  private long sourceCacheHits;
  private long speculativeAnalyses;
  private long conditionChecks;

  private final String blockId;

  private final DssThreadCpuTimer serializationTime =
      new DssThreadCpuTimer(StatisticsKey.SERIALIZATION_TIME.getLabel());
  private final DssThreadCpuTimer deserializationTime =
      new DssThreadCpuTimer(StatisticsKey.DESERIALIZATION_TIME.getLabel());
  private final DssThreadCpuTimer storeViolationConditionStatesTime =
      new DssThreadCpuTimer(StatisticsKey.STORE_VIOLATION_CONDITION_STATES_TIME.getLabel());
  private final DssThreadCpuTimer storePreconditionStatesTime =
      new DssThreadCpuTimer(StatisticsKey.STORE_PRECONDITION_STATES_TIME.getLabel());
  private final DssThreadCpuTimer blockAnalysisTime =
      new DssThreadCpuTimer(StatisticsKey.BLOCK_ANALYSIS_TIME.getLabel());
  private final DssThreadCpuTimer coverageTime =
      new DssThreadCpuTimer(StatisticsKey.COVERAGE_TIME.getLabel());
  private final DssThreadCpuTimer violationConditionTime =
      new DssThreadCpuTimer(StatisticsKey.VIOLATION_CONDITION_TIME.getLabel());
  private final DssThreadCpuTimer removeCoveredTime =
      new DssThreadCpuTimer(StatisticsKey.REMOVE_COVERED_TIME.getLabel());

  private final DssThreadCpuTimer busyCpuTime =
      new DssThreadCpuTimer(StatisticsKey.BUSY_CPU_TIME.getLabel());

  private @Nullable DssBlockAnalysisStatistics dcpaStatistics;

  private final StatCounter blockAnalysisCount =
      new StatCounter(StatisticsKey.BLOCK_ANALYSIS_COUNT.getLabel());
  private final StatCounter storePreconditionStatesCount =
      new StatCounter(StatisticsKey.STORE_PRECONDITION_STATES_COUNT.getLabel());
  private final StatCounter storeViolationConditionStatesCount =
      new StatCounter(StatisticsKey.STORE_VIOLATION_CONDITION_STATES_COUNT.getLabel());
  private final StatCounter coverageCount =
      new StatCounter(StatisticsKey.COVERAGE_COUNT.getLabel());
  private final StatCounter violationConditionCount =
      new StatCounter(StatisticsKey.VIOLATION_CONDITION_COUNT.getLabel());
  private final StatInt serializedStatesSize =
      new StatInt(StatKind.SUM, StatisticsKey.SERIALIZED_STATES_SIZE.getLabel());

  private final boolean collectAnalysisStatistics;
  private String analysisStatistics = "";

  public DssSingleWorkerStatistics(String pBlockId) {
    this(pBlockId, false);
  }

  DssSingleWorkerStatistics(String pBlockId, boolean pCollectAnalysisStatistics) {
    blockId = pBlockId;
    collectAnalysisStatistics = pCollectAnalysisStatistics;
  }

  public void recordSourceRefresh(SourceRefreshCause cause) {
    switch (cause) {
      case FIRST_EXPLORATION -> firstSourceExplorations++;
      case CHANGED_PRECONDITION -> changedPreconditions++;
      case CHANGED_PRECISION -> changedPrecisions++;
      case NEW_CONDITIONS -> newConditions++;
      case CACHE_HIT -> sourceCacheHits++;
    }
  }

  public void recordExploration(boolean speculative, int conditions) {
    if (speculative) {
      speculativeAnalyses++;
    }
    conditionChecks += conditions;
  }

  public boolean shouldCollectAnalysisStatistics() {
    return collectAnalysisStatistics;
  }

  /** A snapshot taken by the owning worker before its CPA and solver are closed. */
  public void setAnalysisStatistics(String pAnalysisStatistics) {
    analysisStatistics = pAnalysisStatistics;
  }

  public DssThreadCpuTimer getSerializationTimer() {
    return serializationTime;
  }

  public DssThreadCpuTimer getDeserializationTimer() {
    return deserializationTime;
  }

  public DssThreadCpuTimer getBlockAnalysisTimer() {
    return blockAnalysisTime;
  }

  public DssThreadCpuTimer getStorePreconditionStatesTimer() {
    return storePreconditionStatesTime;
  }

  public DssThreadCpuTimer getStoreViolationConditionStatesTimer() {
    return storeViolationConditionStatesTime;
  }

  public void setDcpaStatistics(DssBlockAnalysisStatistics pDcpaStatistics) {
    dcpaStatistics = pDcpaStatistics;
  }

  public StatCounter getBlockAnalysisCounter() {
    return blockAnalysisCount;
  }

  public StatCounter getStorePreconditionStatesCounter() {
    return storePreconditionStatesCount;
  }

  public StatCounter getStoreViolationConditionStatesCounter() {
    return storeViolationConditionStatesCount;
  }

  public DssThreadCpuTimer getCoverageTimer() {
    return coverageTime;
  }

  public StatCounter getCoverageCounter() {
    return coverageCount;
  }

  public DssThreadCpuTimer getViolationConditionTimer() {
    return violationConditionTime;
  }

  public StatCounter getViolationConditionCounter() {
    return violationConditionCount;
  }

  public StatInt getSerializedStatesSizeStats() {
    return serializedStatesSize;
  }

  public DssThreadCpuTimer getRemoveCoveredTimer() {
    return removeCoveredTime;
  }

  public void startBusy() {
    busyCpuTime.start();
  }

  public void stopBusy() {
    busyCpuTime.stop();
  }

  public @Nullable DssBlockAnalysisStatistics getDcpaStatistics() {
    return dcpaStatistics;
  }

  public long getValue(StatisticsKey key) {
    return switch (key) {
      case INITIALIZED_ANALYSES -> dcpaStatistics == null ? 0 : 1;
      case SERIALIZATION_COUNT ->
          dcpaStatistics != null ? dcpaStatistics.getSerializationCount().getUpdateCount() : 0;
      case DESERIALIZATION_COUNT ->
          dcpaStatistics != null ? dcpaStatistics.getDeserializationCount().getUpdateCount() : 0;
      case PROCEED_COUNT ->
          dcpaStatistics != null ? dcpaStatistics.getProceedCount().getUpdateCount() : 0;
      case SERIALIZATION_TIME -> serializationTime.nanos();
      case DESERIALIZATION_TIME -> deserializationTime.nanos();
      case PROCEED_TIME -> dcpaStatistics != null ? dcpaStatistics.getProceedTime().nanos() : 0;
      case BLOCK_ANALYSIS_COUNT -> blockAnalysisCount.getUpdateCount();
      case BLOCK_ANALYSIS_TIME -> blockAnalysisTime.nanos();
      case STORE_PRECONDITION_STATES_COUNT -> storePreconditionStatesCount.getUpdateCount();
      case STORE_PRECONDITION_STATES_TIME -> storePreconditionStatesTime.nanos();
      case STORE_VIOLATION_CONDITION_STATES_COUNT ->
          storeViolationConditionStatesCount.getUpdateCount();
      case STORE_VIOLATION_CONDITION_STATES_TIME -> storeViolationConditionStatesTime.nanos();
      case COVERAGE_COUNT -> coverageCount.getUpdateCount();
      case COVERAGE_TIME -> coverageTime.nanos();
      case VIOLATION_CONDITION_COUNT -> violationConditionCount.getUpdateCount();
      case VIOLATION_CONDITION_TIME -> violationConditionTime.nanos();
      case SERIALIZED_STATES_SIZE -> serializedStatesSize.getValueSum();
      case SOURCE_FIRST_EXPLORATION -> firstSourceExplorations;
      case SOURCE_CHANGED_PRECONDITION -> changedPreconditions;
      case SOURCE_CHANGED_PRECISION -> changedPrecisions;
      case SOURCE_NEW_CONDITIONS -> newConditions;
      case SOURCE_CACHE_HIT -> sourceCacheHits;
      case SPECULATIVE_ANALYSES -> speculativeAnalyses;
      case CONDITION_CHECKS -> conditionChecks;
      case REMOVE_COVERED_TIME -> removeCoveredTime.nanos();
      case BUSY_CPU_TIME -> busyCpuTime.nanos();
    };
  }

  @Override
  public void printStatistics(PrintStream out, Result pResult, UnmodifiableReachedSet pReached) {
    StatisticsWriter writer =
        StatisticsWriter.writingStatisticsTo(out)
            .put("DSS Block Worker Statistics for", blockId)
            .beginLevel();

    if (dcpaStatistics != null) {
      writer
          .put(
              StatisticsKey.SERIALIZATION_COUNT.getLabel(),
              dcpaStatistics.getSerializationCount().getUpdateCount())
          .put(
              StatisticsKey.DESERIALIZATION_COUNT.getLabel(),
              dcpaStatistics.getDeserializationCount().getUpdateCount())
          .put(
              StatisticsKey.PROCEED_COUNT.getLabel(),
              dcpaStatistics.getProceedCount().getUpdateCount())
          .put(
              StatisticsKey.PROCEED_TIME.getLabel(),
              formatNanos(dcpaStatistics.getProceedTime().nanos()));
    }

    writer
        .put(StatisticsKey.SERIALIZATION_TIME.getLabel(), formatNanos(serializationTime.nanos()))
        .put(
            StatisticsKey.DESERIALIZATION_TIME.getLabel(), formatNanos(deserializationTime.nanos()))
        .put(StatisticsKey.BLOCK_ANALYSIS_COUNT.getLabel(), blockAnalysisCount.getUpdateCount())
        .put(StatisticsKey.BLOCK_ANALYSIS_TIME.getLabel(), formatNanos(blockAnalysisTime.nanos()))
        .put(
            StatisticsKey.STORE_PRECONDITION_STATES_COUNT.getLabel(),
            storePreconditionStatesCount.getUpdateCount())
        .put(
            StatisticsKey.STORE_PRECONDITION_STATES_TIME.getLabel(),
            formatNanos(storePreconditionStatesTime.nanos()))
        .put(
            StatisticsKey.STORE_VIOLATION_CONDITION_STATES_COUNT.getLabel(),
            storeViolationConditionStatesCount.getUpdateCount())
        .put(
            StatisticsKey.STORE_VIOLATION_CONDITION_STATES_TIME.getLabel(),
            formatNanos(storeViolationConditionStatesTime.nanos()))
        .put(StatisticsKey.COVERAGE_COUNT.getLabel(), coverageCount.getUpdateCount())
        .put(StatisticsKey.COVERAGE_TIME.getLabel(), formatNanos(coverageTime.nanos()))
        .put(
            StatisticsKey.VIOLATION_CONDITION_COUNT.getLabel(),
            violationConditionCount.getUpdateCount())
        .put(
            StatisticsKey.VIOLATION_CONDITION_TIME.getLabel(),
            formatNanos(violationConditionTime.nanos()))
        .put(StatisticsKey.SERIALIZED_STATES_SIZE.getLabel(), serializedStatesSize.toString())
        .put(StatisticsKey.SOURCE_FIRST_EXPLORATION.getLabel(), firstSourceExplorations)
        .put(StatisticsKey.SOURCE_CHANGED_PRECONDITION.getLabel(), changedPreconditions)
        .put(StatisticsKey.SOURCE_CHANGED_PRECISION.getLabel(), changedPrecisions)
        .put(StatisticsKey.SOURCE_NEW_CONDITIONS.getLabel(), newConditions)
        .put(StatisticsKey.SOURCE_CACHE_HIT.getLabel(), sourceCacheHits)
        .put(StatisticsKey.SPECULATIVE_ANALYSES.getLabel(), speculativeAnalyses)
        .put(StatisticsKey.CONDITION_CHECKS.getLabel(), conditionChecks)
        .put(StatisticsKey.REMOVE_COVERED_TIME.getLabel(), formatNanos(removeCoveredTime.nanos()))
        .put(StatisticsKey.BUSY_CPU_TIME.getLabel(), formatNanos(busyCpuTime.nanos()));
    out.print(analysisStatistics);
  }

  static String formatNanos(long nanos) {
    return TimeSpan.ofNanos(nanos).formatAs(TimeUnit.SECONDS);
  }

  @Override
  public @Nullable String getName() {
    return "DSS Block Worker Statistics for " + blockId;
  }
}
