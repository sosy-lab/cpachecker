// This file is part of CPAchecker,
// a tool for configurable software verification:
// https://cpachecker.sosy-lab.org
//
// SPDX-FileCopyrightText: 2007-2020 Dirk Beyer <https://www.sosy-lab.org>
//
// SPDX-License-Identifier: Apache-2.0

package org.sosy_lab.cpachecker.cpa.arg;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.FluentIterable.from;
import static org.sosy_lab.common.collect.Collections3.listAndElement;
import static org.sosy_lab.cpachecker.util.AbstractStates.extractLocation;
import static org.sosy_lab.cpachecker.util.AbstractStates.toState;

import com.google.common.base.Preconditions;
import com.google.common.base.Predicate;
import com.google.common.base.Predicates;
import com.google.common.base.Verify;
import com.google.common.collect.Collections2;
import com.google.common.collect.FluentIterable;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.Multimap;
import com.google.common.collect.Multimaps;
import com.google.common.collect.SetMultimap;
import com.google.common.collect.UnmodifiableIterator;
import com.google.common.graph.Traverser;
import java.io.IOException;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jspecify.annotations.NonNull;
import org.sosy_lab.cpachecker.cfa.DummyCFAEdge;
import org.sosy_lab.cpachecker.cfa.model.AssumeEdge;
import org.sosy_lab.cpachecker.cfa.model.CFAEdge;
import org.sosy_lab.cpachecker.cfa.model.CFANode;
import org.sosy_lab.cpachecker.cfa.model.FunctionCallEdge;
import org.sosy_lab.cpachecker.cfa.model.FunctionEntryNode;
import org.sosy_lab.cpachecker.cfa.model.FunctionExitNode;
import org.sosy_lab.cpachecker.cfa.model.FunctionSummaryEdge;
import org.sosy_lab.cpachecker.core.counterexample.AssumptionToEdgeAllocator;
import org.sosy_lab.cpachecker.core.counterexample.CFAEdgeWithAssumptions;
import org.sosy_lab.cpachecker.core.counterexample.CFAPathWithAdditionalInfo;
import org.sosy_lab.cpachecker.core.counterexample.CFAPathWithAssumptions;
import org.sosy_lab.cpachecker.core.counterexample.CounterexampleInfo;
import org.sosy_lab.cpachecker.core.interfaces.AbstractState;
import org.sosy_lab.cpachecker.core.interfaces.ConfigurableProgramAnalysis;
import org.sosy_lab.cpachecker.core.reachedset.ReachedSet;
import org.sosy_lab.cpachecker.core.reachedset.UnmodifiableReachedSet;
import org.sosy_lab.cpachecker.cpa.arg.path.ARGPath;
import org.sosy_lab.cpachecker.cpa.arg.path.ARGPathBuilder;
import org.sosy_lab.cpachecker.cpa.arg.path.PathIterator;
import org.sosy_lab.cpachecker.cpa.arg.path.PathPosition;
import org.sosy_lab.cpachecker.util.AbstractStates;
import org.sosy_lab.cpachecker.util.CFAUtils;
import org.sosy_lab.cpachecker.util.LoopStructure.Loop;
import org.sosy_lab.cpachecker.util.graph.GraphUtils;

/** Helper class with collection of ARG related utility methods. */
public class ARGUtils {

  private record ArgPathWithEdges(List<ARGState> states, List<CFAEdge> edges) {

    private ARGState getLastState() {
      return states.getLast();
    }

    /**
     * Create a copy of the current arg path with edges and append a new abstract state with its
     * corresponding edges to it.
     *
     * @param pNewParent the new parent state to append
     * @param pEdges The corresponding list of edges traversed to reach this abstract state. The
     *     list is reveresed (i.e., from child to parent).
     * @return A new instance of ArgPathWithEdges combining the current with the new information.
     */
    private ArgPathWithEdges copyWith(ARGState pNewParent, List<CFAEdge> pEdges) {
      CFAEdge last = edges.getLast();
      ImmutableList<ARGState> argStates = listAndElement(states, pNewParent);
      if (edges.isEmpty() || last.getPredecessor().equals(pEdges.getFirst().getSuccessor())) {
        return new ArgPathWithEdges(
            argStates, ImmutableList.<CFAEdge>builder().addAll(edges).addAll(pEdges).build());
      }

      ImmutableList.Builder<CFAEdge> path =
          ImmutableList.<CFAEdge>builder().addAll(edges).add(last);
      while (!last.getPredecessor().equals(pEdges.getFirst().getSuccessor())) {
        Collection<CFAEdge> successors = last.getPredecessor().getEnteringEdges().toList();
        last = Objects.requireNonNull(Iterables.getOnlyElement(successors));
        path.add(last);
      }
      return new ArgPathWithEdges(argStates, path.build());
    }
  }

  private ARGUtils() {}

  /**
   * Get all elements on all paths from the ARG root to a given element.
   *
   * @param pLastElement The last element in the paths.
   * @return A set of elements, all of which have pLastElement as their (transitive) child.
   */
  public static ImmutableSet<ARGState> getAllStatesOnPathsTo(ARGState pLastElement) {
    return getAllStatesOnPathsTo(ImmutableList.of(pLastElement));
  }

  /**
   * Get all elements on all paths from the ARG root to a set of given elements.
   *
   * @param pLastElements The last elements in the paths.
   * @return A set of elements, all of which have one of pLastElements as their (transitive) child.
   */
  public static ImmutableSet<ARGState> getAllStatesOnPathsTo(Iterable<ARGState> pLastElements) {
    return ImmutableSet.copyOf(
        Traverser.forGraph(ARGState::getParents).depthFirstPreOrder(pLastElements));
  }

  /** Get all abstract states without parents. */
  public static ImmutableSet<ARGState> getRootStates(UnmodifiableReachedSet pReached) {

    ImmutableSet.Builder<ARGState> result = ImmutableSet.builder();

    for (AbstractState e : pReached) {
      ARGState state = AbstractStates.extractStateByType(e, ARGState.class);
      if (state != null && state.getParents().isEmpty()) {
        result.add(state);
      }
    }

    return result.build();
  }

