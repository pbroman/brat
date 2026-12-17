/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Static helpers for writing text taken from a spec into a YAML document without changing what it
 * means.
 */
final class YamlText {

    private static final Pattern PLAIN = Pattern.compile("[A-Za-z][A-Za-z0-9 ._~/:@?=&%+,()-]*");

    private static final Set<String> RESERVED_WORDS =
            Set.of("true", "false", "yes", "no", "on", "off", "y", "n", "null");

    private YamlText() {
        // static helpers only
    }

    /**
     * Writes {@code value} as a YAML scalar that reads back as exactly that text, usable both as a value
     * and as a mapping key in block style.
     * <p>
     * It is written plain — as it is — when YAML would read it as that same text anyway: it starts with
     * an ASCII letter; holds only ASCII letters, digits, spaces and {@code ._~/:@?=&%+,()-}; does not end
     * with a space or a {@code :}; holds no {@code ": "} and no {@code " #"}; and is not, in any case,
     * {@code true}, {@code false}, {@code yes}, {@code no}, {@code on}, {@code off}, {@code y},
     * {@code n} or {@code null}. So {@code OPEN} and {@code http://localhost:8080} stay as they are.
     * <p>
     * Everything else is double-quoted, with {@code \} and {@code "} escaped and every character below
     * U+0020, U+007F, U+0085, U+2028 and U+2029 written as a YAML escape such as {@code \n} or
     * {@code \t} — so {@code 4711},
     * {@code yes}, {@code a: b}, {@code ${env.x}} and the empty text are all quoted.
     *
     * @param value the text; must not be {@code null}
     * @return the scalar, on one line
     */
    static String scalar(String value) {
        if (isPlain(value)) {
            return value;
        }
        var quoted = new StringBuilder(value.length() + 2).append('"');
        for (var i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\t' -> quoted.append("\\t");
                case '\r' -> quoted.append("\\r");
                case '\u0085' -> quoted.append("\\N");
                case '\u2028', '\u2029' -> quoted.append(String.format("\\u%04X", (int) c));
                default -> {
                    if (c < ' ' || c == '\u007f') {
                        quoted.append(String.format("\\x%02X", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }

    private static boolean isPlain(String value) {
        return PLAIN.matcher(value).matches()
                && !value.endsWith(" ")
                && !value.endsWith(":")
                && !value.contains(": ")
                && !value.contains(" #")
                && !RESERVED_WORDS.contains(value.toLowerCase(Locale.ROOT));
    }

    /**
     * Makes {@code text} safe to write after a {@code #} on one line: every character below U+0020, and
     * U+0085, U+2028 and U+2029, becomes a space.
     *
     * @param text the text; must not be {@code null}
     * @return the text, on one line
     */
    static String commentText(String text) {
        var result = new StringBuilder(text.length());
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            result.append(c < ' ' || c == '\u0085' || c == '\u2028' || c == '\u2029' ? ' ' : c);
        }
        return result.toString();
    }

    /**
     * Writes the JSON {@code value} as the YAML block-style entry {@code key: value}, so that YAML reads it back
     * as the same JSON.
     * <ul>
     *   <li><strong>A scalar</strong> is one line, {@code <indent><key>: <value>}: a string as {@link #scalar}
     *       writes it; a number as JSON writes it ({@code 2}, {@code 9.9}); {@code true}, {@code false},
     *       {@code null}.</li>
     *   <li><strong>An empty object or array</strong> is one line too: {@code <key>: {}}, {@code <key>: []}.</li>
     *   <li><strong>An object</strong> is {@code <key>:}, then each member, in order, as an entry indented
     *       two spaces more.</li>
     *   <li><strong>An array</strong> is {@code <key>:}, then each element on a {@code - } line indented two
     *       spaces more: a scalar or an empty container after the dash ({@code - book}, {@code - {}}); an
     *       object with its first member after the dash and the others below it, aligned with that one
     *       ({@code - a: 1}, then {@code   b: 2}); an array with its first element after the dash
     *       ({@code - - 1}), the same way.</li>
     * </ul>
     * The key, and every member's key, is written as {@link #scalar} writes it.
     *
     * @param key the entry's key; must not be {@code null}
     * @param value the JSON value; must not be {@code null}
     * @param indent what each of the entry's own lines begins with, spaces only; must not be {@code null}
     * @return the lines, without line breaks; never {@code null}
     */
    static List<String> block(String key, JsonNode value, String indent) {
        var lines = new ArrayList<String>();
        entry(lines, indent, indent, scalar(key), value);
        return List.copyOf(lines);
    }

    /**
     * Adds the entry {@code key: value}: its first line begins with {@code first}, and a container's members
     * or elements are indented two spaces past {@code indent}.
     */
    private static void entry(List<String> lines, String first, String indent, String key, JsonNode value) {
        var inline = inline(value);
        if (inline != null) {
            lines.add(first + key + ": " + inline);
            return;
        }
        lines.add(first + key + ":");
        var inner = indent + "  ";
        if (value.isObject()) {
            for (var member : value.properties()) {
                entry(lines, inner, inner, scalar(member.getKey()), member.getValue());
            }
        } else {
            for (var element : value) {
                item(lines, inner + "- ", inner + "  ", element);
            }
        }
    }

    /**
     * Adds one list element: its first line begins with {@code first}, which ends in its dash, and the lines
     * after it with {@code indent}, aligned with what follows the dash.
     */
    private static void item(List<String> lines, String first, String indent, JsonNode element) {
        var inline = inline(element);
        if (inline != null) {
            lines.add(first + inline);
            return;
        }
        var prefix = first;
        if (element.isObject()) {
            for (var member : element.properties()) {
                entry(lines, prefix, indent, scalar(member.getKey()), member.getValue());
                prefix = indent;
            }
        } else {
            for (var nested : element) {
                item(lines, prefix + "- ", indent + "  ", nested);
                prefix = indent;
            }
        }
    }

    /** A value written on one line: a scalar or an empty container, or {@code null} for any other. */
    private static String inline(JsonNode value) {
        if (value.isObject()) {
            return value.isEmpty() ? "{}" : null;
        }
        if (value.isArray()) {
            return value.isEmpty() ? "[]" : null;
        }
        if (value.isString()) {
            return scalar(value.asString());
        }
        return value.toString();
    }
}
