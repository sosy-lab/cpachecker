// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2025 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.executors;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import org.sosy_lab.common.ShutdownManager;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.DssAllWorkerStatistics;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.DssDefaultQueue;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssExceptionMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessageFactory;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssResultMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockGraph;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.LoopInfo;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.witness.DssWitnessArgStateCollector;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssActor;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssActors;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssAnalysisOptions;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssAnalysisWorker;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.worker.DssWorkerBuilder;
import org.sosy_lab.cpachecker.core.specification.Specification;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * The sequential mode spawns one worker for each block and runs them one after the other for every
 * message until there are either no messages left to process (proof) or a violation condition is
 * broadcasted by a worker operating on a block node without predecessors.
 */
public class SequentialDssExecutor implements DssExecutor {

  private final DssMessageFactory messageFactory;
  private final DssAnalysisOptions options;
  private final Specification specification;
  private final ShutdownManager shutdownManager;

  public SequentialDssExecutor(
      Configuration pConfiguration, Specification pSpecification, ShutdownManager pShutdownManager)
      throws InvalidConfigurationException {
    specification = pSpecification;
    options = new DssAnalysisOptions(pConfiguration);
    messageFactory = new DssMessageFactory(options);
    shutdownManager = pShutdownManager;
  }

  private DssActors createDssActors(
      CFA cfa, BlockGraph blockGraph, DssAllWorkerStatistics workerStatistics)
      throws CPAException, IOException, InterruptedException, InvalidConfigurationException {
    ImmutableSet<BlockNode> blocks = blockGraph.getNodes();
    DssWorkerBuilder builder =
        new DssWorkerBuilder(
            cfa,
            specification,
            () -> new DssDefaultQueue(),
            messageFactory,
            workerStatistics,
            shutdownManager);
    ImmutableMap<String, LoopInfo> loops = LoopInfo.of(blockGraph);
    for (BlockNode distinctNode : blocks) {
      builder = builder.addAnalysisWorker(distinctNode, loops.get(distinctNode.getId()), options);
    }
    if (options.isDebugModeEnabled()) {
      builder = builder.addVisualizationWorker(blockGraph, options);
    }
    return builder.build();
  }

  @Override
  public StatusAndResult execute(
      CFA cfa,
      BlockGraph blockGraph,
      DssWitnessArgStateCollector stateCollector,
      DssAllWorkerStatistics workerStatistics)
      throws CPAException, IOException, InterruptedException, InvalidConfigurationException {
    DssActors actors = createDssActors(cfa, blockGraph, workerStatistics);

    Set<String> finished = new LinkedHashSet<>();

    StatusObserver statusObserver = new StatusObserver();

    try {
      for (DssAnalysisWorker actor : actors.getAnalysisWorkers()) {
        actor.broadcastInitialMessages();
      }

      while (finished.size() < actors.getActors().size()) {
        for (DssActor actor : actors.getActors()) {
          if (actor.getConnection().hasPendingMessages()) {
            finished.remove(actor.getId());
            DssMessage next = actor.nextMessage();
            if (next instanceof DssResultMessage resultMessage) {

              // The violation/correctness witness is sent in a separate WITNESS message that
              // follows this RESULT message; this executor does not wait for it and reports the
              // result without witness information.
              return new StatusAndResult(statusObserver.finish(), resultMessage.getResult());
            }
            if (next instanceof DssExceptionMessage exceptionMessage) {
              throw new CPAException(exceptionMessage.getExceptionMessage());
            }
            Collection<DssMessage> results = actor.processMessage(next);

            for (DssMessage message : results) {
              statusObserver.updateStatus(message);
            }

            actor.broadcast(results);
          } else {
            finished.add(actor.getId());
          }
        }
      }
    } catch (SolverException e) {
      throw new CPAException("Solver exception", e);
    }

    return new StatusAndResult(statusObserver.finish(), Result.TRUE);
  }
}
