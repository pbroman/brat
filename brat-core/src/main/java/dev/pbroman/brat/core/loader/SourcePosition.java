/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayList;
import java.util.List;

/**
 * Where something sits in the document an author wrote, and — for a value the loader carried to another
 * place — the chain of places it was carried to.
 *
 * @param line the 1-based line
 * @param column the 1-based column
 * @param via how the value got from where it was written to where it is, innermost first; empty for a
 *        value that sits where it was written. Never {@code null}; copied
 */
record SourcePosition(int line, int column, List<Via> via) {

    /**
     * One step of a value's way from where it was written to where it is used.
     *
     * @param relation how the value got there, as a message words it — {@code inherited by the request}
     * @param position where that is
     */
    record Via(String relation, SourcePosition position) {

        /**
         * Renders the step as {@code <relation> at <position>}.
         *
         * @return the rendered step
         */
        @Override
        public String toString() {
            return relation + " at " + position;
        }
    }

    /**
     * Copies the chain.
     *
     * @param line the 1-based line
     * @param column the 1-based column
     * @param via the chain, innermost first; must not be {@code null}
     */
    SourcePosition {
        via = List.copyOf(via);
    }

    /**
     * Constructs the position of a value that sits where it was written.
     *
     * @param line the 1-based line
     * @param column the 1-based column
     */
    SourcePosition(int line, int column) {
        this(line, column, List.of());
    }

    /**
     * This position with one more step appended to its chain.
     *
     * @param relation how the value got to {@code position}
     * @param position where it got to
     * @return a new position; this one is unchanged
     */
    SourcePosition via(String relation, SourcePosition position) {
        var chain = new ArrayList<>(via);
        chain.add(new Via(relation, position));
        return new SourcePosition(line, column, chain);
    }

    /**
     * Renders the position as a loader error places it: {@code line L, column C}, then each step of the
     * chain after a comma — {@code line 6, column 7, inherited by the request at line 14, column 5}.
     *
     * @return the rendered position
     */
    @Override
    public String toString() {
        var rendered =
                new StringBuilder("line ").append(line).append(", column ").append(column);
        for (var step : via) {
            rendered.append(", ").append(step);
        }
        return rendered.toString();
    }
}