  /**
   * Explores the paths through the ARG starting at the given root state and considering only the
   * given relevant states, and checks if there is any branching that can not be mapped uniquely to
   * a branching in the CFA.
   *
   * @param pRootState the root state to start exploration from.
   * @param pRelevantStates the states to consider for exploration.
   * @return {@code true} if there is ambiguous branching, {@code false} otherwise.
   */
  public static boolean hasAmbiguousBranching(ARGState pRootState, Set<ARGState> pRelevantStates) {
    Objects.requireNonNull(pRootState);
    if (!pRelevantStates.contains(pRootState)) {
      return false;
    }
    Set<ARGState> visited = new HashSet<>();
    Deque<ARGState> waitlist = new ArrayDeque<>();
    waitlist.push(pRootState);
    visited.add(pRootState);
    while (!waitlist.isEmpty()) {
      ARGState current = waitlist.pop();
      List<ARGState> children =
          from(current.getChildren()).filter(Predicates.in(pRelevantStates)).toList();
      if (children.size() > 2) {
        return true;
      } else if (children.size() == 2) {
        ARGState firstChild = children.getFirst();
        ARGState secondChild = children.get(1);
        List<CFAEdge> edgesToFirstChild = current.getEdgesToChild(firstChild);
        if (edgesToFirstChild.size() > 1) {
          return true;
        }
        CFAEdge edgeToFirstChild = edgesToFirstChild.getFirst();
        if (!(edgeToFirstChild instanceof AssumeEdge assumeEdge)) {
          return true;
        }
        List<CFAEdge> edgesToSecondChild = current.getEdgesToChild(secondChild);
        if (edgesToSecondChild.size() > 1) {
          return true;
        }
        CFAEdge edgeToSecondChild = edgesToSecondChild.getFirst();
        if (!(edgeToSecondChild instanceof AssumeEdge)) {
          return true;
        }
        if (!CFAUtils.getComplimentaryAssumeEdge(assumeEdge).equals(edgeToSecondChild)) {
          return true;
        }
      }
      for (ARGState child : children) {
        if (visited.add(child)) {
          waitlist.push(child);
        }
      }
    }
    return false;
  }

  /**
   * Create a path in the ARG from root to the given element. If there are several such paths, one
   * is chosen arbitrarily.
   *
   * @param pLastElement The last element in the path.
   * @return A path from root to lastElement.
   */
  public static ARGPath getOnePathTo(ARGState pLastElement) {
    return getOnePathFromTo(x -> x.getParents().isEmpty(), pLastElement);
  }

  /**
   * The states with the given property on one path from the root to the given state, both included,
   * root first. The path follows the first parent of every state, which is cheaper than {@link
   * #getOnePathTo(ARGState)}.
   */
  public static ImmutableList<ARGState> getStatesOnOnePathTo(
      ARGState pState, Predicate<? super ARGState> pProperty) {
    List<ARGState> states = new ArrayList<>();
    for (ARGState state = pState; ; state = state.getParents().getFirst()) {
      if (pProperty.apply(state)) {
        states.add(state);
      }
      if (state.getParents().isEmpty()) {
        return ImmutableList.copyOf(states.reversed());
      }
    }
  }

  public static Optional<ARGPath> getOnePathTo(
      final ARGState pEndState, final Collection<ARGPath> pOtherPathThan) {

    List<ARGState> states = new ArrayList<>(); // reversed order
    Set<ARGState> seenElements = new HashSet<>();

    // each element of the path consists of the abstract state and the outgoing
    // edge to its successor

    ARGState currentARGState = pEndState;
    CFANode currentLocation = AbstractStates.extractLocation(pEndState);
    states.add(currentARGState);
    seenElements.add(currentARGState);

    Collection<PathPosition> tracePrefixesToAvoid =
        Collections2.transform(
            pOtherPathThan,
            otherPath -> {
              PathPosition result = otherPath.reversePathIterator().getPosition();
              CFANode expectedPostfixLoc = AbstractStates.extractLocation(pEndState);
              Verify.verify(result.getLocation().equals(expectedPostfixLoc));
              return result;
            });

    // Get all traces from pTryCoverOtherStatesThan that start at the same location
    tracePrefixesToAvoid = getTracePrefixesBeforePostfix(tracePrefixesToAvoid, currentLocation);

    boolean lastTransitionIsDifferent = false;
    while (!currentARGState.getParents().isEmpty()) {
      List<ARGState> potentialParents = new ArrayList<>(currentARGState.getParents());

      if (!tracePrefixesToAvoid.isEmpty()) {
        potentialParents.addAll(currentARGState.getCoveredByThis());
      }
      Iterator<ARGState> parents = potentialParents.iterator();

      boolean uniqueParentFound = false;
      ARGState parentElement = parents.next();

      do {
        while (!seenElements.add(parentElement) && parents.hasNext()) {
          // while seenElements already contained parentElement, try next parent
          parentElement = parents.next();
        }

        // goal: choosen a path that has not yet been taken
        uniqueParentFound = true;
        final CFANode parentLocation = extractLocation(parentElement);
        for (PathPosition t : tracePrefixesToAvoid) {
          if (t.getLocation().equals(parentLocation)) {
            uniqueParentFound = false;
            lastTransitionIsDifferent = false;
            break;
          }
        }

        lastTransitionIsDifferent = tracePrefixesToAvoid.isEmpty();
      } while (!uniqueParentFound && parents.hasNext());

      states.add(parentElement);

      currentARGState = parentElement;
      currentLocation = AbstractStates.extractLocation(currentARGState);
      tracePrefixesToAvoid = getTracePrefixesBeforePostfix(tracePrefixesToAvoid, currentLocation);
    }

    if (!lastTransitionIsDifferent) {
      return Optional.empty();
    }

    return Optional.of(new ARGPath(states.reversed()));
  }

