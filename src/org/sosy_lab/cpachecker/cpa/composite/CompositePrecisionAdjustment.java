// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.composite;

import static org.sosy_lab.common.collect.Collections3.transformedImmutableListCopy;

import com.google.common.base.Function;
import com.google.common.base.Functions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Iterables;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.interfaces.Precision;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustment;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult;
import org.sosy_lab.cpachecker.core.interfaces.PrecisionAdjustmentResult.Action;
import org.sosy_lab.cpachecker.core.interfaces.VisitJoiningState;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.exceptions.CPAException;
import org.sosy_lab.cpachecker.util.AbstractStates;

class CompositePrecisionAdjustment implements PrecisionAdjustment {
  private final ImmutableList<PrecisionAdjustment> precisionAdjustments;
  private final ImmutableList<ConfigurableProgramAnalysis> cpas;
  private final ImmutableList<Function<AbstractState, AbstractState>> stateProjectionFunctions;

  CompositePrecisionAdjustment(
      ImmutableList<PrecisionAdjustment> precisionAdjustments,
      ImmutableList<ConfigurableProgramAnalysis> pCpas) {
    this.precisionAdjustments = precisionAdjustments;
    cpas = pCpas;

    ImmutableList.Builder<Function<AbstractState, AbstractState>> stateProjections =
        ImmutableList.builder();
    for (int i = 0; i < precisionAdjustments.size(); i++) {
      stateProjections.add(getStateProjectionFunction(i));
    }
    stateProjectionFunctions = stateProjections.build();
  }

  private Function<AbstractState, AbstractState> getStateProjectionFunction(int i) {
    return compState -> ((CompositeState) compState).get(i);
  }

  @Override
  public Optional<PrecisionAdjustmentResult> prec(
      AbstractState pElement,
      Precision pPrecision,
      UnmodifiableReachedSet pElements,
      Function<AbstractState, AbstractState> projection,
      AbstractState fullState)
      throws CPAException, InterruptedException {

    CompositeState comp = (CompositeState) pElement;
    CompositePrecision prec = (CompositePrecision) pPrecision;
    assert (comp.getWrappedStates().size() == prec.getWrappedPrecisions().size());
    int dim = comp.getWrappedStates().size();

    ImmutableList.Builder<AbstractState> outElements = ImmutableList.builder();
    ImmutableList.Builder<Precision> outPrecisions = ImmutableList.builder();

    boolean modified = false;
    Action action = Action.CONTINUE;

    for (int i = 0; i < dim; ++i) {
      PrecisionAdjustment precisionAdjustment = precisionAdjustments.get(i);
      AbstractState oldElement = comp.get(i);
      Precision oldPrecision = prec.get(i);
      Optional<PrecisionAdjustmentResult> out =
          precisionAdjustment.prec(
              oldElement,
              oldPrecision,
              pElements,
              Functions.compose(stateProjectionFunctions.get(i), projection),
              fullState);

      if (!out.isPresent()) {
        return Optional.empty();
      }

      PrecisionAdjustmentResult inner = out.orElseThrow();

      AbstractState newElement = inner.abstractState();
      Precision newPrecision = inner.precision();
      if (inner.action() == Action.BREAK) {
        action = Action.BREAK;
      }

      if ((newElement != oldElement) || (newPrecision != oldPrecision)) {
        // something has changed
        modified = true;
      }
      outElements.add(newElement);
      outPrecisions.add(newPrecision);
    }

    CompositeState outElement = modified ? new CompositeState(outElements.build()) : comp;
    CompositePrecision outPrecision =
        modified ? new CompositePrecision(outPrecisions.build()) : prec;
    outElement = joinComponentsOverVisits(outElement, outPrecision, fullState);
    Optional<CompositeState> outElementStrengthened = callStrengthen(outElement, outPrecision);
    if (!outElementStrengthened.isPresent()) {
      return Optional.empty();
    }
    outElement = outElementStrengthened.orElseThrow();

    PrecisionAdjustmentResult out = new PrecisionAdjustmentResult(outElement, outPrecision, action);

    return Optional.of(out);
  }

  /** Join the components over the earlier visits that a {@link VisitJoiningState} asks for. */
  private CompositeState joinComponentsOverVisits(
      CompositeState pState, CompositePrecision pPrecision, AbstractState pFullState)
      throws CPAException, InterruptedException {
    CompositeState result = pState;
    for (AbstractState component : pState.getWrappedStates()) {
      if (component instanceof VisitJoiningState joiningState) {
        ImmutableList<AbstractState> visits = joiningState.earlierVisits(pFullState);
        if (!visits.isEmpty()) {
          result = joinComponents(result, pPrecision, joiningState, visits);
        }
      }
    }
    return result;
  }

  private CompositeState joinComponents(
      CompositeState pState,
      CompositePrecision pPrecision,
      VisitJoiningState pJoiningState,
      List<AbstractState> pVisits)
      throws CPAException, InterruptedException {
    ImmutableList<CompositeState> visits =
        transformedImmutableListCopy(
            pVisits, visit -> AbstractStates.extractStateByType(visit, CompositeState.class));
    CFANode location = AbstractStates.extractLocation(pState);
    List<AbstractState> components = new ArrayList<>(pState.getWrappedStates());
    for (int i = 0; i < components.size(); i++) {
      List<AbstractState> states = new ArrayList<>(visits.size() + 1);
      for (CompositeState visit : visits) {
        states.add(visit.get(i));
      }
      states.add(components.get(i));
      Optional<AbstractState> joined =
          pJoiningState.join(cpas.get(i), states, pPrecision.get(i), location);
      if (joined.isPresent()) {
        components.set(i, joined.orElseThrow());
      }
    }
    return new CompositeState(components);
  }

  /**
   * Call {@link #strengthen(AbstractState, Precision, Iterable)} on contained precision
   * adjustments. Returns identity if all the strengthening operations are identities.
   */
  private Optional<CompositeState> callStrengthen(
      CompositeState pCompositeState, CompositePrecision pCompositePrecision)
      throws CPAException, InterruptedException {
    ImmutableList<AbstractState> wrappedStates = pCompositeState.getWrappedStates();
    ImmutableList<Precision> wrappedPrecisions = pCompositePrecision.getWrappedPrecisions();
    int dim = wrappedStates.size();
    ImmutableList.Builder<AbstractState> newElements = ImmutableList.builder();

    boolean modified = false;
    for (int i = 0; i < dim; i++) {
      PrecisionAdjustment precisionAdjustment = precisionAdjustments.get(i);
      AbstractState oldElement = wrappedStates.get(i);
      Precision oldPrecision = wrappedPrecisions.get(i);
      Iterable<AbstractState> otherStates =
          Iterables.concat(wrappedStates.subList(0, i), wrappedStates.subList(i + 1, dim));

      Optional<? extends AbstractState> out =
          precisionAdjustment.strengthen(oldElement, oldPrecision, otherStates);
      if (!out.isPresent()) {
        return Optional.empty();
      }
      AbstractState unwrapped = out.get();
      if (unwrapped != oldElement) {
        modified = true;
      }
      newElements.add(unwrapped);
    }
    CompositeState outState = modified ? new CompositeState(newElements.build()) : pCompositeState;
    return Optional.of(outState);
  }
}
