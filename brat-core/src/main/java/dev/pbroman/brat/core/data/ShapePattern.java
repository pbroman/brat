/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

/**
 * A pattern an author wrote in an expected shape, in the place of a value they cannot know: the YAML tag, and
 * what was written after it.
 * <p>
 * It stands where the value it describes would, and what it holds may hold further patterns. A walk over a
 * structured operand therefore treats it as transparent: a pattern and its content share one path, so in
 * {@code items: !each [{sku: !is string}]} the inner pattern is at {@code items[0].sku}.
 * <p>
 * The content is kept as written: which contents each kind takes is checked when a suite loads.
 *
 * @param kind which pattern it is; never {@code null}
 * @param content what was written after the tag — a mapping, a list, a value or a pattern inside them — or
 *        {@code null} for nothing
 */
public record ShapePattern(Kind kind, Object content) {

    /** The func whose {@code b} may hold patterns. */
    public static final String MATCHES_SHAPE = "matchesShape";

    /** The kinds of pattern, each with the tag it is written with. */
    public enum Kind {
        /** The value passes a condition func, or every one of a list of them. */
        IS("!is"),
        /** The value may be anything, {@code null} included. */
        ANY("!any"),
        /** The value is a list, and each of its elements matches the one entry given. */
        EACH("!each"),
        /** The value matches at least one of the entries given. */
        ONE_OF("!oneOf");

        private final String tag;

        Kind(String tag) {
            this.tag = tag;
        }

        /**
         * The YAML tag this kind is written with.
         *
         * @return the tag, its {@code !} included
         */
        public String tag() {
            return tag;
        }
    }

    /**
     * This pattern with other content, as a walk that rebuilds a tree needs it.
     *
     * @param newContent what the new pattern holds, or {@code null} for nothing
     * @return a new pattern of the same kind; this one is unchanged
     */
    public ShapePattern withContent(Object newContent) {
        return new ShapePattern(kind, newContent);
    }

    /**
     * Renders the pattern as its tag, then its content where it has any.
     *
     * @return {@code !is number}, {@code !any}
     */
    @Override
    public String toString() {
        return content == null ? kind.tag() : kind.tag() + " " + content;
    }
}
