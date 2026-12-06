// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction;

import com.google.common.collect.ImmutableSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;

/** The CPAs that the abstractions abstract to top, and their top states. */
final class TopAbstraction {

  private record Key(ConfigurableProgramAnalysis cpa, CFANode location) {}

  private final ImmutableSet<Class<? extends ConfigurableProgramAnalysis>> atAbstraction;
  private final ImmutableSet<Class<? extends ConfigurableProgramAnalysis>> inInductionStep;

  /** One top state per CPA and location, since callstack states cover only themselves. */
  private final Map<Key, AbstractState> topStates = new ConcurrentHashMap<>();

  TopAbstraction(
      Set<Class<? extends ConfigurableProgramAnalysis>> pAtAbstraction,
      Set<Class<? extends ConfigurableProgramAnalysis>> pInInductionStep) {
    atAbstraction = ImmutableSet.copyOf(pAtAbstraction);
    inInductionStep = ImmutableSet.copyOf(pInInductionStep);
  }

  boolean abstractsToTop(ConfigurableProgramAnalysis pCpa, boolean pInInductionStep) {
    return atAbstraction.contains(pCpa.getClass())
        || (pInInductionStep && inInductionStep.contains(pCpa.getClass()));
  }

  /** The initial state of the CPA at the location. */
  AbstractState topState(ConfigurableProgramAnalysis pCpa, CFANode pLocation)
      throws InterruptedException {
    Key key = new Key(pCpa, pLocation);
    AbstractState state = topStates.get(key);
    if (state == null) {
      state = pCpa.getInitialState(pLocation, StateSpacePartition.getDefaultPartition());
      AbstractState previous = topStates.putIfAbsent(key, state);
      if (previous != null) {
        state = previous;
      }
    }
    return state;
  }
}
