/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Constants;

import static dev.pbroman.brat.core.util.Constants.CASE_NAME_CLOSE;
import static dev.pbroman.brat.core.util.Constants.CASE_NAME_OPEN;

/**
 * Plans a run: resolves a {@link Selector} against one suite into the {@link RunPlan} the run executes, or
 * that a dry run prints.
 */
public final class RunPlanner {

    private final Selector selector;
    private final Suite suite;

    /** Suites a path matched, by identity: two case-expanded nodes may be equal records. */
    private final Set<Suite> matchedSuites = Collections.newSetFromMap(new IdentityHashMap<>());

    /** Requests a path matched, by identity. */
    private final Set<Request> matchedRequests = Collections.newSetFromMap(new IdentityHashMap<>());

    /** The effective tags of every request a tag selects, selected or not. */
    private final Set<String> carriedTags = new LinkedHashSet<>();

    private RunPlanner(Selector selector, Suite suite) {
        this.selector = selector;
        this.suite = suite;
    }

    /**
     * Resolves a selector against one suite: which of its requests a run executes.
     * <p>
     * <strong>Matching a path.</strong> A path is split into segments at each {@code /}, the reverse of how a run
     * builds a request's path. It may begin with the root suite's name or leave it out: where the first segment is
     * that name, the path is matched from the root, and only if it then matches nothing, or where the first
     * segment is another name, from what the root suite holds, as if the name stood before it. Each segment after
     * the root's is looked up among the requests and sub-suites of every node the previous segment matched: it
     * matches the one named exactly that, or, when none is, every one named that followed by {@link
     * Constants#CASE_NAME_OPEN}, anything, and {@link Constants#CASE_NAME_CLOSE} — the cases written under that
     * name. A segment matches a whole name, never a part of one; a request has nothing beneath it; an empty
     * segment, from a leading, trailing or doubled {@code /}, matches nothing.
     * <p>
     * <strong>What is selected.</strong>
     * <ul>
     *   <li>A <strong>main request</strong> is selected when it, or a suite enclosing it, is matched by a
     *       path (or no path is given), its effective tags hold one of {@link Selector#tags} (or none is given), and
     *       they hold none of {@link Selector#excludedTags}. Its effective tags are those
     *       {@link PlannedRequest#tags} lists.</li>
     *   <li>A <strong>setup or teardown request</strong> of a suite with a main request in it or beneath it is
     *       selected <em>explicitly</em> when a path matches
     *       it, the request itself — it then runs whatever the tags. It is selected <em>with its suite</em>
     *       when a selected main request is in its suite or beneath it, or an explicitly selected setup or
     *       teardown request is in a suite beneath its suite. Nothing else selects one: a path naming its
     *       suite selects it only through that suite's main requests, and tags never do. So a setup request
     *       selected explicitly runs without the other setup and the teardown of its own suite, and with
     *       those of every suite above.</li>
     *   <li>In a suite with <strong>no main request</strong> in it or beneath it, nothing could bring the setup
     *       and teardown along. There they are selected explicitly, as above, or as main requests are: by a path
     *       matching the suite or one enclosing it, and by their effective tags. One selected so brings the
     *       setup and teardown of every suite above, as a main request does.</li>
     * </ul>
     * <p>
     * <strong>The plan</strong> holds the suite, the selector, and every request of the suite after case
     * expansion, in the order the run reaches them, each marked {@code selected} as above. A selector that
     * {@link Selector#selectsAll()} selects every request — a suite's setup and teardown even with no main request
     * beneath — and is never an error, an empty suite included.
     *
     * @param selector what to select; must not be {@code null}
     * @param suite the loaded suite; must not be {@code null}
     * @return the plan; never {@code null}
     * @throws BratException checking in this order, naming what failed:
     *         <ul>
     *           <li>a path matches nothing. For the first such path in {@link Selector#paths}' order, the message
     *               quotes its first segment that matched nothing and the path of the node above it, and lists
     *               the names of the requests and sub-suites that node holds, in the run's order — for the
     *               first such node in the run's order, when the segment before matched several. A path
     *               beginning with the root's name is reported as matched from the root, any other as matched
     *               from what the root holds;</li>
     *           <li>a tag that none of {@link RunPlan#taggableRequests} carries, the first in {@link Selector#tags}'
     *               order, quoted.
     *               An excluded tag no request carries is not an error: {@link RunPlan#unmatchedExcludedTags}
     *               lists it;</li>
     *           <li>the selector, every path and tag matching something, selects no request — saying so with
     *               {@link Selector#describe()}.</li>
     *         </ul>
     */
    public static RunPlan plan(Selector selector, Suite suite) {
        return new RunPlanner(selector, suite).plan();
    }

