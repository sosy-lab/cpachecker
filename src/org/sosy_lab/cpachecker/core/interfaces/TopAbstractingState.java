// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.core.interfaces;

/**
 * A component state of a composite state that lets the composite analysis abstract other components
 * to top. The top state of a CPA at a location is its initial state there, which describes every
 * state at this location, e.g., the callstack without callers allows a return to every caller.
 */
public interface TopAbstractingState extends AbstractState {

  /** Whether the component of the given CPA is abstracted to top. */
  boolean abstractsToTop(ConfigurableProgramAnalysis pCpa);
}
