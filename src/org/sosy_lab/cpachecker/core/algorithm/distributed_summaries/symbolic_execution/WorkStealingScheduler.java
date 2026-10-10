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
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.sosy_lab.common.ShutdownManager;
import org.sosy_lab.common.ShutdownNotifier;
import org.sosy_lab.common.ShutdownNotifier.ShutdownRequestListener;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.core.CPAcheckerResult.Result;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.communication.messages.DssMessage;
import org.sosy_lab.cpachecker.core.algorithm.distributed_summaries.decomposition.graph.BlockNode;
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
 * <p>With {@link SymbolicBlockExecutionOptions#targetDirectedOrder()}, the queues are ordered by
 * the distance to the goal of their direction instead of by arrival, see {@link Distances}.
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

    /** Blocks between this one and the nearest block with a target, see {@link Distances}. */
    private final int toTarget;

    /** Blocks between the root and this one, see {@link Distances}. */
    private final int fromRoot;

    private boolean initialized;
    private boolean queued;
    private boolean running;
    private int owner;

    /** Counts up with every enqueue, so that blocks of equal distance keep their arrival order. */
    private long queuedAt;

    private Slot(
        SymbolicBlockWorker pWorker, int pOwner, boolean pSeed, int pToTarget, int pFromRoot) {
      worker = pWorker;
      owner = pOwner;
      seed = pSeed;
      toTarget = pToTarget;
      fromRoot = pFromRoot;
    }
  }

  /**
   * The shortest distances in the block graph that order the queues: for every block, how many
   * blocks lie between it and the nearest block with a target location, and how many lie between
   * the root and it. The block graph does not change while the analysis runs, so two breadth-first
   * searches before it starts answer both for every block.
   *
   * <p>A block that a search does not reach keeps {@link Integer#MAX_VALUE} and is therefore taken
   * last. Only blocks that can reach a target take part in the analysis, so every block has a
   * distance to a target; a block without a distance from the root can only occur if the block
   * graph lost connectivity.
   */
  private record Distances(
      ImmutableMap<String, Integer> toTarget, ImmutableMap<String, Integer> fromRoot) {

    private static Distances of(ImmutableList<SymbolicBlockWorker> pWorkers) {
      Map<String, BlockNode> blocks = new HashMap<>();
      for (SymbolicBlockWorker worker : pWorkers) {
        blocks.put(worker.getBlockId(), worker.getBlockNode());
      }
      Map<String, Integer> toTarget = new HashMap<>();
      Map<String, Integer> fromRoot = new HashMap<>();
      Deque<String> waitlist = new ArrayDeque<>();
      for (SymbolicBlockWorker worker : pWorkers) {
        if (worker.containsTargetLocation()) {
          toTarget.put(worker.getBlockId(), 0);
          waitlist.addLast(worker.getBlockId());
        }
      }
      search(waitlist, toTarget, blocks, BlockNode::getPredecessorIds);
      for (SymbolicBlockWorker worker : pWorkers) {
        if (worker.getBlockNode().isRoot()) {
          fromRoot.put(worker.getBlockId(), 0);
          waitlist.addLast(worker.getBlockId());
        }
      }
      search(waitlist, fromRoot, blocks, BlockNode::getSuccessorIds);
      return new Distances(ImmutableMap.copyOf(toTarget), ImmutableMap.copyOf(fromRoot));
    }

    private static void search(
        Deque<String> pWaitlist,
        Map<String, Integer> pDistances,
        Map<String, BlockNode> pBlocks,
        Function<BlockNode, ImmutableSet<String>> pNeighbors) {
      while (!pWaitlist.isEmpty()) {
        String current = pWaitlist.pollFirst();
        int next = pDistances.get(current) + 1;
        for (String neighbor : pNeighbors.apply(pBlocks.get(current))) {
          // a block that cannot reach a target has no worker and takes no part
          if (pBlocks.containsKey(neighbor) && !pDistances.containsKey(neighbor)) {
            pDistances.put(neighbor, next);
            pWaitlist.addLast(neighbor);
          }
        }
      }
    }

    private int toTargetOf(String pBlockId) {
      return toTarget.getOrDefault(pBlockId, Integer.MAX_VALUE);
    }

    private int fromRootOf(String pBlockId) {
      return fromRoot.getOrDefault(pBlockId, Integer.MAX_VALUE);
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
    private final List<Queue<Slot>> forwardQueues;

    /** Per thread, the other blocks with pending work: violation conditions or initialization. */
    private final List<Queue<Slot>> backwardQueues;

    /** Hands out {@link Slot#queuedAt}, which keeps the order of equally distant blocks. */
    private long enqueues;

    /**
     * Per thread, how many blocks it may still take from the forward queue before it has to take
     * one from the backward queue, see {@link
     * SymbolicBlockExecutionOptions#forwardBlocksPerBackward()}.
     */
    private final int[] forwardCredit;

    /** The number of blocks that are queued or analyzed, i.e., the work that is left. */
    private int active;

    private @Nullable Result verdict;
    private @Nullable Exception failure;

    private Coordinator(ImmutableList<SymbolicBlockWorker> pWorkers) {
      // Forward, the goal is a block with a target location; backward, it is the root.
      Distances distances =
          options.targetDirectedOrder()
              ? Distances.of(pWorkers)
              : new Distances(ImmutableMap.of(), ImmutableMap.of());
      forwardQueues = new ArrayList<>(threads);
      backwardQueues = new ArrayList<>(threads);
      for (int i = 0; i < threads; i++) {
        forwardQueues.add(queue(Comparator.comparingInt((Slot slot) -> slot.toTarget)));
        backwardQueues.add(queue(Comparator.comparingInt((Slot slot) -> slot.fromRoot)));
      }
      forwardCredit = new int[threads];
      ImmutableMap.Builder<String, Slot> slotBuilder = ImmutableMap.builder();
      int next = 0;
      int seeds = 0;
      boolean lazy = options.lazyInitialization();
      for (SymbolicBlockWorker worker : pWorkers) {
        // The owners are spread evenly, so that the blocks a condition reaches later are spread
        // as well, and the thread that initializes a block is usually the one that analyzes it.
        Slot slot =
            new Slot(
                worker,
                next,
                !lazy || worker.sendsInitialConditions(),
                distances.toTargetOf(worker.getBlockId()),
                distances.fromRootOf(worker.getBlockId()));
        next = (next + 1) % threads;
        slotBuilder.put(worker.getBlockId(), slot);
        if (slot.seed) {
          slot.queued = true;
          add(backwardQueues.get(slot.owner), slot);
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
     * A queue of blocks with pending work: in arrival order, or, with {@link
     * SymbolicBlockExecutionOptions#targetDirectedOrder()}, closest to the goal of the direction
     * first, with the arrival order between equally distant blocks.
     */
    private Queue<Slot> queue(Comparator<Slot> pDistance) {
      return options.targetDirectedOrder()
          ? new PriorityQueue<>(pDistance.thenComparingLong(slot -> slot.queuedAt))
          : new ArrayDeque<>();
    }

    /** Appends a block to a queue, or inserts it by distance. */
    private void add(Queue<Slot> pQueue, Slot pSlot) {
      pSlot.queuedAt = enqueues++;
      pQueue.add(pSlot);
    }

    /**
     * The next block in the queues of a thread. If both directions have work, the thread takes
     * blocks from them in turns, so neither direction waits for the other; {@link
     * SymbolicBlockExecutionOptions#forwardBlocksPerBackward()} shifts the turns towards the
     * forward direction.
     */
    private @Nullable Slot poll(int pThread) {
      Queue<Slot> forward = forwardQueues.get(pThread);
      Queue<Slot> backward = backwardQueues.get(pThread);
      boolean takeForward =
          !forward.isEmpty() && (forwardCredit[pThread] > 0 || backward.isEmpty());
      Slot slot = takeForward ? forward.poll() : backward.poll();
      if (slot != null) {
        // A backward block refills the credit, so the forward direction gets its share next.
        forwardCredit[pThread] =
            takeForward ? forwardCredit[pThread] - 1 : options.forwardBlocksPerBackward();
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
          add(forwardQueues.get(slot.owner), slot);
        }
      }
    }

    private void enqueue(Slot pSlot) {
      pSlot.queued = true;
      add((hasPostcondition(pSlot) ? forwardQueues : backwardQueues).get(pSlot.owner), pSlot);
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