    private RunPlan plan() {
        for (var path : selector.paths()) {
            match(path);
        }
        var requests = new ArrayList<PlannedRequest>();
        walk(suite, SuitePathUtils.root(suite), Set.of(), false, requests);
        if (!selector.selectsAll()) {
            for (var tag : selector.tags()) {
                if (!carriedTags.contains(tag)) {
                    throw new BratException("No request carries the tag '" + tag + "'");
                }
            }
            if (requests.stream().noneMatch(PlannedRequest::selected)) {
                throw new BratException("The selection selects no request: " + selector.describe());
            }
        }
        return new RunPlan(suite, selector, requests);
    }

    // --- paths ---

    /** A node of the tree with its path: a suite, or a request when {@code request} is set. */
    private record Node(String path, Suite suite, Request request) {}

    /** What a path leads to: the nodes it ends on, or, when a segment matched nothing, the error saying so. */
    private record Match(List<Node> nodes, String problem) {

        boolean found() {
            return problem == null;
        }
    }

    /**
     * Matches one path, with or without the root's name before it, recording what it ends on.
     *
     * @param path the path
     * @throws BratException if a segment matches nothing
     */
    private void match(String path) {
        var segments = SuitePathUtils.segments(path);
        var namesRoot = segments.getFirst().equals(SuitePathUtils.root(suite));
        var match = descend(path, namesRoot ? segments.subList(1, segments.size()) : segments);
        if (namesRoot && !match.found()) {
            // A node directly in the root may share the root's name.
            var withoutRoot = descend(path, segments);
            match = withoutRoot.found() ? withoutRoot : match;
        }
        if (!match.found()) {
            throw new BratException(match.problem());
        }
        for (var node : match.nodes()) {
            if (node.request() != null) {
                matchedRequests.add(node.request());
            } else {
                matchedSuites.add(node.suite());
            }
        }
    }

    /**
     * Follows segments down from the root suite, one level each.
     *
     * @param path the path as written, for the error
     * @param segments the names beneath the root
     * @return where they lead
     */
    private Match descend(String path, List<String> segments) {
        var current = List.of(new Node(SuitePathUtils.root(suite), suite, null));
        for (var segment : segments) {
            var next = new ArrayList<Node>();
            for (var node : current) {
                next.addAll(childrenMatching(node, segment));
            }
            if (next.isEmpty()) {
                var above = current.getFirst();
                return new Match(
                        List.of(),
                        String.format(
                                "The path '%s' matches nothing: '%s' has no request or suite named '%s'. It holds: %s",
                                path, above.path(), segment, holdings(above)));
            }
            current = next;
        }
        return new Match(current, null);
    }

    /**
     * The children of {@code node} a segment matches: the one named exactly that, else every one named
     * after it as a case is. A request has no children.
     */
    private static List<Node> childrenMatching(Node node, String segment) {
        var children = children(node);
        var exact =
                children.stream().filter(child -> nameOf(child).equals(segment)).toList();
        if (!exact.isEmpty() || segment.isEmpty()) {
            return exact;
        }
        var prefix = segment + CASE_NAME_OPEN;
        return children.stream()
                .filter(child ->
                        nameOf(child).startsWith(prefix) && nameOf(child).endsWith(CASE_NAME_CLOSE))
                .toList();
    }

