// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0
package org.sosy_lab.cpachecker.cpa.induction;

import java.util.Set;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;

/** The CPAs that the abstractions abstract to top, i.e., to their initial state. */
record ComponentAbstraction(
    Set<Class<? extends ConfigurableProgramAnalysis>> atAbstraction,
    Set<Class<? extends ConfigurableProgramAnalysis>> inInductionStep) {

  boolean abstractsToTop(ConfigurableProgramAnalysis pCpa, boolean pInInductionStep) {
    return atAbstraction.contains(pCpa.getClass())
        || (pInInductionStep && inInductionStep.contains(pCpa.getClass()));
  }
}
