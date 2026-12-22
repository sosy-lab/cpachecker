// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.interfaces;

import java.util.List;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.exceptions.CPAException;

/**
 * A CPA that joins its states at the visits of a location itself, instead of with its abstract
 * domain, e.g., because the join needs the precision.
 *
 * @see VisitJoiningState
 */
public interface ConfigurableProgramAnalysisWithVisitJoin extends ConfigurableProgramAnalysis {

  /**
   * A state that contains all given states at the given location. The states are ordered oldest
   * first and end with the state that the precision adjustment produced with the given precision.
   */
  AbstractState joinVisits(List<AbstractState> pStates, Precision pPrecision, CFANode pLocation)
      throws CPAException, InterruptedException;
}
