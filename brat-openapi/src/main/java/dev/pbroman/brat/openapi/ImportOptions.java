/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import dev.pbroman.brat.core.exception.BratException;

/**
 * The choices an import leaves to its caller.
 *
 * @param bodyFileLines how many lines a JSON request body may have and still be written into the suite;
 *        a longer one goes to a file of its own. {@code 0} sends every JSON body to a file
 * @param responseSchemas whether the suite checks each response body against the schema the document gives it
 */
public record ImportOptions(int bodyFileLines, boolean responseSchemas) {

    /** The {@link #bodyFileLines()} of {@link #defaults()}. */
    public static final int DEFAULT_BODY_FILE_LINES = 10;

    /**
     * Constructs the options.
     *
     * @param bodyFileLines how many lines a JSON body may have and stay in the suite; must be {@code 0}
     *        or more
     * @param responseSchemas whether to check response bodies against their schemas
     * @throws BratException if {@code bodyFileLines} is negative, naming the value
     */
    public ImportOptions {
        if (bodyFileLines < 0) {
            throw new BratException(
                    "The number of lines a body may have in the suite must be 0 or more, not " + bodyFileLines);
        }
    }

    /**
     * Constructs the options of an import that checks no response bodies.
     *
     * @param bodyFileLines how many lines a JSON body may have and stay in the suite; must be {@code 0}
     *        or more
     * @throws BratException if {@code bodyFileLines} is negative, naming the value
     */
    public ImportOptions(int bodyFileLines) {
        this(bodyFileLines, false);
    }

    /**
     * Returns the options an import uses when its caller chooses nothing.
     *
     * @return options with {@link #DEFAULT_BODY_FILE_LINES}, checking no response bodies
     */
    public static ImportOptions defaults() {
        return new ImportOptions(DEFAULT_BODY_FILE_LINES);
    }
}
