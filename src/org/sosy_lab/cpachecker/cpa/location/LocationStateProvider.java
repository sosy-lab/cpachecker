// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.location;

import org.sosy_lab.cpachecker.cfa.model.CFANode;

/**
 * Provides the location state for a CFA node. This lets the location transfer relations work with
 * different strategies for creating states, for example eagerly for all nodes as in {@link
 * LocationStateFactory} or on demand as in {@link LazyLocationStateFactory}. The option {@code
 * cpa.location.lazyStates} chooses which one the location CPAs use.
 *
 * <p>Implementations do not have to return the same instance for repeated calls with the same node.
 * {@link LocationState} implements {@link LocationState#equals(Object)}, so callers must not rely
 * on identity.
 */
public interface LocationStateProvider {

  /** Returns the location state for a node of the CFA used to create this provider. */
  LocationState getState(CFANode pNode);
}
