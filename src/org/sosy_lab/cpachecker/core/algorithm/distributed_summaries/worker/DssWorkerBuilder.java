// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2021 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map.Entry;
import java.util.function.Supplier;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import org.sosy_lab.common.ShutdownManager;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.BasicLogManager;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.DssAllWorkerStatistics;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.DssDefaultQueue;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.infrastructure.CommunicationId;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.infrastructure.DssCommunicationEntity;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.infrastructure.DssConnection;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.infrastructure.DssMessageBroadcaster;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.infrastructure.DssSchedulerConnection;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessageFactory;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraph;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.LoopInfo;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.witness.DssWitnessArgStateCollector;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.exceptions.CPAException;

public class DssWorkerBuilder {

  private final CFA cfa;
  private final Specification specification;

  private final DssMessageFactory messageFactory;
  private final ImmutableMap.Builder<CommunicationId, WorkerGenerator> workerGenerators;
  private final Supplier<DssDefaultQueue> queueFactory;
  private final DssAllWorkerStatistics workerStatistics;
  private final ShutdownManager shutdownManager;

  public DssWorkerBuilder(
      CFA pCFA,
      Specification pSpecification,
      Supplier<DssDefaultQueue> pQueueFactory,
      DssMessageFactory pMessageFactory,
      DssAllWorkerStatistics pWorkerStatistics,
      ShutdownManager pShutdownManager) {
    cfa = pCFA;
    specification = pSpecification;
    queueFactory = pQueueFactory;
    messageFactory = pMessageFactory;
    workerStatistics = pWorkerStatistics;
    shutdownManager = pShutdownManager;
    workerGenerators = ImmutableMap.builder();
  }

  public DssActors build()
      throws IOException, CPAException, InterruptedException, InvalidConfigurationException {

    // create a queue for each worker
    ImmutableMap<CommunicationId, WorkerGenerator> futureWorkers = workerGenerators.buildOrThrow();
    ImmutableMap.Builder<CommunicationId, DssDefaultQueue> queues =
        ImmutableMap.builderWithExpectedSize(futureWorkers.size());
    for (CommunicationId id : futureWorkers.keySet()) {
      queues.put(id, queueFactory.get());
    }
    ImmutableMap<CommunicationId, DssDefaultQueue> allQueues = queues.buildOrThrow();

    // create a broadcaster for all queues
    DssMessageBroadcaster broadcaster = new DssMessageBroadcaster(allQueues);

    // create connections for each worker
    ImmutableList.Builder<DssActor> workers =
        ImmutableList.builderWithExpectedSize(futureWorkers.size());
    for (Entry<CommunicationId, WorkerGenerator> generatorEntry : futureWorkers.entrySet()) {
      DssSchedulerConnection connection =
          new DssSchedulerConnection(allQueues.get(generatorEntry.getKey()), broadcaster);
      workers.add(generatorEntry.getValue().apply(connection));
    }

    return new DssActors(workers.build());
  }

  @CanIgnoreReturnValue
  public DssWorkerBuilder addAnalysisWorker(
      BlockNode pNode, LoopInfo pLoops, DssAnalysisOptions pOptions) {
    String workerId = pNode.getId();
    final LogManager logger = getLogger(pOptions, workerId);
    workerGenerators.put(
        new CommunicationId(workerId, DssCommunicationEntity.BLOCK),
        connection ->
            new DssAnalysisWorker(
                workerId,
                pOptions,
                connection,
                pNode,
                pLoops,
                cfa,
                specification,
                messageFactory,
                ShutdownManager.createWithParent(shutdownManager.getNotifier()),
                workerStatistics,
                logger));
    return this;
  }

  @CanIgnoreReturnValue
  public DssWorkerBuilder addVisualizationWorker(
      BlockGraph pBlockGraph, DssAnalysisOptions pOptions) {
    // ensures that exactly one visualization worker is created
    // as later, we call buildOrThrow() on the map
    String workerId = "visualization-worker";
    final LogManager logger = getLogger(pOptions, workerId);
    workerGenerators.put(
        new CommunicationId(workerId, DssCommunicationEntity.OBSERVER),
        connection ->
            new DssVisualizationWorker(
                workerId, pBlockGraph, connection, pOptions, messageFactory, cfa, logger));
    return this;
  }

  @CanIgnoreReturnValue
  public DssWorkerBuilder addObserverWorker(
      String pId,
      BlockGraph pBlockGraph,
      DssAnalysisOptions pOptions,
      DssWitnessArgStateCollector pStateCollector) {
    final LogManager logger = getLogger(pOptions, pId);
    workerGenerators.put(
        new CommunicationId(pId, DssCommunicationEntity.OBSERVER),
        connection ->
            new DssObserverWorker(
                pId,
                connection,
                pBlockGraph,
                messageFactory,
                logger,
                pStateCollector,
                shutdownManager.getNotifier()));
    return this;
  }

  /**
   * The logger of one worker.
   *
   * <p>A worker writes its own log file, so the level of that file handler decides what the block
   * analysis inside the worker logs. The predicate analysis logs its path formulas and abstraction
   * formulas at {@link Level#ALL}, and rendering an SMT formula as a string costs more than the
   * solver calls around it, so the default level of a {@link FileHandler} would make a block
   * analysis spend most of its time producing output that nobody reads. The level therefore comes
   * from {@link DssAnalysisOptions#getLogLevel()} instead.
   */
  private LogManager getLogger(DssAnalysisOptions pOptions, String workerId) {
    try {
      Path logDirectory = pOptions.getLogDirectory();
      if (logDirectory != null) {
        Files.createDirectories(logDirectory);
        FileHandler handler = new FileHandler(logDirectory + "/" + workerId + ".log");
        handler.setLevel(pOptions.getLogLevel());
        return BasicLogManager.createWithHandler(handler);
      }
    } catch (IOException e) {
      // fall-through to return null-log manager
    }
    return LogManager.createNullLogManager();
  }

  // Needed to forward exception handling to actual method and not the add* functions.
  @FunctionalInterface
  private interface WorkerGenerator {
    DssWorker apply(DssConnection connection)
        throws CPAException, InterruptedException, InvalidConfigurationException, IOException;
  }
}
