/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

/**
 * The keys of a suite document that the loader reads on the composed tree, before binding: the shape of
 * the suite tree, and the keys that are consumed there and never bound.
 */
public final class SuiteKeys {

    /** A suite's list of requests. */
    public static final String REQUESTS = "requests";

    /** A suite's list of sub-suites. */
    public static final String SUB_SUITES = "subSuites";

    /** A request's definition. */
    public static final String REQUEST_DEFINITION = "requestDefinition";

    /** A suite's protocol-keyed defaults for its requests' definitions, applied and removed before binding. */
    public static final String DEFAULTS = "defaults";

    private SuiteKeys() {
        // constants only
    }
}
