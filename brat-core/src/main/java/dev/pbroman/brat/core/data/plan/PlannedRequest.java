/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.result.RequestCoordinates;

import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;

/**
 * One request of a suite as a {@link RunPlan} sees it: where it is, what it is tagged with, and whether
 * the plan runs it.
 * <p>
 * Its {@code path}, {@code id}, {@code name} and {@code phase} are those of the {@link RequestCoordinates}
 * the request's result carries when it runs, so a plan joins to the results.
 *
 * @param path the request's address: the names from the root suite down, joined with {@code /}
 * @param id the author's correlation key, or {@code null}
 * @param name the request's own name, the last segment of {@code path}
 * @param phase when the request runs within its suite; never {@code null}
 * @param tags its effective tags: every enclosing suite's from the root down, then its own, each once, in
 *        that order; never {@code null}, unmodifiable. A setup or teardown request has its suites' only
 * @param skipCondition the request's own {@code skipCondition} as authored, uninterpolated, or {@code null}
 * @param selected whether the plan runs the request
 */
public record PlannedRequest(
        String path, String id, String name, Phase phase, Set<String> tags, Condition skipCondition, boolean selected) {

    /**
     * Copies {@code tags}, keeping their order; {@code null} becomes no tags.
     */
    public PlannedRequest {
        tags = tags == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(tags));
    }

    /**
     * The paths of the suites this request is in: of every suite from the root down to the one holding it.
     *
     * @return the paths, the root's first; never {@code null}, empty for a path naming no suite, unmodifiable
     */
    public List<String> suitePaths() {
        var suitePaths = new ArrayList<String>();
        for (var end = path.indexOf(PATH_DELIMITER); end >= 0; end = path.indexOf(PATH_DELIMITER, end + 1)) {
            suitePaths.add(path.substring(0, end));
        }
        return Collections.unmodifiableList(suitePaths);
    }
}
