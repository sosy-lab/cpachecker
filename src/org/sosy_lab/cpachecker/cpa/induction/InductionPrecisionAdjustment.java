// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.induction;

import com.google.common.base.Function;
import com.google.common.collect.Iterables;
import java.util.Optional;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult.Action;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.util.AbstractStates;

/**
 * Marks the states in which another component violates the property. This happens after the
 * precision adjustment, as some components, e.g., the specification automata of SV-LIB, report a
 * violation only in their strengthening, which a cut-off of this CPA does not see.
 */
enum InductionPrecisionAdjustment implements PrecisionAdjustment {
  INSTANCE;

  @Override
  public Optional<PrecisionAdjustmentResult> prec(
      AbstractState pState,
      Precision pPrecision,
      UnmodifiableReachedSet pStates,
      Function<AbstractState, AbstractState> pStateProjection,
      AbstractState pFullState) {
    return Optional.of(new PrecisionAdjustmentResult(pState, pPrecision, Action.CONTINUE));
  }

  @Override
  public Optional<InductionState> strengthen(
      AbstractState pState, Precision pPrecision, Iterable<AbstractState> pOtherStates) {
    InductionState state = (InductionState) pState;
    return Optional.of(
        Iterables.any(pOtherStates, AbstractStates::isTargetState)
            ? state.violatingProperty()
            : state);
  }
}
