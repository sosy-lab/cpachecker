// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.interfaces;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.Optional;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.exceptions.CPAException;

/**
 * A component state of a composite state that lets the composite analysis replace other components
 * by their join over earlier states at the same location, e.g., so that an induction step starts
 * from every state that the path reached at a loop head. The composite analysis joins in its
 * precision adjustment, because only there the earlier states are available, and after the
 * components adjust their states, so that the join contains the adjusted ones.
 */
public interface VisitJoiningState extends AbstractState {

  /**
   * The earlier states at the location of this state, oldest first, whose components the composite
   * analysis joins with its own components, or an empty list.
   *
   * @param pFullState the state of the whole analysis that contains this state, e.g., the ARG state
   */
  ImmutableList<AbstractState> earlierVisits(AbstractState pFullState);

  /**
   * The join of the given states of the given CPA, or empty to keep the component. The states are
   * ordered oldest first and end with the adjusted component of this composite state.
   *
   * @param pPrecision the precision with which the CPA adjusted the last state
   */
  Optional<AbstractState> join(
      ConfigurableProgramAnalysis pCpa,
      List<AbstractState> pStates,
      Precision pPrecision,
      CFANode pLocation)
      throws CPAException, InterruptedException;
}
