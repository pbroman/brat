/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.util.regex.Pattern;

import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Builds JSONPath expressions step by step, for saying where in a value something is.
 */
public final class JsonPathUtils {

    /** The path of the value itself. */
    public static final String ROOT = "$";

    /** A key that needs no brackets. */
    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9_-]+");

    private JsonPathUtils() {
        // static helpers only
    }

    /**
     * The path of a field.
     * <p>
     * A key of ASCII letters, digits, {@code _} and {@code -} only is written with a dot: {@code $.address}.
     * Any other key, the empty one included, is written in brackets, with {@code \} and {@code '} escaped by a
     * backslash: {@code $['first name']}, {@code $['it\'s']}. A control character or line separator is escaped too,
     * as {@code \n}, {@code \r}, {@code \t} or its four-digit hexadecimal code, so a path is always one line.
     *
     * @param parent the path of the object holding the field; must not be {@code null}
     * @param key the field's name; must not be {@code null}
     * @return the field's path
     * @throws BratException if {@code parent} or {@code key} is {@code null}
     */
    public static String field(String parent, String key) {
        nonNull(parent, "The path of the object holding a field must not be null");
        nonNull(key, "The name of a field must not be null");
        if (PLAIN_KEY.matcher(key).matches()) {
            return parent + "." + key;
        }
        var path = new StringBuilder(parent).append("['");
        for (var c : key.toCharArray()) {
            path.append(escaped(c));
        }
        return path.append("']").toString();
    }

    private static String escaped(char c) {
        return switch (c) {
            case '\\' -> "\\\\";
            case '\'' -> "\\'";
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            default -> breaksALine(c) ? String.format("\\u%04x", (int) c) : String.valueOf(c);
        };
    }

    /** Whether a character is a control character or one of the two line separators outside them. */
    private static boolean breaksALine(char c) {
        return Character.isISOControl(c)
                || Character.getType(c) == Character.LINE_SEPARATOR
                || Character.getType(c) == Character.PARAGRAPH_SEPARATOR;
    }

    /**
     * The path of an element: {@code $.items[0]}.
     *
     * @param parent the path of the array holding the element; must not be {@code null}
     * @param index the element's index, from 0
     * @return the element's path
     * @throws BratException if {@code parent} is {@code null}
     */
    public static String element(String parent, int index) {
        nonNull(parent, "The path of the array holding an element must not be null");
        return parent + "[" + index + "]";
    }
}
