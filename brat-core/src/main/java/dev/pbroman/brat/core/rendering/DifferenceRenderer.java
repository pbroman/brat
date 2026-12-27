/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Renders what differed in a failed assertion, as lines of text with every secret masked.
 */
public final class DifferenceRenderer {

    /** The most differences shown; the rest are only counted. */
    public static final int MAX_DIFFERENCES = 20;

    /** The most characters shown of one value. */
    public static final int MAX_VALUE_LENGTH = 200;

    private DifferenceRenderer() {
        // static helpers only
    }

    /**
     * Returns one line per difference, in the order given:
     * <ul>
     *   <li>{@code $.age: expected 30, was 31} for a {@link Difference.NotEqual};</li>
     *   <li>{@code $.iban: expected a valid checksum, was "DE00"} for a {@link Difference.NotMet};</li>
     *   <li>{@code $.address.zip: missing} for a {@link Difference.Missing};</li>
     *   <li>{@code $.passwordHash: not expected} for a {@link Difference.Unexpected}.</li>
     * </ul>
     * After the first {@link #MAX_DIFFERENCES}, a last line says how many more there are:
     * {@code … and 312 more}.
     * <p>
     * <strong>A value is written as compact JSON</strong>, so text is quoted and {@code 30} differs from
     * {@code "30"}; one that JSON cannot write is shown as its text. Of a value longer than
     * {@link #MAX_VALUE_LENGTH} characters the first {@link #MAX_VALUE_LENGTH} are shown, one fewer where the
     * last would be half a surrogate pair, followed by {@code …}.
     * <p>
     * <strong>Everything shown is masked</strong> — values, paths and expectations. A value is masked before it
     * is cut, so a cut never exposes part of a secret, and as it is before JSON escapes it, so a secret holding
     * a quote or a line break is still found.
     *
     * @param differences the differences; must not be {@code null}
     * @param mask the run's mask; must not be {@code null}
     * @param showSecrets whether values the mask only guessed are left in, as for
     *        {@link ValueMask#mask(String, boolean)}
     * @return the lines, without indentation; empty for no differences; never {@code null}
     * @throws BratException if {@code differences} or {@code mask} is {@code null}
     */
    public static List<String> lines(List<Difference> differences, ValueMask mask, boolean showSecrets) {
        nonNull(differences, "The differences to render must not be null");
        nonNull(mask, "The mask must not be null");
        var lines = new ArrayList<String>();
        for (var difference : differences.subList(0, Math.min(MAX_DIFFERENCES, differences.size()))) {
            lines.add(mask.mask(difference.path(), showSecrets) + ": " + problem(difference, mask, showSecrets));
        }
        var hidden = differences.size() - MAX_DIFFERENCES;
        if (hidden > 0) {
            lines.add("… and " + hidden + " more");
        }
        return List.copyOf(lines);
    }

    private static String problem(Difference difference, ValueMask mask, boolean showSecrets) {
        return switch (difference) {
            case Difference.NotEqual(String path, Object expected, Object actual) ->
                "expected " + shown(expected, mask, showSecrets) + ", was " + shown(actual, mask, showSecrets);
            case Difference.NotMet(String path, String expectation, Object actual) ->
                "expected " + mask.mask(expectation, showSecrets) + ", was " + shown(actual, mask, showSecrets);
            case Difference.Missing missing -> "missing";
            case Difference.Unexpected unexpected -> "not expected";
        };
    }

    /** One value as {@link #lines} documents it: masked, written as JSON, then cut. */
    private static String shown(Object value, ValueMask mask, boolean showSecrets) {
        String text;
        try {
            text = JacksonUtils.toJson(masked(value, mask, showSecrets), false);
        } catch (BratException e) {
            // Not a JSON value, such as an object a plugin's func put there.
            text = String.valueOf(value);
        }
        // Again on the whole text: a secret may be a number, or the text of a value that is not JSON.
        text = mask.mask(text, showSecrets);
        var kept = ReportText.cut(text, MAX_VALUE_LENGTH);
        return kept.length() < text.length() ? kept + "…" : text;
    }

    /** The value with every text in it masked, keys included. */
    private static Object masked(Object value, ValueMask mask, boolean showSecrets) {
        return switch (value) {
            case String text -> mask.mask(text, showSecrets);
            case Map<?, ?> map -> {
                var masked = new LinkedHashMap<Object, Object>();
                for (var entry : map.entrySet()) {
                    masked.put(masked(entry.getKey(), mask, showSecrets), masked(entry.getValue(), mask, showSecrets));
                }
                yield masked;
            }
            case List<?> list -> {
                var masked = new ArrayList<>();
                for (var element : list) {
                    masked.add(masked(element, mask, showSecrets));
                }
                yield masked;
            }
            case null, default -> value;
        };
    }
}
