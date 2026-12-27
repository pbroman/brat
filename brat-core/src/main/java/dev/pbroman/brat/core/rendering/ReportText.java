/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

import java.util.Locale;

import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Prepares one value for a report: masks it, then cuts it to a readable length.
 * <p>
 * Every value a report prints from a run's data — an outcome, a header, a body, a message — goes
 * through {@link #shown}, so masking and the length limit apply alike wherever it appears.
 */
public final class ReportText {

    /** The most characters of one value a report prints. */
    public static final int MAX_LENGTH = 4096;

    private ReportText() {
        // static helpers only
    }

    /**
     * Returns {@code text} masked by {@code mask}, then cut to {@link #MAX_LENGTH} characters.
     * <p>
     * Masking comes first, so a cut never exposes part of a masked value. Text of at most
     * {@link #MAX_LENGTH} characters after masking is returned whole. Longer text keeps its first
     * {@link #MAX_LENGTH} characters — one fewer where the last would be the first half of a surrogate
     * pair, so no character is split — followed by a line separator and {@code … N more characters},
     * where {@code N} is how many were cut.
     *
     * @param text the value to show; must not be {@code null}
     * @param mask the run's mask; must not be {@code null}
     * @param showSecrets whether values the mask only guessed are left in, as for
     *        {@link ValueMask#mask(String, boolean)}
     * @return the text to print; never {@code null}
     * @throws BratException if {@code text} or {@code mask} is {@code null}
     */
    public static String shown(String text, ValueMask mask, boolean showSecrets) {
        nonNull(text, "The text to show must not be null");
        nonNull(mask, "The mask must not be null");
        var masked = mask.mask(text, showSecrets);
        if (masked.length() <= MAX_LENGTH) {
            return masked;
        }
        var kept = cut(masked, MAX_LENGTH);
        return kept + System.lineSeparator() + "… " + (masked.length() - kept.length()) + " more characters";
    }

    /**
     * Returns {@code ms} as a report prints a duration: {@code 12 ms} below a second, else seconds to one
     * decimal, {@code 1.5 s}, whatever the locale.
     *
     * @param ms the duration in milliseconds
     * @return the duration as text; never {@code null}
     */
    public static String duration(long ms) {
        return ms < 1000 ? ms + " ms" : String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
    }

    /**
     * Returns the first {@code maxLength} characters of a text, or one fewer where the last would be half a
     * surrogate pair.
     *
     * @param text the text; must not be {@code null}
     * @param maxLength the most characters to keep, at least 1
     * @return the start of {@code text}, or all of it if it is not longer; never {@code null}
     */
    static String cut(String text, int maxLength) {
        if (text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(maxLength - 1)) ? maxLength - 1 : maxLength);
    }
}
