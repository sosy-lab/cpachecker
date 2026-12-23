// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.location;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Verify.verify;

import com.google.common.collect.ImmutableSortedSet;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.sosy_lab.common.configuration.Configuration;
import org.sosy_lab.common.configuration.InvalidConfigurationException;
import org.sosy_lab.common.configuration.Option;
import org.sosy_lab.common.configuration.Options;
import org.sosy_lab.cpachecker.cfa.CFA;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.core.AnalysisDirection;
import org.sosy_lab.cpachecker.cpa.location.LocationState.BackwardsLocationState;

@Options(prefix = "cpa.location")
public class LocationStateFactory {

  // States are created when they are first requested. Some analyses create many location CPAs for
  // the same CFA, each of which only reaches a small part of it, for example the block analyses of
  // distributed summary synthesis.
  private final ConcurrentMap<CFANode, LocationState> states = new ConcurrentHashMap<>();
  private final ImmutableSortedSet<CFANode> allNodes;
  private final int maxNodeNumber;

  private final AnalysisDirection locationType;

  @Option(
      secure = true,
      description =
          "With this option enabled, function calls that occur"
              + " in the CFA are followed. By disabling this option one can traverse a function"
              + " without following function calls (in this case FunctionSummaryEdges are used)")
  private boolean followFunctionCalls = true;

  public LocationStateFactory(CFA pCfa, AnalysisDirection pLocationType, Configuration config)
      throws InvalidConfigurationException {
    config.inject(this);
    locationType = checkNotNull(pLocationType);

    Collection<CFANode> tmpNodes = pCfa.nodes();
    if (tmpNodes instanceof ImmutableSortedSet) {
      allNodes = (ImmutableSortedSet<CFANode>) tmpNodes;
    } else {
      allNodes = ImmutableSortedSet.copyOf(tmpNodes);
    }
    maxNodeNumber = allNodes.getLast().getNodeNumber();
  }

  public LocationState getState(CFANode node) {
    // Thread-cloned nodes and nodes with a number outside of the range of the CFA are created after
    // the CFA and are thus not part of it. All other nodes must be in the CFA.
    int nodeNumber = checkNotNull(node).getNodeNumber();
    verify(
        node.getCloneThreadId().isPresent()
            || nodeNumber < 0
            || nodeNumber > maxNodeNumber
            || allNodes.contains(node),
        "LocationState for CFANode %s in function %s requested,"
            + " but this node is not part of the current CFA.",
        node,
        node.getFunctionName());

    return states.computeIfAbsent(node, this::createLocationState);
  }

  private LocationState createLocationState(CFANode node) {
    return locationType == AnalysisDirection.BACKWARD
        ? new BackwardsLocationState(node, followFunctionCalls)
        : new LocationState(node, followFunctionCalls);
  }
}
