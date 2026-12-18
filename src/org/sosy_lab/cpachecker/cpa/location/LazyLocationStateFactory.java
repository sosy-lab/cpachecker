// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2026 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.location;

import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSortedSet;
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

/**
 * Creates the location state of a CFA node when it is first requested, instead of creating the
 * states of all nodes up front like {@link LocationStateFactory}. Otherwise, it returns the same
 * states as {@link LocationStateFactory}. An analysis that only reaches a small part of the CFA
 * thus only allocates states for that part, for example a block analysis of distributed summary
 * synthesis, which only reaches the nodes of its block and their direct successors.
 */
@Options(prefix = "cpa.location")
public final class LazyLocationStateFactory implements LocationStateProvider {

  private final ImmutableSortedSet<CFANode> nodes;
  private final ConcurrentMap<CFANode, LocationState> states = new ConcurrentHashMap<>();
  private final AnalysisDirection locationType;

  @Option(
      secure = true,
      description =
          "With this option enabled, function calls that occur"
              + " in the CFA are followed. By disabling this option one can traverse a function"
              + " without following function calls (in this case FunctionSummaryEdges are used)")
  private boolean followFunctionCalls = true;

  public LazyLocationStateFactory(CFA pCfa, AnalysisDirection pLocationType, Configuration pConfig)
      throws InvalidConfigurationException {
    pConfig.inject(this);
    locationType = checkNotNull(pLocationType);
    nodes = ImmutableSortedSet.copyOf(pCfa.nodes());
  }

  @Override
  public LocationState getState(CFANode pNode) {
    if (checkNotNull(pNode).getCloneThreadId().isPresent()) {
      // Thread-cloned nodes are created after the CFA and are not part of it.
      return states.computeIfAbsent(pNode, this::createLocationState);
    }
    int nodeNumber = pNode.getNodeNumber();
    if (nodeNumber >= 0 && nodeNumber <= nodes.getLast().getNodeNumber()) {
      return states.computeIfAbsent(
          pNode,
          node -> {
            Preconditions.checkNotNull(
                nodes.contains(node) ? node : null,
                "LocationState for CFANode %s in function %s requested,"
                    + " but this node is not part of the current CFA.",
                node,
                node.getFunctionName());
            return createLocationState(node);
          });
    }
    // Like LocationStateFactory, create a new state for nodes added after the construction.
    return createLocationState(pNode);
  }

  private LocationState createLocationState(CFANode pNode) {
    return locationType == AnalysisDirection.BACKWARD
        ? new BackwardsLocationState(pNode, followFunctionCalls)
        : new LocationState(pNode, followFunctionCalls);
  }
}
