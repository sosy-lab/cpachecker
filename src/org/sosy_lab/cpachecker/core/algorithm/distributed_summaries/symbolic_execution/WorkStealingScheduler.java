// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.symbolic_execution;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.sosy_lab.common.ShutdownManager;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.ShutdownNotifier.ShutdownRequestListener;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessage;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.java_smt.api.SolverException;

/**
 * Runs the blocks on a fixed number of threads, each with one solver context, instead of giving
 * every block a thread of its own.
 *
 * <p>A coordinator keeps the messages of every block and one queue of blocks with pending messages
 * per thread. A thread takes the next block from its own queue and processes all messages that wait
 * for it at once. A block is queued for the thread that analyzed it last, because another thread
 * would have to parse the formulas of the block into its own solver context first. A thread whose
 * queue is empty steals the next block of another thread, i.e., the most urgent one. No block is
 * analyzed by two threads at a time.
 *
 * <p>Each thread has two queues: blocks with a pending postcondition, and all others. If both have
 * blocks, the thread takes from them in turns. In one queue, the forward direction would wait
 * behind the violation conditions, which are far more numerous and expensive, at every block on its
 * way, and a counterexample through many blocks would take forever to find.
 *
 * <p>With {@link SymbolicBlockExecutionOptions#lazyInitialization()}, only the blocks that start a
 * direction, i.e., the root and the blocks with a target location, are queued at the beginning.
 * Every other block is initialized when its first condition arrives, and not at all if none ever
 * does, because a block sends nothing until it receives something. Initializing a block encodes it,
 * which is the most expensive step of a block that never runs, and a program with many blocks would
 * otherwise spend its whole time limit on blocks that no condition ever reaches.
 *
 * <p>The program is safe once no block is queued or analyzed, because then no message is pending.
 */
final class WorkStealingScheduler implements SymbolicBlockScheduler {

  private final int threads;
  private final AnalysisFactory analysisFactory;
  private final SymbolicBlockExecutionOptions options;
  private final ShutdownNotifier shutdownNotifier;
  private final SymbolicBlockExecutionStatistics statistics;
  private final LogManager logger;

  WorkStealingScheduler(
      int pThreads,
      AnalysisFactory pAnalysisFactory,
      SymbolicBlockExecutionOptions pOptions,
      ShutdownNotifier pShutdownNotifier,
      SymbolicBlockExecutionStatistics pStatistics,
      LogManager pLogger) {
    checkArgument(pThreads > 0, "At least one thread is required, but got %s", pThreads);
    threads = pThreads;
    analysisFactory = pAnalysisFactory;
    options = pOptions;
    shutdownNotifier = pShutdownNotifier;
    statistics = pStatistics;
    logger = pLogger;
  }

  @Override
  public Result run(ImmutableList<SymbolicBlockWorker> pWorkers)
      throws CPAException, InterruptedException {
    Coordinator coordinator = new Coordinator(pWorkers);
    ShutdownManager workerShutdown = ShutdownManager.createWithParent(shutdownNotifier);
    ShutdownRequestListener wakeUp = reason -> coordinator.fail(new InterruptedException(reason));
    shutdownNotifier.registerAndCheckImmediately(wakeUp);
    ExecutorService executor =
        Executors.newThreadPerTaskExecutor(
            Thread.ofPlatform().name("symbolic-block-thread-", 0).daemon().factory());
    try {
      for (int i = 0; i < threads; i++) {
        final int thread = i;
        executor.execute(() -> work(thread, coordinator, workerShutdown.getNotifier()));
      }
      Result result = coordinator.awaitVerdict();
      if (result == Result.TRUE) {
        coordinator.proofs.proof().ifPresent(statistics::setProof);
      }
      return result;
    } finally {
      // Stops the threads that are still analyzing a block once the verdict is known, and does not
      // wait for them. A thread inside a solver call that does not answer the interrupt would
      // otherwise hold back a verdict that is already known, and the caller kills the JVM ten
      // seconds after a shutdown request, so the run would end without a result and without
      // statistics. The threads are daemons and stop at their next check of the notifier.
      workerShutdown.requestShutdown("Symbolic block execution finished");
      executor.shutdownNow();
      shutdownNotifier.unregister(wakeUp);
    }
  }

