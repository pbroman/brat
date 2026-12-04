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
 * The core {@code "log"} ({@link RenderKinds#LOG}) {@link OutcomeRendererRule} — a single {@code
 * logfmt}-style line ({@code key="value"} pairs, space-separated, quote-escaped), meant for log
 * aggregators rather than a human reader.
 * <p>
 * A label is emitted as a leading {@code _label="…"} pair. The underscore marks it as
 * renderer-supplied metadata and keeps it out of the key space the outcomes occupy, which holds
 * authored field names — without it, an outcome named after the metadata key would produce a line
 * carrying that key twice, and a {@code logfmt} parser would keep one of the two arbitrarily.
 * <p>
 * A target with no outcomes renders as its label pair alone, or as the empty string when it has no
 * label either — never with a trailing separator.
 */
public final class LogOutcomeRendererRule implements OutcomeRendererRule {

    private static final String LABEL_KEY = "_label";

    @Override
    public Optional<String> render(String kind, RenderTarget target) {
        if (!RenderKinds.LOG.equals(kind)) {
            return Optional.empty();
        }
        var pairs = target.outcomes().entrySet().stream()
                .map(entry -> entry.getKey() + "=\"" + escape(entry.getValue().reportingString()) + "\"")
                .collect(Collectors.joining(" "));
        if (target.label() == null) {
            return Optional.of(pairs);
        }
        var labelPair = LABEL_KEY + "=\"" + escape(target.label()) + "\"";
        return Optional.of(pairs.isEmpty() ? labelPair : labelPair + " " + pairs);
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