  public static ARGPath getOnePathFromTo(final Predicate<ARGState> pIsStart, final ARGState pEnd) {
    List<ARGState> states = new ArrayList<>(); // reversed order
    Set<ARGState> seenElements = new HashSet<>();

    // each element of the path consists of the abstract state and the outgoing
    // edge to its successor

    ARGState currentARGState = pEnd;
    states.add(currentARGState);
    seenElements.add(currentARGState);
    Deque<ARGState> backTrackPoints = new ArrayDeque<>();
    Deque<List<ARGState>> backTrackOptions = new ArrayDeque<>();

    while (!pIsStart.apply(currentARGState)) {
      Iterator<ARGState> parents = currentARGState.getParents().iterator();

      ARGState parentElement = parents.next();

      while (!pIsStart.apply(parentElement)
          && seenElements.contains(parentElement)
          && parents.hasNext()) {
        // while seenElements already contained parentElement, try next parent
        parentElement = parents.next();
      }

      if (!pIsStart.apply(parentElement) && seenElements.contains(parentElement)) {
        // Backtrack
        checkArgument(
            !backTrackPoints.isEmpty(), "No ARG path from the target state to a root state.");
        ARGState backTrackPoint = backTrackPoints.pop();
        ListIterator<ARGState> stateIterator = states.listIterator(states.size());
        while (stateIterator.hasPrevious() && !stateIterator.previous().equals(backTrackPoint)) {
          stateIterator.remove();
        }
        List<ARGState> options = backTrackOptions.pop();
        for (ARGState parent : backTrackPoint.getParents()) {
          if (!options.contains(parent)) {
            seenElements.add(parent);
          }
        }
        currentARGState = backTrackPoint;
      } else {
        // Record backtracking options
        if (parents.hasNext()) {
          List<ARGState> options = new ArrayList<>(1);
          while (parents.hasNext()) {
            ARGState parent = parents.next();
            if (!seenElements.contains(parent)) {
              options.add(parent);
            }
          }
          if (!options.isEmpty()) {
            backTrackPoints.push(currentARGState);
            backTrackOptions.push(options);
          }
        }

        seenElements.add(parentElement);
        states.add(parentElement);

        currentARGState = parentElement;
      }
    }
    return new ARGPath(states.reversed());
  }

  /**
   * Create the shortest path in the ARG from root to the given element. If there are several such
   * paths, one is chosen arbitrarily. This method is suited for analysis where {@link
   * ARGUtils#getOnePathTo(ARGState)} is not fast enough due to the structure of the ARG.
   *
   * @param pLastElement The last element in the path.
   * @return A path from root to lastElement.
   */
  public static ARGPath getShortestPathTo(final ARGState pLastElement) {
    Map<ARGState, ARGState> searchTree = new HashMap<>();
    Deque<ARGState> waitlist = new ArrayDeque<>();
    searchTree.put(pLastElement, null);
    waitlist.add(pLastElement);
    ARGState firstElement = null;
    while (!waitlist.isEmpty()) {
      ARGState currentState = waitlist.pop();
      for (ARGState parent : currentState.getParents()) {
        if (parent.getParents().isEmpty()) {
          firstElement = parent;
          searchTree.put(parent, currentState);
          break;
        }
        if (!searchTree.containsKey(parent)) {
          waitlist.add(parent);
          searchTree.put(parent, currentState);
        }
      }
      if (firstElement != null) {
        break;
      }
    }
    assert firstElement != null : "ARG seems to have no initial state (state without parents)!";
    ImmutableList.Builder<ARGState> path = ImmutableList.builder();
    while (firstElement != null) {
      path.add(firstElement);
      firstElement = searchTree.get(firstElement);
    }
    return new ARGPath(path.build());
  }

  public static Collection<PathPosition> getTracePrefixesBeforePostfix(
      final Collection<PathPosition> pTracePosition, final CFANode pPostfixLocation) {

    Preconditions.checkNotNull(pTracePosition);
    Preconditions.checkNotNull(pPostfixLocation);

    ImmutableList.Builder<PathPosition> result = ImmutableList.builder();

    for (PathPosition p : pTracePosition) {

      if (pPostfixLocation.equals(p.getLocation())) {
        PathIterator it = p.reverseIterator();

        if (!it.hasNext()) {
          continue;
        }

        it.advance();
        result.add(it.getPosition());
      }
    }

    return result.build();
  }

  /**
   * Get one random path from the ARG root to an ARG leaf.
   *
   * @param root The root state of an ARG (may not have any parents)
   */
  public static ARGPath getRandomPath(final ARGState root) {
    checkArgument(root.getParents().isEmpty());

    List<ARGState> states = new ArrayList<>();
    ARGState currentElement = root;
    while (!currentElement.getChildren().isEmpty()) {
      states.add(currentElement);
      currentElement = currentElement.getChildren().getFirst();
    }
    states.add(currentElement);
    return new ARGPath(states);
  }

  private static boolean isRelevantLocation(CFANode pInput) {
    return pInput.isLoopStart()
        || pInput instanceof FunctionEntryNode
        || pInput instanceof FunctionExitNode;
  }

  public static boolean isRelevantState(ARGState state) {
    return AbstractStates.isTargetState(state)
        || Iterables.any(AbstractStates.extractLocations(state), ARGUtils::isRelevantLocation)
        || !state.wasExpanded()
        || state.shouldBeHighlighted();
  }

  /**
   * Project the ARG to a subset of "relevant" states. The result is a SetMultimap containing the
   * successor relationships between all relevant states. A pair of states (a, b) is in the
   * SetMultimap, if there is a path through the ARG from a to b which does not pass through any
   * other relevant state.
   *
   * <p>To get the predecessor relationship, you can use {@link
   * Multimaps#invertFrom(com.google.common.collect.Multimap, com.google.common.collect.Multimap)}.
   *
   * @param root The start of the subgraph of the ARG to project (always considered relevant).
   * @param isRelevant The predicate determining which states are in the resulting relationship.
   */
  public static SetMultimap<ARGState, ARGState> projectARG(
      final ARGState root,
      final Function<? super ARGState, ? extends Iterable<ARGState>> successorFunction,
      Predicate<? super ARGState> isRelevant) {

    return GraphUtils.projectARG(root, successorFunction, isRelevant);
  }

