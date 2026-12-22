/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.List;
import java.util.regex.Pattern;

import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.util.Constants;

import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;

/**
 * Static helpers building and splitting the path of a node in the suite tree: the names from the root
 * suite down, joined with {@link Constants#PATH_DELIMITER}.
 * <p>
 * Every walk that reports or matches a path builds it here, so a run's results, a plan and a selection
 * agree on what a request is called.
 */
final class SuitePathUtils {

    private static final Pattern DELIMITER = Pattern.compile(Pattern.quote(PATH_DELIMITER));

    private SuitePathUtils() {
        // static helpers only
    }

    /**
     * The path of a root suite: its name.
     *
     * @param suite the root suite; must not be {@code null}
     * @return its name
     */
    static String root(TestSuite suite) {
        return suite.name();
    }

    /**
     * The path of a request or sub-suite: its parent's path, the delimiter, its name.
     *
     * @param parentPath the path of the suite holding it; must not be {@code null}
     * @param name its name; must not be {@code null}
     * @return the joined path
     */
    static String child(String parentPath, String name) {
        return parentPath + PATH_DELIMITER + name;
    }

    /**
     * Splits a path into its segments at every delimiter, the reverse of {@link #child}. A leading,
     * trailing or doubled delimiter gives an empty segment rather than being dropped, and the empty path
     * is one empty segment.
     *
     * @param path the path; must not be {@code null}
     * @return the segments, in order; never empty, unmodifiable
     */
    static List<String> segments(String path) {
        return List.of(DELIMITER.split(path, -1));
    }
}
