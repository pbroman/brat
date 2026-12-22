/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.plan;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.TestSuite;

/**
 * What a {@link Selector} selects in one suite: every request of the suite, each marked with whether it
 * runs. It is what a run executes and what a dry run prints, made by planning the selector against the
 * suite.
 *
 * @param suite the suite it was planned from; never {@code null}
 * @param selector the selector it was planned with; never {@code null}
 * @param requests every request of the suite, in the order a run reaches them — in each suite its setup
 *        requests, its main requests, its sub-suites, its teardown requests — each {@code selected} when the
 *        run executes it; never {@code null}, unmodifiable
 */
public record RunPlan(TestSuite suite, Selector selector, List<PlannedRequest> requests) {

    /**
     * Copies {@code requests}, keeping their order; {@code null} becomes no requests.
     */
    public RunPlan {
        requests = requests == null ? List.of() : List.copyOf(requests);
    }

    /**
     * The number of main requests the plan runs — what "3 of 41" counts first.
     *
     * @return the selected requests whose phase is {@link Phase#MAIN}
     */
    public int selectedCount() {
        return (int) requests.stream()
                .filter(request -> request.phase() == Phase.MAIN && request.selected())
                .count();
    }

    /**
     * The number of main requests in the suite, selected or not — what "3 of 41" counts second.
     *
     * @return the requests whose phase is {@link Phase#MAIN}
     */
    public int requestCount() {
        return (int) requests.stream()
                .filter(request -> request.phase() == Phase.MAIN)
                .count();
    }

    /**
     * The tags the selector excludes that no main request of the suite carries, for a front end to warn
     * about: such an exclusion excludes nothing, which is legal but often a misspelling.
     *
     * @return those tags, in the selector's order; empty when there are none; unmodifiable
     */
    public Set<String> unmatchedExcludedTags() {
        var unmatched = new LinkedHashSet<>(selector.excludedTags());
        for (var request : requests) {
            if (request.phase() == Phase.MAIN) {
                unmatched.removeAll(request.tags());
            }
        }
        return Collections.unmodifiableSet(unmatched);
    }
}
