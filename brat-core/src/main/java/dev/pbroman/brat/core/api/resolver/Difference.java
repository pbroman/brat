/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import dev.pbroman.brat.core.api.listener.RunEvent;
import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * One place where a condition's {@code a} is not what the condition asked for.
 * <p>
 * Every difference has a {@link #path()}, a JSONPath in which {@code $} is the {@code a} the func was given:
 * {@code $.address.zip}, {@code $.items[0]}.
 * <p>
 * <strong>Secrets are masked by the reporter that shows a difference, not by the func that creates it:</strong>
 * <ul>
 *   <li><strong>a func</strong> puts in the values as it was given them. It cannot know which are secret;</li>
 *   <li><strong>a reporter</strong> has to pass every path, expectation and value through
 *       {@link ValueMask#mask}, with the mask it gets on {@link RunEvent.RunStarted}, before it shows,
 *       writes or sends it. It masks a value before writing it as JSON or otherwise escaping it, because an
 *       escaped secret is no longer recognised. BRAT's own reports do this.</li>
 * </ul>
 * {@code toString} never shows a value.
 */
public sealed interface Difference {

    /**
     * Where in {@code a} the difference is.
     *
     * @return the JSONPath, starting with {@code $}; never {@code null}
     */
    String path();

    /**
     * A value that is not equal to the one expected.
     *
     * @param path where in {@code a}; never {@code null}
     * @param expected the value expected, of any shape; may be {@code null}
     * @param actual the value found, of any shape; may be {@code null}
     */
    record NotEqual(String path, Object expected, Object actual) implements Difference {

        /**
         * Validates the path.
         *
         * @param path where in {@code a}; must not be {@code null}
         * @param expected the value expected
         * @param actual the value found
         * @throws BratException if {@code path} is {@code null}
         */
        public NotEqual {
            nonNull(path, "The path of a difference must not be null");
        }

        @Override
        public String toString() {
            return path + ": not equal";
        }
    }

    /**
     * A value that does not meet an expectation described in words.
     *
     * @param path where in {@code a}; never {@code null}
     * @param expectation what was expected, worded to follow "expected": {@code a valid checksum}; never
     *        {@code null}
     * @param actual the value found, of any shape; may be {@code null}
     */
    record NotMet(String path, String expectation, Object actual) implements Difference {

        /**
         * Validates the path and the expectation.
         *
         * @param path where in {@code a}; must not be {@code null}
         * @param expectation what was expected; must not be {@code null}
         * @param actual the value found
         * @throws BratException if {@code path} or {@code expectation} is {@code null}
         */
        public NotMet {
            nonNull(path, "The path of a difference must not be null");
            nonNull(expectation, "The expectation of a difference must not be null");
        }

        @Override
        public String toString() {
            return path + ": expectation not met";
        }
    }

    /**
     * A field or an element that was expected and is not there. One that is there and holds {@code null} is
     * not missing.
     *
     * @param path where in {@code a} it was expected; never {@code null}
     */
    record Missing(String path) implements Difference {

        /**
         * Validates the path.
         *
         * @param path where in {@code a}; must not be {@code null}
         * @throws BratException if {@code path} is {@code null}
         */
        public Missing {
            nonNull(path, "The path of a difference must not be null");
        }

        @Override
        public String toString() {
            return path + ": missing";
        }
    }

    /**
     * A field or an element that is there and was not expected.
     *
     * @param path where in {@code a} it is; never {@code null}
     */
    record Unexpected(String path) implements Difference {

        /**
         * Validates the path.
         *
         * @param path where in {@code a}; must not be {@code null}
         * @throws BratException if {@code path} is {@code null}
         */
        public Unexpected {
            nonNull(path, "The path of a difference must not be null");
        }

        @Override
        public String toString() {
            return path + ": not expected";
        }
    }
}