  /**
   * Find a path in the ARG. The necessary information to find the path is a boolean value for each
   * successor of a branching state that indicates whether this successor is on the path.
   *
   * <p>Note that a branching in the ARG is not necessarily a branching of the CFA: a CPA may create
   * several successors for the same edge, for example to check a location invariant of an SV-LIB
   * program. Such successors need not be mutually exclusive, so the branching information can allow
   * several of them. This is supported as long as the path ends in all of them, otherwise this
   * method gives up.
   *
   * @param root The root element of the ARG (where to start the path)
   * @param stateFilter Only consider the subset of ARG states that satisfy this filter.
   * @param branchingInformation A function from an ARG state and one of its successors to a boolean
   *     value indicating whether this successor is on the path. It is only called for ARG states
   *     with more than one successor.
   * @return A path through the ARG unambiguously described by the branching information.
   * @throws IllegalArgumentException If the direction information doesn't match the ARG, the ARG is
   *     inconsistent, or the branching information allows several different successors.
   */
  public static ARGPath getPathFromBranchingInformation(
      ARGState root,
      Predicate<? super ARGState> stateFilter,
      BiPredicate<ARGState, ARGState> branchingInformation)
      throws IllegalArgumentException {

    checkArgument(stateFilter.test(root));

    ARGPathBuilder builder = ARGPath.builder();
    ARGState currentElement = root;
    while (!currentElement.isTarget()) {
      final ImmutableSet<ARGState> childrenInArg =
          from(currentElement.getChildren()).filter(stateFilter).toSet();

      if (childrenInArg.isEmpty()) {
        return builder.build(currentElement);
      } else if (childrenInArg.size() == 1) {
        // only one successor, easy
        final ARGState child = Iterables.getOnlyElement(childrenInArg);
        builder.add(currentElement, currentElement.getEdgeToChild(child));
        currentElement = child;
      } else {
        final ARGState finalCurrentElement = currentElement;
        final ImmutableList<ARGState> possibleChildren =
            from(childrenInArg)
                .filter(
                    currentChild -> branchingInformation.test(finalCurrentElement, currentChild))
                .toList();
        // The direction information is either missing for this branching or it excludes all
        // successors, in both cases the path cannot be determined any further.
        checkArgument(
            !possibleChildren.isEmpty(),
            "ARG branches but direction information excludes all successors of state %s!",
            currentElement.getStateId());

        final ARGState child = possibleChildren.getFirst();
        if (possibleChildren.size() > 1) {
          // Several successors can be possible, because the successors of a branching need not be
          // mutually exclusive: OverflowCPA for example creates one successor per possible overflow
          // of an edge, and a single edge can have several operations that overflow for the same
          // values. Continuing with an arbitrary one of them is only safe if the path ends in all
          // of them, otherwise we would have to guess which one is on the path and could end up
          // walking in a cycle of the ARG.
          checkArgument(
              possibleChildren.stream()
                  .allMatch(currentChild -> areIndistinguishableTargetStates(child, currentChild)),
              "ARG branches into several different possible successors of state %s!",
              currentElement.getStateId());
        }
        builder.add(currentElement, currentElement.getEdgeToChild(child));
        currentElement = child;
      }
    }

    return builder.build(currentElement);
  }

  /**
   * Check whether a counterexample ending in one of two ARG states is the same as a counterexample
   * ending in the other one. Because a path is not continued beyond a target state, this is the
   * case if both are target states with the same program locations and call stack.
   */
  private static boolean areIndistinguishableTargetStates(ARGState pState1, ARGState pState2) {
    return pState1.isTarget()
        && pState2.isTarget()
        && ImmutableSet.copyOf(AbstractStates.extractLocations(pState1))
            .equals(ImmutableSet.copyOf(AbstractStates.extractLocations(pState2)))
        && AbstractStates.extractOptionalCallstackWraper(pState1)
            .equals(AbstractStates.extractOptionalCallstackWraper(pState2));
  }

  /**
   * This method gets all children from an ARGState, but replaces all covered states by their
   * respective covering state. It can be seen as giving a view of the ARG where the covered states
   * are transparently replaced by their covering state.
   *
   * <p>The returned collection is unmodifiable and a live view of the children of the given state.
   *
   * @param s an ARGState
   * @return The children with covered states transparently replaced.
   */
  public static Collection<ARGState> getUncoveredChildrenView(final ARGState s) {
    return new AbstractCollection<>() {

      @Override
      public Iterator<ARGState> iterator() {

        return new UnmodifiableIterator<>() {
          private final Iterator<ARGState> children = s.getChildren().iterator();

          @Override
          public boolean hasNext() {
            return children.hasNext();
          }

          @Override
          public ARGState next() {
            ARGState child = children.next();
            if (child.isCovered()) {
              return checkNotNull(child.getCoveringState());
            }
            return child;
          }
        };
      }

      @Override
      public int size() {
        return s.getChildren().size();
      }
    };
  }

  /**
   * Check consistency of ARG, and consistency between ARG and reached set.
   *
   * <p>Checks we do here currently: - child-parent relationship of ARG states - states in ARG are
   * also in reached set and vice versa (as far as possible to check) - no destroyed states present
   *
   * <p>This method is potentially expensive, and should be called only from an assert statement.
   *
   * @return <code>true</code>
   * @throws AssertionError If any consistency check is violated.
   */
  public static boolean checkARG(ReachedSet pReached) {
    // Not all states in ARG might be reachable from a single root state
    // in case of multiple initial states and disjoint ARGs.

    for (ARGState e : from(pReached).transform(toState(ARGState.class))) {
      assert e != null : "Reached set contains abstract state without ARGState.";
      assert !e.isDestroyed()
          : "Reached set contains destroyed ARGState, which should have been removed.";

      for (ARGState parent : e.getParents()) {
        assert parent.getChildren().contains(e)
            : "Reference from parent to child is missing in ARG";
        assert pReached.contains(parent) : "Referenced parent is missing in reached";
      }

      for (ARGState child : e.getChildren()) {
        assert child.getParents().contains(e) : "Reference from child to parent is missing in ARG";

        // Usually, all children should be in reached set, with two exceptions.
        // 1) Covered states need not be in the reached set (this depends on
        // cpa.arg.keepCoveredStatesInReached),
        // but if they are not in the reached set, they may not have children.
        // 2) If the state is the sibling of the target state, it might have not
        // been added to the reached set if CPAAlgorithm stopped before.
        // But in this case its parent is in the waitlist.

        if (!pReached.contains(child)) {
          assert (child.isCovered() && child.getChildren().isEmpty()) // 1)
                  || pReached.getWaitlist().containsAll(child.getParents()) // 2)
              : "Referenced child is missing in reached set.";
        }
      }
    }

    return true;
  }

  /**
   * Produce an automaton in the format for the AutomatonCPA from a given path. The automaton
   * matches exactly the edges along the path. If there is a target state, it is signaled as an
   * error state in the automaton.
   *
   * @param sb Where to write the automaton to
   * @param pRootState The root of the ARG
   * @param pPathStates The states along the path
   * @param pCounterExample Given to try to write exact variable assignment values into the
   *     automaton, may be null
   */
  public static void producePathAutomaton(
      Appendable sb,
      ARGState pRootState,
      Set<ARGState> pPathStates,
      String name,
      @Nullable CounterexampleInfo pCounterExample)
      throws IOException {
    producePathAutomaton(sb, pRootState, pPathStates, name, pCounterExample, false);
  }

