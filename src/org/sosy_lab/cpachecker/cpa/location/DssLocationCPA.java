// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.location;

import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.defaults.AbstractCPA;
import org.sosy_lab.cpachecker.core.defaults.AutomaticCPAFactory;
import org.sosy_lab.cpachecker.core.interfaces.CPAFactory;
import org.sosy_lab.cpachecker.core.interfaces.StateSpacePartition;
import org.sosy_lab.cpachecker.core.interfaces.TransferRelation;

/**
 * Forward location CPA for DSS block analyses that creates its location states on demand.
 *
 * <p>DSS creates a separate CPA for every block of the decomposition. With {@link LocationCPA},
 * each of them would allocate a {@link LocationState} for every node of the whole program in its
 * {@link LocationStateFactory}, so memory grows with the number of blocks times the number of CFA
 * nodes, although a block analysis only visits the nodes of its block. This CPA uses a {@link
 * LazyLocationStateFactory} instead. Its states and transfer relation are the same as those of a
 * forward {@link LocationCPA}, but it does not support BAM or proof checking.
 */
public final class DssLocationCPA extends AbstractCPA {

  private final LocationStateProvider stateProvider;
  private final TransferRelation transferRelation;

  public static CPAFactory factory() {
    return AutomaticCPAFactory.forType(DssLocationCPA.class);
  }

  private DssLocationCPA(CFA pCfa, Configuration pConfig) throws InvalidConfigurationException {
    super("sep", "sep", null);
    stateProvider = new LazyLocationStateFactory(pCfa, pConfig);
    transferRelation = new LocationTransferRelation(stateProvider);
  }

  @Override
  public LocationState getInitialState(CFANode pNode, StateSpacePartition pPartition) {
    return stateProvider.getState(pNode);
  }

  @Override
  public TransferRelation getTransferRelation() {
    return transferRelation;
  }

  public LocationStateProvider getStateProvider() {
    return stateProvider;
  }
}
