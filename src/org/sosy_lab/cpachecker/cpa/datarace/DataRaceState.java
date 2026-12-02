// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2022 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.datarace;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.SetMultimap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.sosy_lab.cpachecker.cfa.ast.c.CExpression;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.core.interfaces.AbstractQueryableState;
import org.sosy_lab.cpachecker.core.interfaces.AbstractStateWithAssumptions;
import org.sosy_lab.cpachecker.exceptions.InvalidQueryException;

public class DataRaceState implements AbstractQueryableState, AbstractStateWithAssumptions {

  private static final String PROPERTY_DATA_RACE = "data-race";

  /** An access to memory by a thread at an edge. */
  public record Access(CFAEdge edge, String thread) {}

  /** The earlier and the later of two conflicting accesses. */
  public record ConflictingAccesses(Access earlier, Access later) {

    static ConflictingAccesses of(MemoryAccess pEarlier, MemoryAccess pLater) {
      return new ConflictingAccesses(
          new Access(pEarlier.getEdge(), pEarlier.getThreadId()),
          new Access(pLater.getEdge(), pLater.getThreadId()));
    }
  }

  private final ImmutableSet<MemoryAccess> memoryAccesses;
  private final ImmutableMap<String, ThreadInfo> threadInfo;
  private final ImmutableSet<ThreadSynchronization> threadSynchronizations;
  private final ImmutableSetMultimap<String, String> heldLocks;
  private final ImmutableSet<LockRelease> lastReleases;
  // The accesses of the data race, if there is one
  private final Optional<ConflictingAccesses> conflictingAccesses;
  // Conditions on the addresses of accesses through pointers under which this state is reached
  private final ImmutableList<CExpression> assumptions;

  DataRaceState(
      Map<String, ThreadInfo> pThreadInfo, Optional<ConflictingAccesses> pConflictingAccesses) {
    this(
        ImmutableSet.of(),
        pThreadInfo,
        ImmutableSet.of(),
        ImmutableSetMultimap.of(),
        ImmutableSet.of(),
        pConflictingAccesses,
        ImmutableList.of());
  }

  DataRaceState(
      Set<MemoryAccess> pMemoryAccesses,
      Map<String, ThreadInfo> pThreadInfo,
      Set<ThreadSynchronization> pThreadSynchronizations,
      SetMultimap<String, String> pHeldLocks,
      Set<LockRelease> pLastReleases,
      Optional<ConflictingAccesses> pConflictingAccesses,
      List<CExpression> pAssumptions) {
    memoryAccesses = ImmutableSet.copyOf(pMemoryAccesses);
    threadInfo = ImmutableMap.copyOf(pThreadInfo);
    threadSynchronizations = ImmutableSet.copyOf(pThreadSynchronizations);
    heldLocks = ImmutableSetMultimap.copyOf(pHeldLocks);
    lastReleases = ImmutableSet.copyOf(pLastReleases);
    conflictingAccesses = pConflictingAccesses;
    assumptions = ImmutableList.copyOf(pAssumptions);
  }

  /** Returns this state without assumptions, which only hold for the edge that created them. */
  DataRaceState withoutAssumptions() {
    if (assumptions.isEmpty()) {
      return this;
    }
    return new DataRaceState(
        memoryAccesses,
        threadInfo,
        threadSynchronizations,
        heldLocks,
        lastReleases,
        conflictingAccesses,
        ImmutableList.of());
  }

  @Override
  public List<CExpression> getAssumptions() {
    return assumptions;
  }

  ImmutableSet<MemoryAccess> getMemoryAccesses() {
    return memoryAccesses;
  }

  Map<String, ThreadInfo> getThreadInfo() {
    return threadInfo;
  }

  Set<ThreadSynchronization> getThreadSynchronizations() {
    return threadSynchronizations;
  }

  public ImmutableSetMultimap<String, String> getHeldLocks() {
    return heldLocks;
  }

  public Set<LockRelease> getLastReleases() {
    return lastReleases;
  }

  Set<String> getLocksForThread(String threadId) {
    return heldLocks.get(threadId);
  }

  @Nullable LockRelease getLastReleaseForLock(String lock) {
    for (LockRelease release : lastReleases) {
      if (release.getLockId().equals(lock)) {
        return release;
      }
    }
    return null;
  }

  boolean hasDataRace() {
    return conflictingAccesses.isPresent();
  }

  public Optional<ConflictingAccesses> getConflictingAccesses() {
    return conflictingAccesses;
  }

  @Override
  public String getCPAName() {
    return "DataRaceCPA";
  }

  @Override
  public boolean checkProperty(String property) throws InvalidQueryException {
    if (property.equals(PROPERTY_DATA_RACE)) {
      return hasDataRace();
    }
    throw new InvalidQueryException("Invalid query: " + property);
  }

  @Override
  public String toString() {
    return memoryAccesses.size()
        + " memory access"
        + (memoryAccesses.size() == 1 ? "" : "es")
        + ", "
        + threadSynchronizations.size()
        + " thread synchronization"
        + (threadSynchronizations.size() == 1 ? "" : "s");
  }

  @Override
  public boolean equals(Object pO) {
    if (this == pO) {
      return true;
    }
    return pO instanceof DataRaceState that
        && conflictingAccesses.equals(that.conflictingAccesses)
        && memoryAccesses.equals(that.memoryAccesses)
        && threadInfo.equals(that.threadInfo)
        && threadSynchronizations.equals(that.threadSynchronizations)
        && heldLocks.equals(that.heldLocks)
        && lastReleases.equals(that.lastReleases)
        && assumptions.equals(that.assumptions);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        memoryAccesses,
        threadInfo,
        threadSynchronizations,
        heldLocks,
        lastReleases,
        conflictingAccesses,
        assumptions);
  }
}
