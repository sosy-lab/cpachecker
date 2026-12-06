// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.interfaces;

import java.util.Optional;
import org.sosy_lab.cpachecker.cfa.model.CFANode;

/**
 * A component state of a composite state that lets the composite analysis abstract other components
 * to top. The top state of a CPA at a location is its initial state there, which describes every
 * state at this location, e.g., the callstack without callers allows a return to every caller.
 */
public interface TopAbstractingState extends AbstractState {

  /** The top state of the given CPA at the given location, or empty to keep its component. */
  Optional<AbstractState> topStateOf(ConfigurableProgramAnalysis pCpa, CFANode pLocation)
      throws InterruptedException;
}
