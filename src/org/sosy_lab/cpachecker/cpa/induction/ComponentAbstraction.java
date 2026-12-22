// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.Multiset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractDomain;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysisWithVisitJoin;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;
import org.sosy_lab.cpachecker.cpa.callstack.CallstackState;
import org.sosy_lab.cpachecker.cpa.callstack.CallstackStateEqualsWrapper;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.statistics.StatInt;
import org.sosy_lab.cpachecker.util.statistics.StatKind;

/**
 * The CPAs whose states the abstractions change: to top, i.e., to their initial state at the loop
 * head, or to the join of their states at the visits of the loop head.
 */
record ComponentAbstraction(
    Set<Class<? extends ConfigurableProgramAnalysis>> atAbstraction,
    Set<Class<? extends ConfigurableProgramAnalysis>> inInductionStep,
    Set<Class<? extends ConfigurableProgramAnalysis>> joinedInInductionStep,
    JoinStatistics statistics) {

  static final class JoinStatistics {
    /** The number of visits of each join. */
    final StatInt joinedVisits = new StatInt(StatKind.COUNT, "Joins of the visits of a loop head");

    /** The names of the CPAs whose join is their initial state, once per such join. */
    final Multiset<String> joinsToInitialState = HashMultiset.create();
  }

  boolean abstractsToTop(ConfigurableProgramAnalysis pCpa, boolean pInInductionStep) {
    return atAbstraction.contains(pCpa.getClass())
        || (pInInductionStep && inInductionStep.contains(pCpa.getClass()));
  }

  boolean joinsAny() {
    return !joinedInInductionStep.isEmpty();
  }

  boolean joins(ConfigurableProgramAnalysis pCpa) {
    return joinedInInductionStep.contains(pCpa.getClass());
  }

  /**
   * The join of the given states of the CPA, oldest first, by the CPA itself if it can join visits.
   * Otherwise, if neither of two states covers the other and the domain cannot join them, the join
   * is the initial state of the CPA at the location. Callstacks with the same calls are equal, and
   * the join keeps the older one, so that the abstractions of an induction step share one
   * callstack, which coverage compares by identity.
   */
  AbstractState join(
      ConfigurableProgramAnalysis pCpa,
      List<AbstractState> pStates,
      Precision pPrecision,
      CFANode pLocation)
      throws CPAException, InterruptedException {
    if (pCpa instanceof ConfigurableProgramAnalysisWithVisitJoin joiningCpa) {
      return joiningCpa.joinVisits(pStates, pPrecision, pLocation);
    }
    AbstractDomain domain = pCpa.getAbstractDomain();
    AbstractState joined = pStates.getFirst();
    for (AbstractState state : pStates.subList(1, pStates.size())) {
      Optional<AbstractState> pairJoin = joinPair(domain, joined, state);
      if (pairJoin.isEmpty()) {
        statistics.joinsToInitialState.add(pCpa.getClass().getSimpleName());
        return pCpa.getInitialState(pLocation, StateSpacePartition.getDefaultPartition());
      }
      joined = pairJoin.orElseThrow();
    }
    return joined;
  }

  private static Optional<AbstractState> joinPair(
      AbstractDomain pDomain, AbstractState pOlder, AbstractState pNewer)
      throws CPAException, InterruptedException {
    if (pOlder instanceof CallstackState olderStack
        && pNewer instanceof CallstackState newerStack) {
      return new CallstackStateEqualsWrapper(olderStack)
              .equals(new CallstackStateEqualsWrapper(newerStack))
          ? Optional.of(pOlder)
          : Optional.empty();
    }
    if (pDomain.isLessOrEqual(pNewer, pOlder)) {
      return Optional.of(pOlder);
    }
    if (pDomain.isLessOrEqual(pOlder, pNewer)) {
      return Optional.of(pNewer);
    }
    AbstractState joined;
    try {
      joined = pDomain.join(pOlder, pNewer);
    } catch (UnsupportedOperationException e) {
      // e.g., the domain of FunctionPointerCPA
      return Optional.empty();
    }
    // e.g., a flat domain joins to its own top element, which is no state of the CPA
    return pNewer.getClass().isInstance(joined) ? Optional.of(joined) : Optional.empty();
  }
}
