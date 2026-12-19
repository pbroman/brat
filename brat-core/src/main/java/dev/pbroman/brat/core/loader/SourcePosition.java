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
import java.util.Objects;

/**
 * Where something sits in the documents an author wrote, and — for a value the loader carried to another
 * place — the chain of places it was carried to.
 * <p>
 * A suite's values may be written in other files than the suite's own — a template's in the template's.
 * A position names its file only when it is not the document being loaded, which an error names anyway.
 *
 * @param file the location of the document it is in, or {@code null} for the document being loaded
 * @param line the 1-based line
 * @param column the 1-based column
 * @param via how the value got from where it was written to where it is, innermost first; empty for a
 *        value that sits where it was written. Never {@code null}; copied
 */
record SourcePosition(String file, int line, int column, List<Via> via) {

    /**
     * One step of a value's way from where it was written to where it is used.
     *
     * @param relation how the value got there, as a message words it — {@code inherited by the request}
     * @param position where that is
     */
    record Via(String relation, SourcePosition position) {

        /**
         * Renders the step as {@code <relation> at <position>}, the position as
         * {@link SourcePosition#render(String, String)} renders one alone, its own chain left out.
         *
         * @param origin the document being loaded, as {@code render} takes it
         * @param lead the file the error leads with, as {@code render} takes it
         * @return the rendered step
         */
        String render(String origin, String lead) {
            return relation + " at " + position.placed(origin, lead);
        }
    }

    /**
     * Copies the chain.
     *
     * @param file the location of the document it is in, or {@code null} for the document being loaded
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
        this(null, line, column, List.of());
    }

    /**
     * This position, placed in the document at {@code location}.
     *
     * @param location the location of the document it is in, or {@code null} for the document being loaded
     * @return a new position with the same line, column and chain; this one is unchanged
     */
    SourcePosition inFile(String location) {
        return new SourcePosition(location, line, column, via);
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
        return new SourcePosition(file, line, column, chain);
    }

    /**
     * Renders the position as a loader error places it: {@code line L, column C}, then each step of the
     * chain after a comma — {@code line 6, column 7, inherited by the request at line 14, column 5}.
     * <p>
     * A position or a step whose document is not {@code lead} names it first:
     * {@code line 9, column 5, used at file:/work/api/users.brat.yaml line 4, column 5}. A {@code null}
     * file is the document being loaded, so it is {@code origin}'s; where that is {@code null} too, it
     * is named nowhere.
     *
     * @param origin the location of the document being loaded, or {@code null}
     * @param lead the file the error names before its message, or {@code null} when it names none
     * @return the rendered position
     */
    String render(String origin, String lead) {
        var rendered = new StringBuilder(placed(origin, lead));
        for (var step : via) {
            rendered.append(", ").append(step.render(origin, lead));
        }
        return rendered.toString();
    }

    /**
     * The file a loader error about this position leads with.
     *
     * @param origin the location of the document being loaded, or {@code null}
     * @return this position's file, or {@code origin} when it has none
     */
    String fileOr(String origin) {
        return file == null ? origin : file;
    }

    /**
     * This position alone, without its chain: {@code line L, column C}, its file first when that is not
     * {@code lead}.
     *
     * @param origin the location of the document being loaded, or {@code null}
     * @param lead the file the error names before its message, or {@code null}
     * @return the rendered position
     */
    private String placed(String origin, String lead) {
        var own = fileOr(origin);
        var at = "line " + line + ", column " + column;
        return own == null || Objects.equals(own, lead) ? at : own + " " + at;
    }

    /**
     * Renders the position with no document being loaded and no lead: as
     * {@link #render(String, String)} with both {@code null}, so a position or step carrying a file names
     * it.
     *
     * @return the rendered position
     */
    @Override
    public String toString() {
        return render(null, null);
    }
}
