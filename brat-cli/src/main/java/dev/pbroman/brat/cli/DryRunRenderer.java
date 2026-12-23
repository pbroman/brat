/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.rendering.ReportLayout;
import dev.pbroman.brat.core.rendering.ReportMarkers;

import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;

/**
 * Renders a plan as {@code --dry-run} prints it, as lines of text: what would run, with nothing run.
 */
final class DryRunRenderer {

    /** The spaces between the longest request and the tags. */
    private static final int TAG_GAP = 4;

    private DryRunRenderer() {
        // static helpers only
    }

    /**
     * Lists what {@code plan} runs in the layout of the run's report.
     *
     * <pre>
     * order api
     *   RUN    log in [setup]
     *   happy path
     *     RUN    create an order    smoke, wip
     *     RUN    read it back       smoke   (skip if ${vars.legacy} isTrue)
     *   RUN    delete the orders [teardown]
     * -----
     * selected       4 of 6 requests   tag smoke
     * DRY RUN
     * </pre>
     *
     * <strong>One line per {@linkplain PlannedRequest#selected() selected} request</strong>, in the plan's
     * order: {@link ReportLayout#indent}, then {@link ReportLayout#requestLine} with {@link
     * ReportMarkers#RUN}. Then, for one of {@link RunPlan#taggableRequests} with tags, its tags in the
     * plan's order, separated by {@code ", "}. They start in one column across the whole listing: four
     * spaces after the end of the longest {@link ReportLayout#requestLine}, indentation included, of any
     * selected request. Any other request shows no tags, since tags do not select it. Then, for a request
     * with a {@code skipCondition}, three spaces and {@code (skip if …)} holding the condition as
     * authored, as {@link Condition#toString()} gives it. No line ends in a space.
     * <p>
     * <strong>A line with its name for each suite</strong> holding a selected request, in it or beneath it,
     * indented by {@link ReportLayout#indent}: once, before the first line of anything in it. Other suites
     * are not listed.
     * <p>
     * <strong>The end</strong>, whatever was selected: {@link ReportMarkers#SUMMARY_RULE}, the row of
     * {@link ReportLayout#selected} — for a plan of the whole suite too — and {@link ReportMarkers#DRY_RUN}.
     *
     * @param plan the plan; must not be {@code null}
     * @return the lines; never {@code null}
     */
    static List<String> tree(RunPlan plan) {
        var selected = plan.selectedRequests();
        var tagColumn = TAG_GAP
                + selected.stream()
                        .mapToInt(request -> opening(request).length())
                        .max()
                        .orElse(0);
        var taggable = new HashSet<>(plan.taggableRequests());
        var lines = new ArrayList<String>();
        var listedSuites = new HashSet<String>();
        for (var request : selected) {
            for (var suitePath : request.suitePaths()) {
                if (listedSuites.add(suitePath)) {
                    lines.add(ReportLayout.indent(suitePath) + lastSegment(suitePath));
                }
            }
            lines.add(line(request, taggable.contains(request), tagColumn));
        }
        lines.add(ReportMarkers.SUMMARY_RULE);
        lines.add(ReportLayout.selected(plan));
        lines.add(ReportMarkers.DRY_RUN);
        return lines;
    }

    /**
     * Lists the path of every {@linkplain PlannedRequest#selected() selected} request of {@code plan}, of any
     * phase, in the plan's order, and nothing else.
     * <p>
     * Each line is a path {@code --select} takes, naming that request alone; selecting by all of them
     * together selects what {@code plan} does.
     *
     * @param plan the plan; must not be {@code null}
     * @return the paths; never {@code null}, empty for a plan that runs nothing
     */
    static List<String> paths(RunPlan plan) {
        return plan.selectedRequests().stream().map(PlannedRequest::path).toList();
    }

    /** One request's line, its tags starting at {@code tagColumn} if {@code taggable}. */
    private static String line(PlannedRequest request, boolean taggable, int tagColumn) {
        var line = new StringBuilder(opening(request));
        if (taggable && !request.tags().isEmpty()) {
            line.append(" ".repeat(tagColumn - line.length())).append(String.join(", ", request.tags()));
        }
        if (request.skipCondition() != null) {
            line.append("   (skip if ").append(request.skipCondition()).append(')');
        }
        return line.toString();
    }

    /** What a request's line starts with, up to its name and phase. */
    private static String opening(PlannedRequest request) {
        return ReportLayout.indent(request.path())
                + ReportLayout.requestLine(ReportMarkers.RUN, request.name(), request.phase());
    }

    private static String lastSegment(String path) {
        return path.substring(path.lastIndexOf(PATH_DELIMITER) + 1);
    }
}