  /**
   * Produce an automaton in the format for the AutomatonCPA from a given path, used to restrict the
   * exploration of a counterexample-check to that path. If there is a target state, it is signaled
   * as an error state in the automaton only if the specification automaton is also violated.
   *
   * @param sb Where to write the automaton to
   * @param pRootState The root of the ARG
   * @param pPathStates The states along the path
   * @param pCounterExample Given to try to write exact variable assignment values into the
   *     automaton, may be null
   */
  public static void produceCounterexampleAutomaton(
      Appendable sb,
      ARGState pRootState,
      Set<ARGState> pPathStates,
      String name,
      @Nullable CounterexampleInfo pCounterExample)
      throws IOException {
    producePathAutomaton(sb, pRootState, pPathStates, name, pCounterExample, true);
  }

  private static final String VIOLATION_ASSERTION = "ASSERT !CHECK(\"internalStateIsTarget\") ";

  private static void producePathAutomaton(
      Appendable sb,
      ARGState pRootState,
      Set<ARGState> pPathStates,
      String name,
      @Nullable CounterexampleInfo pCounterExample,
      boolean forCounterexample)
      throws IOException {

    Multimap<ARGState, CFAEdgeWithAssumptions> valueMap = ImmutableListMultimap.of();

    if (pCounterExample != null && pCounterExample.isPreciseCounterExample()) {
      valueMap = pCounterExample.getExactVariableValues();
    }

    createAutomatonHeader(sb, name, pRootState);

    int multiEdgeCount = 0; // see below

    for (ARGState s : ImmutableList.sortedCopyOf(pPathStates)) {

      sb.append("STATE USEFIRST ARG" + s.getStateId() + " :\n");

      for (ARGState child : s.getChildren()) {
        if (forCounterexample && !pPathStates.contains(child)) {
          // We only want to follow the path of the counterexample,
          // so we ignore all children that are not on this path.
          continue;
        }

        if (child.isCovered()) {
          child = child.getCoveringState();
          assert !child.isCovered();
        }

        if (pPathStates.contains(child)) {
          List<CFAEdge> allEdges = s.getEdgesToChild(child);
          CFAEdge edge;

          if (allEdges.size() > 1) {
            // this is a dynamic multi edge
            // The successor state might have several incoming MultiEdges.
            // In this case the state names like ARG<successor>_0 would occur
            // several times.
            // So we add this counter to the state names to make them unique.
            multiEdgeCount++;
            edge = handleMultiEdge(sb, child, allEdges, multiEdgeCount);
          } else {
            edge = resolveSingleEdge(s, child, allEdges);
          }
          handleMatchCase(sb, edge);

          if (child.isTarget()) {
            if (forCounterexample) {
              sb.append(VIOLATION_ASSERTION);
              sb.append("GOTO ARG" + child.getStateId());
            } else {
              sb.append("ERROR");
            }
          } else {
            addAssumption(valueMap, s, edge, sb);
            sb.append("GOTO ARG" + child.getStateId());
          }
          sb.append(";\n");
        }
      }
      if (forCounterexample && s.isTarget()) {
        // Create a self-loop for the target state to continue until the specification automaton is
        // violated
        sb.append("    TRUE -> " + VIOLATION_ASSERTION + "GOTO ARG" + s.getStateId() + ";\n\n");
      } else {
        sb.append("    TRUE -> STOP;\n\n");
      }
    }
    sb.append("END AUTOMATON\n");
  }

