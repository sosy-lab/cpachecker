// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.acsl;

import org.sosy_lab.common.log.LogManager;
import org.sosy_lab.cpachecker.cfa.CProgramScope;
import org.sosy_lab.cpachecker.cfa.ast.FileLocation;
import org.sosy_lab.cpachecker.cfa.ast.acsl.AcslPredicate;
import org.sosy_lab.cpachecker.cfa.model.CFANode;

/**
 * This interface is implemented by all records and classes that represent a type of ACSL loop
 * invariant.
 */
public interface AcslInvariantProvider {
  CFANode loopHead();

  /** Converts the invariant to an ACSL predicate. */
  AcslPredicate toInvariant(CProgramScope pScope, FileLocation pLoc, LogManager pLog);
}
