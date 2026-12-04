/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering.rules;

import java.util.Optional;
import java.util.stream.Collectors;

import dev.pbroman.brat.core.api.rendering.OutcomeRendererRule;
import dev.pbroman.brat.core.api.rendering.RenderKinds;
import dev.pbroman.brat.core.api.rendering.RenderTarget;

/**
 * The core {@code "console"} ({@link RenderKinds#CONSOLE}) {@link OutcomeRendererRule} — one line
 * per outcome, in field order, under the target's label where it has one.
 * <p>
 * A target with no outcomes renders as its label alone, or as the empty string when it has no label
 * either — never as a header followed by nothing.
 */
public final class ConsoleOutcomeRendererRule implements OutcomeRendererRule {

    @Override
    public Optional<String> render(String kind, RenderTarget target) {
        if (!RenderKinds.CONSOLE.equals(kind)) {
            return Optional.empty();
        }
        var lines = target.outcomes().entrySet().stream()
                .map(entry -> entry.getKey() + ": " + entry.getValue().reportingString())
                .collect(Collectors.joining(System.lineSeparator()));
        if (target.label() == null) {
            return Optional.of(lines);
        }
        var header = target.label() + ":";
        return Optional.of(lines.isEmpty() ? header : header + System.lineSeparator() + lines);
    }
}