    /** The requests and sub-suites of a suite node, in the run's order; none for a request. */
    private static List<Node> children(Node node) {
        if (node.request() != null) {
            return List.of();
        }
        var children = new ArrayList<Node>();
        addRequests(node, Phase.SETUP, children);
        addRequests(node, Phase.MAIN, children);
        for (var subSuite : node.suite().subSuites()) {
            children.add(new Node(SuitePathUtils.child(node.path(), subSuite.name()), subSuite, null));
        }
        addRequests(node, Phase.TEARDOWN, children);
        return children;
    }

    private static void addRequests(Node node, Phase phase, List<Node> children) {
        for (var request : node.suite().requests()) {
            if (request.phase() == phase) {
                children.add(new Node(SuitePathUtils.child(node.path(), request.name()), node.suite(), request));
            }
        }
    }

    private static String nameOf(Node node) {
        return node.request() != null ? node.request().name() : node.suite().name();
    }

    private static String holdings(Node node) {
        var names = children(node).stream().map(RunPlanner::nameOf).toList();
        return names.isEmpty() ? "nothing" : String.join(", ", names);
    }

    // --- the walk ---

    /**
     * Plans one suite and everything beneath it, appending its requests in the run's order.
     *
     * @param current the suite
     * @param path its path
     * @param inherited the effective tags of the suite above
     * @param matchedAbove whether a path matched a suite enclosing it
     * @param out the planned requests, appended to
     * @return whether anything here makes the setup and teardown of the suite above run: a selected main
     *         request in or beneath this suite, or a setup or teardown request selected explicitly or as one of
     *         a suite with no main request
     */
    private boolean walk(
            Suite current, String path, Set<String> inherited, boolean matchedAbove, List<PlannedRequest> out) {
        var tags = new LinkedHashSet<>(inherited);
        tags.addAll(current.tags());
        var matched = matchedAbove || matchedSuites.contains(current);

        var mains = new ArrayList<PlannedRequest>();
        var triggered = false;
        for (var request : current.requests()) {
            if (request.phase() == Phase.MAIN) {
                var effective = new LinkedHashSet<>(tags);
                effective.addAll(request.tags());
                carriedTags.addAll(effective);
                var selected = selects(matched || matchedRequests.contains(request), effective);
                triggered |= selected;
                mains.add(planned(path, request, effective, selected));
            }
        }
        var beneath = new ArrayList<PlannedRequest>();
        for (var subSuite : current.subSuites()) {
            triggered |= walk(subSuite, SuitePathUtils.child(path, subSuite.name()), tags, matched, beneath);
        }

        // With no main request to come along with, setup and teardown are selected as one would be.
        var standalone = mains.isEmpty() && beneath.stream().noneMatch(request -> request.phase() == Phase.MAIN);
        var explicit = false;
        var setups = new ArrayList<PlannedRequest>();
        var teardowns = new ArrayList<PlannedRequest>();
        for (var request : current.requests()) {
            if (request.phase() == Phase.MAIN) {
                continue;
            }
            var named = matchedRequests.contains(request);
            explicit |= named;
            if (standalone) {
                carriedTags.addAll(tags);
                triggered |= selects(matched, tags);
            }
            var selected = selector.selectsAll() || triggered || named;
            (request.phase() == Phase.SETUP ? setups : teardowns).add(planned(path, request, tags, selected));
        }

        out.addAll(setups);
        out.addAll(mains);
        out.addAll(beneath);
        out.addAll(teardowns);
        return triggered || explicit;
    }

    private boolean selects(boolean matched, Set<String> effective) {
        var byPath = selector.paths().isEmpty() || matched;
        var byTag = selector.tags().isEmpty() || selector.tags().stream().anyMatch(effective::contains);
        var excluded = selector.excludedTags().stream().anyMatch(effective::contains);
        return byPath && byTag && !excluded;
    }

    private static PlannedRequest planned(String suitePath, Request request, Set<String> tags, boolean selected) {
        return new PlannedRequest(
                SuitePathUtils.child(suitePath, request.name()),
                request.id(),
                request.name(),
                request.phase(),
                tags,
                request.skipCondition(),
                selected);
    }
}