  private void work(int pThread, Coordinator pCoordinator, ShutdownNotifier pNotifier) {
    try (SymbolicBlockAnalysis analysis = analysisFactory.create(pNotifier)) {
      for (Task task = pCoordinator.next(pThread);
          task != null;
          task = pCoordinator.next(pThread)) {
        pNotifier.shutdownIfNecessary();
        SymbolicBlockWorker worker = task.slot().worker;
        List<DssMessage> produced = new ArrayList<>();
        if (task.initialize()) {
          produced.addAll(worker.initialize(analysis));
        } else {
          worker.moveTo(analysis);
        }
        // one message at a time, until the block finds a violation
        for (DssMessage message : task.messages()) {
          if (produced.stream().anyMatch(m -> m.getType() == DssMessage.DssMessageType.RESULT)) {
            break;
          }
          produced.addAll(worker.processMessage(analysis, message));
        }
        pCoordinator.complete(task, ImmutableList.copyOf(produced));
      }
    } catch (InterruptedException e) {
      if (!pNotifier.shouldShutdown()) {
        pCoordinator.fail(e);
      }
    } catch (CPAException | SolverException | InvalidConfigurationException | RuntimeException e) {
      if (!pNotifier.shouldShutdown()) {
        logger.logDebugException(e, "Analysis of a block failed");
        pCoordinator.fail(e);
      }
    }
  }

  /** The bookkeeping of one block. All fields are guarded by the lock of the coordinator. */
  private static final class Slot {
    private final SymbolicBlockWorker worker;
    private final List<DssMessage> mailbox = new ArrayList<>();

    /**
     * Whether the block is queued from the start, which every block is unless it waits for a
     * condition, see {@link SymbolicBlockExecutionOptions#lazyInitialization()}.
     */
    private final boolean seed;

    private boolean initialized;
    private boolean queued;
    private boolean running;
    private int owner;

    private Slot(SymbolicBlockWorker pWorker, int pOwner, boolean pSeed) {
      worker = pWorker;
      owner = pOwner;
      seed = pSeed;
    }
  }

  /** One round of a block: its initialization if still due, then all messages that waited. */
  private record Task(Slot slot, boolean initialize, ImmutableList<DssMessage> messages) {}

  private final class Coordinator {

    private final ProofTracker proofs;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ImmutableMap<String, Slot> slots;

    /** Per thread, the blocks with a pending postcondition. */
    private final List<ArrayDeque<Slot>> forwardQueues;

    /** Per thread, the other blocks with pending work: violation conditions or initialization. */
    private final List<ArrayDeque<Slot>> backwardQueues;

    /** Per thread, whether it takes its next block from the forward queue if both have one. */
    private final boolean[] forwardTurn;

    /** The number of blocks that are queued or analyzed, i.e., the work that is left. */
    private int active;

    private @Nullable Result verdict;
    private @Nullable Exception failure;

    private Coordinator(ImmutableList<SymbolicBlockWorker> pWorkers) {
      forwardQueues = new ArrayList<>(threads);
      backwardQueues = new ArrayList<>(threads);
      for (int i = 0; i < threads; i++) {
        forwardQueues.add(new ArrayDeque<>());
        backwardQueues.add(new ArrayDeque<>());
      }
      forwardTurn = new boolean[threads];
      ImmutableMap.Builder<String, Slot> slotBuilder = ImmutableMap.builder();
      int next = 0;
      int seeds = 0;
      boolean lazy = options.lazyInitialization();
      for (SymbolicBlockWorker worker : pWorkers) {
        // The owners are spread evenly, so that the blocks a condition reaches later are spread
        // as well, and the thread that initializes a block is usually the one that analyzes it.
        Slot slot = new Slot(worker, next, !lazy || worker.sendsInitialConditions());
        next = (next + 1) % threads;
        slotBuilder.put(worker.getBlockId(), slot);
        if (slot.seed) {
          slot.queued = true;
          backwardQueues.get(slot.owner).addLast(slot);
          seeds++;
        }
      }
      slots = slotBuilder.buildOrThrow();
      // Only the queued blocks have work; the others wait for a condition that may never come.
      active = seeds;
      proofs = new ProofTracker(seeds, options.forwardProof(), options.backwardProof());
      if (active == 0) {
        verdict = Result.TRUE;
      }
    }

    private boolean isOver() {
      return verdict != null || failure != null;
    }

    /** Waits for a block to analyze, or returns null once the analysis is over. */
    private @Nullable Task next(int pThread) throws InterruptedException {
      lock.lock();
      try {
        while (!isOver()) {
          Slot slot = poll(pThread);
          if (slot == null) {
            slot = steal(pThread);
          }
          if (slot != null) {
            slot.queued = false;
            slot.running = true;
            slot.owner = pThread;
            boolean initialize = !slot.initialized;
            slot.initialized = true;
            ImmutableList<DssMessage> messages = ImmutableList.copyOf(slot.mailbox);
            slot.mailbox.clear();
            return new Task(slot, initialize, messages);
          }
          changed.await();
        }
        return null;
      } finally {
        lock.unlock();
      }
    }

