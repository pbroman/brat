/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.util.Optional;

/**
 * Reads text that has to be {@code true} or {@code false}.
 */
public final class BooleanText {

    private BooleanText() {
        // static helpers only
    }

    /**
     * Reads {@code true} or {@code false}, in any case. Nothing else counts: not {@code yes}, {@code on} or
     * {@code 1}, and not a boolean with whitespace around it.
     *
     * @param text the text, or {@code null}
     * @return the boolean, or empty if {@code text} is anything else, {@code null} included; never {@code null}
     */
    public static Optional<Boolean> parse(String text) {
        if ("true".equalsIgnoreCase(text)) {
            return Optional.of(true);
        }
        return "false".equalsIgnoreCase(text) ? Optional.of(false) : Optional.empty();
    }
}