  /**
   * Produce an automaton in the format for the AutomatonCPA from a given path. The automaton
   * matches the edges along the path until a state is at location which is also included in a loop.
   * Then this loop is recreated. Outgoing edges of this loop are then handled once again as they
   * occur in the path. So for all outgoing edges of a loop which do not occur in the given path we
   * create a sink (TRUE) and for the outgoing edge which is on the path we continue with unrolling
   * the ARGPath from this point. If there is a target state, it is signaled as an error state in
   * the automaton.
   *
   * <p>This method does not work if the path has recursive elements.
   *
   * @param sb Where to write the automaton to
   * @param pRootState The root of the ARG
   * @param pPathStates The states along the path
   * @param name the name the automaton should have
   * @param loopsToUproll the loops which should be recreated in the automaton
   */
  public static void producePathAutomatonWithLoops(
      Appendable sb,
      ARGState pRootState,
      Set<ARGState> pPathStates,
      String name,
      Set<Loop> loopsToUproll)
      throws IOException {

    sb.append("CONTROL AUTOMATON " + name + "\n\n");
    sb.append("INITIAL STATE ARG" + pRootState.getStateId() + ";\n\n");

    int multiEdgeCount = 0; // see below

    ARGState inLoopState = null;
    ARGState outLoopState = null;
    ARGState inFunctionState = null;
    ARGState outFunctionState = null;
    Map<ARGState, ARGState> inToOutLoopMap = new HashMap<>();
    Map<ARGState, ARGState> inToOutFunctionsMap = new HashMap<>();

    CFANode inLoopNode = null;
    CFANode inFunctionNode = null;

    ImmutableList<ARGState> sortedStates = ImmutableList.sortedCopyOf(pPathStates);

    Deque<String> sortedFunctionOccurrence = new ArrayDeque<>();
    for (ARGState s : sortedStates) {
      CFANode node = extractLocation(s);
      if (sortedFunctionOccurrence.isEmpty()
          || !sortedFunctionOccurrence.getLast().equals(node.getFunctionName())) {
        sortedFunctionOccurrence.add(node.getFunctionName());
      }
    }

    for (ARGState s : sortedStates) {
      CFANode loc = AbstractStates.extractLocation(s);

      boolean loopFound = false;
      for (Loop loop : loopsToUproll) {
        if (loop.getLoopNodes().contains(loc)) {
          loopFound = true;
          break;
        }
      }

      if (loopFound && inLoopState == null) {
        inLoopState = s;
        inLoopNode = extractLocation(inLoopState);
        outLoopState = null;

      } else if (!loopFound
          && inLoopNode != null
          && !inLoopNode.getFunctionName().equals(extractLocation(s).getFunctionName())) {
        // function call inside a loop we want to uproll

      } else if (!loopFound
          && inLoopNode == null
          && loc.getLeavingSummaryEdge() != null
          && inFunctionState == null
          // we have found the function where the error is, as we do not support
          // direct and indirect recursion we know that we can skip all other function
          // calls right now
          && sortedFunctionOccurrence.getFirst().equals(sortedFunctionOccurrence.getLast())
          && sortedFunctionOccurrence.size() > 1) {
        // function call in the path we want to uproll
        inFunctionState = s;
        inFunctionNode = extractLocation(inFunctionState);
        outFunctionState = null;

      } else if (inFunctionNode != null
          && !inFunctionNode.getFunctionName().equals(extractLocation(s).getFunctionName())) {
        // as long as we are in the other function we can just continue, this is handled later on

      } else if (!loopFound) {
        if (inLoopState != null && outLoopState == null) {
          outLoopState = s;
          inToOutLoopMap.put(inLoopState, outLoopState);
          inLoopNode = null;
          inLoopState = null;
        }
        if (inFunctionState != null && outFunctionState == null) {
          outFunctionState = s;
          inToOutFunctionsMap.put(inFunctionState, outFunctionState);
          inFunctionNode = null;
          inFunctionState = null;
        }
        if (!sortedFunctionOccurrence.getFirst().equals(extractLocation(s).getFunctionName())) {
          sortedFunctionOccurrence.removeFirst();
        }

        sb.append("STATE USEFIRST ARG" + s.getStateId() + " :\n");

        // no loop found up to now, we can create the states without
        // any special constraints
        if (!loopFound) {
          for (ARGState child : s.getChildren()) {
            if (child.isCovered()) {
              child = child.getCoveringState();
              assert !child.isCovered();
            }

            if (pPathStates.contains(child)) {
              List<CFAEdge> allEdges = s.getEdgesToChild(child);
              CFAEdge edge;

              if (allEdges.size() == 1) {
                edge = Iterables.getOnlyElement(allEdges);

                // this is a dynamic multi edge
              } else {
                // The successor state might have several incoming MultiEdges.
                // In this case the state names like ARG<successor>_0 would occur
                // several times.
                // So we add this counter to the state names to make them unique.
                multiEdgeCount++;

                // first, write edge entering the list
                int i = 0;
                sb.append("    MATCH \"");
                escape(allEdges.get(i).getRawStatement(), sb);
                sb.append("\" -> ");
                sb.append("GOTO ARG" + child.getStateId() + "_" + (i + 1) + "_" + multiEdgeCount);
                sb.append(";\n");

                // inner part (without first and last edge)
                for (; i < allEdges.size() - 1; i++) {
                  sb.append(
                      "STATE USEFIRST ARG"
                          + child.getStateId()
                          + "_"
                          + i
                          + "_"
                          + multiEdgeCount
                          + " :\n");
                  sb.append("    MATCH \"");
                  escape(allEdges.get(i).getRawStatement(), sb);
                  sb.append("\" -> ");
                  sb.append("GOTO ARG" + child.getStateId() + "_" + (i + 1) + "_" + multiEdgeCount);
                  sb.append(";\n");
                }

                // last edge connecting it with the real successor
                edge = allEdges.get(i);
                sb.append(
                    "STATE USEFIRST ARG"
                        + child.getStateId()
                        + "_"
                        + i
                        + "_"
                        + multiEdgeCount
                        + " :\n");
              }

              handleMatchCase(sb, edge);

              if (child.isTarget()) {
                sb.append("ERROR");
              } else {
                sb.append("GOTO ARG" + child.getStateId());
              }
              sb.append(";\n");
            }
          }
        }
        sb.append("    TRUE -> STOP;\n\n");
      }
    }

    // now handle loop
    for (Entry<ARGState, ARGState> entry : inToOutLoopMap.entrySet()) {
      ARGState intoLoopState = entry.getKey();
      ARGState outOfLoopState = entry.getValue();
      handleLoop(sb, loopsToUproll, intoLoopState, outOfLoopState);
    }

    for (Entry<ARGState, ARGState> entry : inToOutFunctionsMap.entrySet()) {
      ARGState intoFunctionState = entry.getKey();
      ARGState outOfFunctionState = entry.getValue();
      handleFunctionCall(sb, intoFunctionState, outOfFunctionState);
    }

    // last loop encountered has no outgoing edge
    if (inLoopState != null) {
      handleLoop(sb, loopsToUproll, inLoopState, null);
    }

    sb.append("END AUTOMATON\n");
  }

  private static void createAutomatonHeader(Appendable sb, String name, ARGState pRootState)
      throws IOException {
    sb.append("CONTROL AUTOMATON " + name + "\n\n");
    sb.append("INITIAL STATE ARG" + pRootState.getStateId() + ";\n\n");
  }

  /**
   * Returns the edge from {@code s} to {@code child}, given there is at most one. Substitutes a
   * dummy edge if there is none at all (e.g. caused by SSCCPA).
   */
  private static CFAEdge resolveSingleEdge(
      ARGState s, ARGState child, List<CFAEdge> edgesFromParent) {
    if (edgesFromParent.isEmpty()) {
      return new DummyCFAEdge(extractLocation(s), extractLocation(child));
    }
    return Iterables.getOnlyElement(edgesFromParent);
  }

  /**
   * Writes the {@code MATCH "..." ->} for a list of consecutive edges (size must be > 1) from a
   * state to its {@code child}, resolving a multi edge into a chain of intermediate {@code STATE}
   * blocks, and returns the final edge to match into {@code child} itself.
   *
   * @param multiEdgeCount The id to disambiguate the intermediate states of this multi edge from
   *     those of any other multi edge into the same {@code child}.
   */
  private static CFAEdge handleMultiEdge(
      Appendable sb, ARGState child, List<CFAEdge> allEdges, int multiEdgeCount)
      throws IOException {
    assert allEdges.size() > 1;
    CFAEdge edge;

    for (int i = 0; i < allEdges.size() - 1; i++) {
      if (i > 0) {
        sb.append(
            "STATE USEFIRST ARG" + child.getStateId() + "_" + i + "_" + multiEdgeCount + " :\n");
      }
      handleMatchCase(sb, allEdges.get(i));
      sb.append("GOTO ARG" + child.getStateId() + "_" + (i + 1) + "_" + multiEdgeCount);
      sb.append(";\n");
    }

    edge = allEdges.getLast();
    sb.append(
        "STATE USEFIRST ARG"
            + child.getStateId()
            + "_"
            + (allEdges.size() - 1)
            + "_"
            + multiEdgeCount
            + " :\n");

    return edge;
  }