    /**
     * The next block in the queues of a thread. If both directions have work, the thread takes
     * blocks from them in turns, so neither direction waits for the other.
     */
    private @Nullable Slot poll(int pThread) {
      ArrayDeque<Slot> forward = forwardQueues.get(pThread);
      ArrayDeque<Slot> backward = backwardQueues.get(pThread);
      boolean takeForward = !forward.isEmpty() && (forwardTurn[pThread] || backward.isEmpty());
      Slot slot = takeForward ? forward.pollFirst() : backward.pollFirst();
      if (slot != null) {
        forwardTurn[pThread] = !takeForward;
      }
      return slot;
    }

    private @Nullable Slot steal(int pThread) {
      for (int offset = 1; offset < threads; offset++) {
        Slot slot = poll((pThread + offset) % threads);
        if (slot != null) {
          statistics.stolenBlocks.increment();
          return slot;
        }
      }
      return null;
    }

    /** Delivers the messages a block produced, and queues the block again if messages wait. */
    private void complete(Task pTask, ImmutableList<DssMessage> pProduced) {
      lock.lock();
      try {
        Slot slot = pTask.slot();
        // in this order, see ProofTracker
        proofs.update(slot.worker);
        // Still running while delivering, so that a message to itself only fills its mailbox.
        for (DssMessage message : pProduced) {
          switch (message.getType()) {
            case POST_CONDITION -> deliver(message, slot.worker.postconditionReceivers());
            case VIOLATION_CONDITION -> deliver(message, slot.worker.violationConditionReceivers());
            case RESULT -> {
              if (!isOver()) {
                verdict = message.getResult();
              }
            }
            case EXCEPTION, WITNESS -> {}
          }
        }
        for (DssMessage message : pTask.messages()) {
          proofs.processed(message);
        }
        if (pTask.initialize() && slot.seed) {
          // Only the seeds send conditions when initialized, so only they can start a direction
          // that the proofs would otherwise miss, see ProofTracker.
          proofs.initialized();
        }
        slot.running = false;
        if (slot.mailbox.isEmpty()) {
          active--;
        } else {
          enqueue(slot);
        }
        if (!isOver()
            && (proofs.claimProof().isPresent()
                || (active == 0 && proofs.claim(ProofTracker.Proof.NO_WORK_LEFT)))) {
          verdict = Result.TRUE;
        }
        changed.signalAll();
      } finally {
        lock.unlock();
      }
    }

    private void deliver(DssMessage pMessage, ImmutableSet<String> pReceivers) {
      proofs.sending(pMessage, pReceivers.size());
      for (String receiver : pReceivers) {
        Slot slot = slots.get(receiver);
        slot.mailbox.add(pMessage);
        if (!slot.queued && !slot.running) {
          active++;
          enqueue(slot);
        } else if (slot.queued
            && pMessage.getType() == DssMessage.DssMessageType.POST_CONDITION
            && backwardQueues.get(slot.owner).remove(slot)) {
          // the block now has forward work
          forwardQueues.get(slot.owner).addLast(slot);
        }
      }
    }

    private void enqueue(Slot pSlot) {
      pSlot.queued = true;
      (hasPostcondition(pSlot) ? forwardQueues : backwardQueues).get(pSlot.owner).addLast(pSlot);
    }

    private boolean hasPostcondition(Slot pSlot) {
      return pSlot.mailbox.stream()
          .anyMatch(m -> m.getType() == DssMessage.DssMessageType.POST_CONDITION);
    }

    private void fail(Exception pFailure) {
      lock.lock();
      try {
        if (!isOver()) {
          failure = pFailure;
        }
        changed.signalAll();
      } finally {
        lock.unlock();
      }
    }

    private Result awaitVerdict() throws CPAException, InterruptedException {
      Exception cause;
      lock.lock();
      try {
        while (!isOver()) {
          changed.await();
        }
        if (verdict != null) {
          return verdict;
        }
        cause = checkNotNull(failure);
      } finally {
        lock.unlock();
      }
      shutdownNotifier.shutdownIfNecessary();
      switch (cause) {
        case InterruptedException interrupted -> throw interrupted;
        case CPAException cpaException -> throw cpaException;
        default ->
            throw new CPAException("Symbolic block execution failed: " + cause.getMessage(), cause);
      }
    }
  }
}
