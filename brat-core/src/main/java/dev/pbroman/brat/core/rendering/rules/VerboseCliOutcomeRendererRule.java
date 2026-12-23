/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.api.rendering.OutcomeRendererRule;
import dev.pbroman.brat.core.api.rendering.RenderKinds;
import dev.pbroman.brat.core.api.rendering.RenderTarget;
import dev.pbroman.brat.core.rendering.ReportMarkers;

/**
 * The core {@code "verbose-cli"} ({@link RenderKinds#VERBOSE_CLI}) {@link OutcomeRendererRule} —
 * outcomes grouped into sections by the prefix before the first {@code "."} in each key (e.g.
 * {@code "header."}, {@code "auth."}), ungrouped fields printed first, under the target's label
 * where it has one.
 * <p>
 * A target with no outcomes renders as its label alone, or as the empty string when it has no label
 * either — never as a header followed by nothing.
 */
public final class VerboseCliOutcomeRendererRule implements OutcomeRendererRule {

    @Override
    public Optional<String> render(String kind, RenderTarget target) {
        if (!RenderKinds.VERBOSE_CLI.equals(kind)) {
            return Optional.empty();
        }

        var grouped = new LinkedHashMap<String, List<Map.Entry<String, InterpolationOutcome>>>();
        for (var entry : target.outcomes().entrySet()) {
            var dot = entry.getKey().indexOf('.');
            var group = dot < 0 ? "" : entry.getKey().substring(0, dot);
            grouped.computeIfAbsent(group, g -> new ArrayList<>()).add(entry);
        }

        var sections = new ArrayList<String>();
        if (target.label() != null) {
            sections.add(target.label() + ":");
        }
        for (var groupEntry : grouped.entrySet()) {
            var group = groupEntry.getKey();
            var lines = groupEntry.getValue().stream()
                    .map(entry -> ReportMarkers.INDENT + fieldName(group, entry.getKey()) + ": "
                            + entry.getValue().reportingString())
                    .collect(Collectors.joining(System.lineSeparator()));
            sections.add(group.isEmpty() ? lines : capitalize(group) + ":" + System.lineSeparator() + lines);
        }
        return Optional.of(String.join(System.lineSeparator(), sections));
    }

    private String fieldName(String group, String key) {
        return group.isEmpty() ? key : key.substring(group.length() + 1);
    }

    private String capitalize(String value) {
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }
}
