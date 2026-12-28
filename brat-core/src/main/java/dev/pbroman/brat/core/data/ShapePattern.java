/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import org.apache.commons.lang3.Strings;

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

    /** The key of the func's name, where an {@code !is} holds a mapping. */
    public static final String FUNC_KEY = "func";

    /** The key of the func's arguments, where an {@code !is} holds a mapping. */
    public static final String ARGS_KEY = "args";

    /** What ends the key of a field that a shape allows to be missing: {@code nickname?}. */
    public static final String OPTIONAL_SUFFIX = "?";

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
     * The field a key in a shape stands for.
     *
     * @param key the key as written; must not be {@code null}
     * @return the key without its {@value #OPTIONAL_SUFFIX} at the end, or {@code key} itself where it has none
     */
    public static String fieldOf(String key) {
        return Strings.CS.removeEnd(key, OPTIONAL_SUFFIX);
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
