// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction;

import static java.util.Comparator.comparingInt;

import com.google.common.collect.ImmutableList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.cpa.arg.ARGState;
import org.sosy_lab.cpachecker.util.AbstractStates;

/** The earlier visits of a loop head that an abstraction there joins. */
final class LoopHeadVisits {

  private LoopHeadVisits() {}

  /**
   * The ancestors of the given state at the loop head, oldest first: the last abstraction at the
   * loop head and the visits after it. The search stops at the start of the induction step, so that
   * an abstraction in a step joins no state of the base case.
   */
  static ImmutableList<AbstractState> sinceLastAbstraction(ARGState pState, CFANode pLoopHead) {
    List<ARGState> visits = new ArrayList<>();
    Set<ARGState> seen = new HashSet<>();
    Deque<ARGState> waitlist = new ArrayDeque<>(pState.getParents());
    while (!waitlist.isEmpty()) {
      ARGState ancestor = waitlist.pop();
      if (!seen.add(ancestor)) {
        continue;
      }
      InductionState inductionState =
          AbstractStates.extractStateByType(ancestor, InductionState.class);
      boolean atLoopHead = pLoopHead.equals(AbstractStates.extractLocation(ancestor));
      if (atLoopHead) {
        visits.add(ancestor);
      }
      boolean endsSearch =
          inductionState.isAbstraction() && (atLoopHead || inductionState.isInductionStart());
      if (!endsSearch) {
        waitlist.addAll(ancestor.getParents());
      }
    }
    visits.sort(comparingInt(ARGState::getStateId));
    return ImmutableList.copyOf(visits);
  }
}
