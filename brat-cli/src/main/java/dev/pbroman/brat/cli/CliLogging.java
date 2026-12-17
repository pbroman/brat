/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

/**
 * Configures the logging of a command that loads a suite, so that warnings reach stderr and nothing else
 * does unless asked for.
 */
final class CliLogging {

    /** The slf4j-simple property for the lowest level logged. */
    static final String LOG_LEVEL = "org.slf4j.simpleLogger.defaultLogLevel";

    /** The slf4j-simple property for where the log goes. */
    static final String LOG_FILE = "org.slf4j.simpleLogger.logFile";

    /** The slf4j-simple property for whether each line names its thread. */
    static final String LOG_THREAD_NAME = "org.slf4j.simpleLogger.showThreadName";

    private CliLogging() {
        // static helpers only
    }

    /**
     * Sets the logging properties a command owns, leaving any already set alone: the level {@code warn},
     * or {@code debug} when {@code verbose}; the log on stderr; no thread names. Must run before anything
     * logs, since slf4j-simple reads its configuration once, on first use.
     *
     * @param verbose whether to log at {@code debug}
     */
    static void configure(boolean verbose) {
        setIfAbsent(LOG_LEVEL, verbose ? "debug" : "warn");
        setIfAbsent(LOG_FILE, "System.err");
        setIfAbsent(LOG_THREAD_NAME, "false");
    }

    private static void setIfAbsent(String key, String value) {
        if (System.getProperty(key) == null) {
            System.setProperty(key, value);
        }
    }
}
