/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;

import static dev.pbroman.brat.core.runner.SuitePathUtils.requestsByPath;
import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;

/**
 * What a {@link RunPlan} runs, looked up by path: which requests, which suites hold one, and which vars
 * those requests capture.
 * <p>
 * Everything that goes through a suite's tree while executing a plan asks here, so all of it agrees on
 * what is selected. Paths are the ones {@link SuitePathUtils} builds, and are taken to be unique within the
 * suite, as they are in a loaded one.
 */
final class SelectedNodes {

    private final RunPlan plan;
    private final Set<String> selectedRequestPaths;
    private final Set<String> selectedSuitePaths;
    private final Set<String> capturedVars;

    private SelectedNodes(RunPlan plan) {
        this.plan = plan;
        this.selectedRequestPaths = plan.requests().stream()
                .filter(PlannedRequest::selected)
                .map(PlannedRequest::path)
                .collect(Collectors.toSet());
        this.selectedSuitePaths = initSuitePaths(selectedRequestPaths);
        this.capturedVars = initCapturedVars(plan, selectedRequestPaths);
    }

    private static Set<String> initSuitePaths(Set<String> selectedRequestPaths) {
        var paths = new HashSet<String>();
        for (var path : selectedRequestPaths) {
            for (var end = path.lastIndexOf(PATH_DELIMITER); end > 0; end = path.lastIndexOf(PATH_DELIMITER, end - 1)) {
                paths.add(path.substring(0, end));
            }
        }
        return Set.copyOf(paths);
    }

    private static Set<String> initCapturedVars(RunPlan plan, Set<String> selectedRequestPaths) {
        var vars = new HashSet<String>();
        var requests = requestsByPath(plan.suite());
        for (String requestPath : selectedRequestPaths) {
            var actions = requests.get(requestPath).responseActions();
            if (actions != null) {
                vars.addAll(actions.getSetVars().keySet());
            }
        }
        return Set.copyOf(vars);
    }

    /**
     * The lookup for one plan.
     *
     * @param plan the plan; must not be {@code null}
     * @return its lookup
     */
    static SelectedNodes of(RunPlan plan) {
        return new SelectedNodes(plan);
    }

    /**
     * Whether the plan runs a request.
     *
     * @param requestPath the request's path
     * @return {@code true} for every path when the plan's selector {@link Selector#selectsAll() selects
     *         all}; otherwise whether the plan holds a request of that path that is
     *         {@link PlannedRequest#selected() selected}, so {@code false} for a path it does not hold
     */
    boolean runs(String requestPath) {
        if (plan.selector().selectsAll()) {
            return true;
        }
        return selectedRequestPaths.contains(requestPath);
    }

    /**
     * Whether a suite is active. It is when the plan runs a request of any phase in it or beneath it, at any
     * depth. When the plan's selector {@link Selector#selectsAll() selects all}, every suite is active, even
     * one holding no request.
     * <p>
     * Whole names are compared: a request in {@code s/ab} does not make {@code s/a} active.
     *
     * @param suitePath the suite's path
     * @return {@code true} if the suite is active
     */
    boolean isActive(String suitePath) {
        if (plan.selector().selectsAll()) {
            return true;
        }
        return selectedSuitePaths.contains(suitePath);
    }

    /**
     * Whether a request the plan runs captures a var, that is, declares it in its response actions'
     * {@code setVars}.
     *
     * @param name the var's name
     * @return {@code true} if at least one selected request does, anywhere in the suite
     */
    boolean captures(String name) {
        return capturedVars.contains(name);
    }
}
