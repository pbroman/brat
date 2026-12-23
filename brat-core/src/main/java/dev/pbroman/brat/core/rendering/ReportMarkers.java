/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

/**
 * The fixed text a report prints — the words its lines open with, and the separator between the parts of
 * one line — so that every report, the console and a test's output alike, prints the same.
 */
public final class ReportMarkers {

    /** A request that passed, or an assertion that held. */
    public static final String PASS = "PASS";

    /** A request that failed but did not error, or an assertion of severity {@code FAIL} that did not hold. */
    public static final String FAIL = "FAIL";

    /** A request that errored, or a run that ended in an error. */
    public static final String ERROR = "ERROR";

    /** A request that was skipped. */
    public static final String SKIP = "SKIP";

    /** An assertion of severity {@code WARN} that did not hold. */
    public static final String WARN = "WARN";

    /** A suite that was skipped. */
    public static final String SKIPPED = "SKIPPED";

    /** A suite, or a run, that was aborted. */
    public static final String ABORTED = "ABORTED";

    /** A suite, or a run, that was cancelled. */
    public static final String CANCELLED = "CANCELLED";

    /** A run in which nothing failed. */
    public static final String PASSED = "PASSED";

    /** A run in which a request failed or a suite was aborted. */
    public static final String FAILED = "FAILED";

    /** A capture that failed. */
    public static final String CAPTURE = "CAPTURE";

    /** A redirect that was not followed. */
    public static final String REDIRECT = "REDIRECT";

    /** A request that would run, in a listing of what would run. */
    public static final String RUN = "RUN";

    /** The verdict of a listing of what would run: nothing did. */
    public static final String DRY_RUN = "DRY RUN";

    /** The line between what a report lists and its summary. */
    public static final String SUMMARY_RULE = "-----";

    /** Separates the parts of one line: {@code 2.9 s · FAILED}, {@code tag smoke · not tag flaky}. */
    public static final String PART_SEPARATOR = " · ";

    /** Separates what a line is about from the reason or message that follows it: {@code FAIL login — timed out}. */
    public static final String DASH = " — ";

    /** One level of indentation: two spaces. */
    public static final String INDENT = " ".repeat(2);

    private ReportMarkers() {
        // constants only
    }
}