  private static void handleFunctionCall(Appendable sb, ARGState callState, ARGState returnState)
      throws IOException {
    FunctionSummaryEdge sumEdge = extractLocation(callState).getLeavingSummaryEdge();
    CFANode sumEdgePredecessor = sumEdge.getPredecessor();

    sb.append("STATE USEFIRST ARG")
        .append(Integer.toString(callState.getStateId()))
        .append(" :\n")
        .append("    TRUE -> ");
    handleGotoNode(sb, sumEdgePredecessor, true);

    handleUseFirstNode(sb, sumEdgePredecessor, true);

    sb.append("    ( CHECK(location, \"functionname==")
        .append(sumEdgePredecessor.getFunctionName())
        .append("\")) -> ");
    handleGotoArg(sb, returnState); // edge from function back to path

    sb.append("    TRUE -> ");
    handleGotoNode(sb, sumEdgePredecessor, true);
    sb.append("\n");
  }

  private static void handleLoop(
      Appendable sb, Set<Loop> loopsToUproll, ARGState intoLoopState, ARGState outOfLoopState)
      throws IOException {

    Set<CFANode> handledNodes = new HashSet<>();
    Deque<CFANode> nodesToHandle = new ArrayDeque<>();
    CFANode loopHead = AbstractStates.extractLocation(intoLoopState);
    nodesToHandle.offer(loopHead);
    boolean isFirstLoopIteration = true;
    while (!nodesToHandle.isEmpty()) {
      CFANode curNode = nodesToHandle.poll();
      if (!handledNodes.add(curNode)) {
        continue;
      }

      if (isFirstLoopIteration) {
        sb.append("STATE USEFIRST ARG")
            .append(Integer.toString(intoLoopState.getStateId()))
            .append(" :\n");
        isFirstLoopIteration = false;
      } else {
        handleUseFirstNode(sb, curNode, false);
      }

      for (CFAEdge edge : curNode.getLeavingEdges()) {
        CFANode edgeSuccessor = edge.getSuccessor();

        // skip function calls
        if (edge instanceof FunctionCallEdge functionCallEdge) {
          CFANode sumEdgeSuccessor = functionCallEdge.getReturnNode();

          // only continue if we do not meet the loophead again
          if (!sumEdgeSuccessor.equals(loopHead)) {
            nodesToHandle.offer(sumEdgeSuccessor);
          }

          sb.append("    TRUE -> ");
          handleGotoNode(sb, curNode, true);

          handleUseFirstNode(sb, curNode, true);

          sb.append("    ( CHECK(location, \"functionname==")
              .append(edge.getPredecessor().getFunctionName())
              .append("\")) -> ");

          handlePossibleOutOfLoopSuccessor(sb, intoLoopState, loopHead, sumEdgeSuccessor);

          sb.append("    TRUE -> ");
          handleGotoNode(sb, curNode, true);

          // all other edges can be handled together
        } else {
          boolean stillInLoop = false;
          for (Loop loop : loopsToUproll) {
            if (loop.getLoopNodes().contains(edgeSuccessor)) {
              stillInLoop = true;
              break;
            }
          }

          handleMatchCase(sb, edge);

          // we are still in the loop, so we do not need to handle special cases
          if (stillInLoop && !edgeSuccessor.equals(loopHead)) {
            handleGotoNode(sb, edgeSuccessor, false);

            nodesToHandle.offer(edgeSuccessor);

            // we are in the loop but reaching the head again
          } else if (stillInLoop) {
            handleGotoArg(sb, intoLoopState);

            // out of loop edge, check if it is the same edge as in the ARGPath
            // if not we need a sink with STOP
          } else if (outOfLoopState == null
              || !AbstractStates.extractLocation(outOfLoopState).equals(edgeSuccessor)) {
            sb.append("STOP;\n");

            // here we go out of the loop back to the ARG path
          } else {
            handleGotoArg(sb, outOfLoopState);
          }
        }
      }
      sb.append("    TRUE -> STOP;\n\n");
    }
  }

  private static void handleMatchCase(Appendable sb, CFAEdge edge) throws IOException {
    sb.append("    MATCH \"");
    escape(edge.getRawStatement(), sb);
    sb.append("\" -> ");
  }

  private static void handleUseFirstNode(Appendable sb, CFANode node, boolean isFunctionSink)
      throws IOException {
    sb.append("STATE USEFIRST NODE").append(Integer.toString(node.getNodeNumber()));

    if (isFunctionSink) {
      sb.append("_FUNCTIONSINK");
    }

    sb.append(" :\n");
  }

  private static void handleGotoArg(Appendable sb, ARGState state) throws IOException {
    sb.append("GOTO ARG").append(Integer.toString(state.getStateId())).append(";\n");
  }

  private static void handleGotoNode(Appendable sb, CFANode node, boolean isFunctionSink)
      throws IOException {
    sb.append("GOTO NODE").append(Integer.toString(node.getNodeNumber()));

    if (isFunctionSink) {
      sb.append("_FUNCTIONSINK");
    }

    sb.append(";\n");
  }

  private static void handlePossibleOutOfLoopSuccessor(
      Appendable sb, ARGState intoLoopState, CFANode loopHead, CFANode successor)
      throws IOException {

    // depending on successor add the transition for going out of the loop
    if (successor.equals(loopHead)) {
      handleGotoArg(sb, intoLoopState);
    } else {
      handleGotoNode(sb, successor, false);
    }
  }

  private static void addAssumption(
      Multimap<ARGState, CFAEdgeWithAssumptions> pValueMap,
      ARGState pState,
      CFAEdge pEdge,
      Appendable sb)
      throws IOException {

    Iterable<CFAEdgeWithAssumptions> assumptions = pValueMap.get(pState);
    assumptions = Iterables.filter(assumptions, a -> a.getCFAEdge().equals(pEdge));
    if (Iterables.isEmpty(assumptions)) {
      return;
    }
    addAssumption(Iterables.getOnlyElement(assumptions), sb);
  }

  private static void addAssumption(CFAEdgeWithAssumptions pCFAEdgeWithAssignments, Appendable sb)
      throws IOException {

    if (pCFAEdgeWithAssignments != null) {
      String code = pCFAEdgeWithAssignments.getAsCode();

      if (!code.isEmpty()) {
        sb.append("ASSUME {" + code + "} ");
      }
    }
  }

