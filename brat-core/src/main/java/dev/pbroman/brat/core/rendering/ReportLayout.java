/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;

import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;

/**
 * Lays out the lines of a report — a suite's or request's indentation, a request's line, the rows of the
 * summary — so that a run's report and a listing of what would run read line for line alike.
 */
public final class ReportLayout {

    private ReportLayout() {
        // static helpers only
    }

    /**
     * The indentation of the node at {@code path}: one {@link ReportMarkers#INDENT} for each suite above it,
     * so none for the root suite.
     *
     * @param path the path of a suite or a request, as a run builds it; must not be {@code null}
     * @return the spaces its line starts with; never {@code null}
     */
    public static String indent(String path) {
        return ReportMarkers.INDENT.repeat(
                (int) path.chars().filter(c -> c == PATH_DELIMITER.charAt(0)).count());
    }

    /**
     * What a request's line opens with: {@code marker} padded to seven characters, so the names after it
     * line up, then {@link #named}. So: {@code PASS   log in [setup]}.
     *
     * @param marker the word saying what happened to it; must not be {@code null}
     * @param name the request's name; must not be {@code null}
     * @param phase its phase; must not be {@code null}
     * @return the opening of the line, without indentation; never {@code null}
     */
    public static String requestLine(String marker, String name, Phase phase) {
        return String.format("%-7s", marker) + named(name, phase);
    }

    /**
     * A request's name as a report shows it: followed by {@code [setup]} or {@code [teardown]} for those
     * phases, alone for a main request.
     *
     * @param name the request's name; must not be {@code null}
     * @param phase its phase; must not be {@code null}
     * @return the name to show; never {@code null}
     */
    public static String named(String name, Phase phase) {
        return switch (phase) {
            case SETUP -> name + " [setup]";
            case TEARDOWN -> name + " [teardown]";
            case MAIN -> name;
        };
    }

    /**
     * What a row of the summary opens with: its label and its total, in columns.
     *
     * @param label what the row counts; must not be {@code null}
     * @param total the count
     * @return the opening of the row; never {@code null}
     */
    public static String row(String label, int total) {
        return String.format("%-11s %4d", label, total);
    }

    /**
     * The row saying what was selected: how many of the suite's requests, setup and teardown included, then
     * the selector's {@linkplain Selector#describe() description}. So:
     * {@code selected       3 of 41 requests   tag smoke}.
     *
     * @param plan the plan; must not be {@code null}
     * @return the row; never {@code null}
     */
    public static String selected(RunPlan plan) {
        return row("selected", plan.selectedCount()) + " of " + plan.requestCount() + " requests   "
                + plan.selector().describe();
    }
}