  private static void escape(String s, Appendable appendTo) throws IOException {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\n' -> appendTo.append("\\n");
        case '\r' -> appendTo.append("\\r");
        case '\"' -> appendTo.append("\\\"");
        case '\\' -> appendTo.append("\\\\");
        default -> appendTo.append(c);
      }
    }
  }

  /**
   * Attempts to get the counterexample registered with the given target state, or, if no
   * counterexample has been registered with the target state, attempts to create a counterexample.
   *
   * <p>Currently, there are multiple issues with this function:
   *
   * <ol>
   *   <li>This function may fail to create a counterexample due to a conceptual issue with BAM.
   *       Therefore, the return value of this function is wrapped in an {@link Optional}. When this
   *       issue is fixed, the prefix "try" should be removed from the function name and the return
   *       type should be changed to {@link CounterexampleInfo}.
   *   <li>If no counterexample is registered for the state yet, this function uses a heuristic for
   *       determining whether the counterexample should be marked as imprecise. Currently, this
   *       heuristic will simply always mark a counterexample as feasible if and only if the
   *       analysis used consists of either a ValueAnalysisCPA or an SMGCPA.
   * </ol>
   *
   * @param pTargetState the target state to get the counterexample for.
   * @param pCPA the analysis that was used to explore the state space.
   * @param pAssumptionToEdgeAllocator if no counterexample was registered for the state yet, this
   *     component will be used to mapping assumptions over variables extracted from the states on
   *     the target path to the edges of the target path of the counterexample.
   * @return the counterexample registered with the given target state, or, if no counterexample has
   *     been registered with the target state, a counterexample created heuristically, or {@link
   *     Optional#empty()}.
   */
  public static Optional<CounterexampleInfo> tryGetOrCreateCounterexampleInformation(
      ARGState pTargetState,
      ConfigurableProgramAnalysis pCPA,
      AssumptionToEdgeAllocator pAssumptionToEdgeAllocator) {
    Optional<CounterexampleInfo> cex = pTargetState.getCounterexampleInformation();
    Objects.requireNonNull(pCPA);
    Objects.requireNonNull(pAssumptionToEdgeAllocator);
    if (cex.isPresent()) {
      return cex;
    }
    ARGPath path = ARGUtils.getOnePathTo(pTargetState);
    if (path.getFullPath().isEmpty()) {
      // path is invalid,
      // this might be a partial path in BAM, from an intermediate TargetState to root of its
      // ReachedSet.
      // TODO this check does not avoid dummy-paths in BAM, that might exist in main-reachedSet.
      return Optional.empty();
    }

    CFAPathWithAdditionalInfo additionalInfo = CFAPathWithAdditionalInfo.of(path, pCPA);

    // We should not claim that the counterexample is precise unless we have one unique path
    Set<ARGState> states = path.getStateSet();
    if (states.stream().allMatch(s -> states.containsAll(s.getParents()))) {
      CFAPathWithAssumptions assignments =
          CFAPathWithAssumptions.of(path, pCPA, pAssumptionToEdgeAllocator);
      if (!assignments.isEmpty()) {
        return Optional.of(CounterexampleInfo.feasiblePrecise(path, assignments, additionalInfo));
      }
    }
    return Optional.of(CounterexampleInfo.feasibleImprecise(path, additionalInfo));
  }

  public static FluentIterable<ARGState> getNonCoveredStatesInSubgraph(ARGState pRoot) {
    return pRoot.getSubgraph().filter(s -> !s.isCovered());
  }

  private static Collection<ARGPath> allArgPathsFromState(ARGState state) {
    List<ArgPathWithEdges> waitlist = new ArrayList<>();
    waitlist.add(new ArgPathWithEdges(ImmutableList.of(state), ImmutableList.of()));
    ImmutableList.Builder<ARGPath> finished = ImmutableList.builder();
    while (!waitlist.isEmpty()) {
      ArgPathWithEdges current = waitlist.removeLast();
      ARGState last = current.getLastState();
      if (last.getParents().isEmpty()) {
        finished.add(
            new ARGPath(
                current.states().reversed(),
                current.edges().reversed(),
                current.edges().reversed()));
        continue;
      }
      for (ARGState parent : last.getParents()) {
        if (current.states().contains(parent)) {
          throw new AssertionError("Recursive ARG paths are not supported");
        }
        waitlist.add(current.copyWith(parent, parent.getEdgesToChild(last).reversed()));
      }
    }
    return finished.build();
  }

  /**
   * Collect all ARG paths from the given set of states to the root(s) of the ARG. This considers
   * all possible paths for each state and supports cases where there are multiple edges between two
   * states.
   *
   * @param states the set of target states to collect path to
   * @return A collection of all possible ARG paths from the root(s) of the ARG to the targets.
   */
  public static Collection<ARGPath> collectAllArgPaths(Iterable<@NonNull ARGState> states) {
    ImmutableList.Builder<ARGPath> builder = ImmutableList.builder();
    for (ARGState state : states) {
      builder.addAll(allArgPathsFromState(state));
    }
    return builder.build();
  }

  /** Returns all possible paths from the given state to the root of the ARG. */
  public static Set<ARGPath> getAllPaths(final ReachedSet pReachedSet, final ARGState pStart) {
    ARGState root = AbstractStates.extractStateByType(pReachedSet.getFirstState(), ARGState.class);
    List<ARGState> states = new ArrayList<>();
    ImmutableSet.Builder<ARGPath> results = ImmutableSet.builder();
    List<List<ARGState>> paths = new ArrayList<>();

    states.add(pStart);
    paths.add(states);

    // This is assuming from each node there is a way to go to the start
    // Loop until all paths reached the root
    while (!paths.isEmpty()) {
      // Expand currently considered path
      List<ARGState> curPath = paths.removeLast();
      Preconditions.checkNotNull(curPath);
      // If there is no more to expand - add this path and continue
      if (curPath.getLast() == root) {
        results.add(new ARGPath(curPath.reversed()));
        continue;
      }

      // Add all parents of currently first state on the current path
      for (ARGState parentElement : curPath.getLast().getParents()) {
        ImmutableList.Builder<ARGState> tmp =
            ImmutableList.builderWithExpectedSize(curPath.size() + 1);
        tmp.addAll(curPath);

        tmp.add(parentElement);
        paths.add(tmp.build());
      }
    }
    return results.build();
  }
}
