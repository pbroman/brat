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

    /** The name of a suite, a request or a case. */
    public static final String NAME = "name";

    /** A suite's list of requests. */
    public static final String REQUESTS = "requests";

    /** A suite's list of sub-suites. */
    public static final String SUB_SUITES = "subSuites";

    /** A request's definition. */
    public static final String REQUEST_DEFINITION = "requestDefinition";

    /** A suite's protocol-keyed defaults for its requests' definitions, applied and removed before binding. */
    public static final String DEFAULTS = "defaults";

    /** A template call's name of the template it uses, consumed when the call is expanded. */
    public static final String TEMPLATE = "template";

    /** A template's declared args, or the values a template call passes for them. */
    public static final String ARGS = "args";

    /** A request's list of assertions, and a template kind spliced into one. */
    public static final String ASSERTIONS = "assertions";

    /** A list of case variations, and a template kind spliced into one. */
    public static final String CASES = "cases";

    /** A request's response actions, which hold its {@value #ASSERTIONS}. */
    public static final String RESPONSE_ACTIONS = "responseActions";

    /** The principal a suite or request runs as, discriminated by {@value #TYPE}. */
    public static final String AUTH = "auth";

    /** The condition that skips a suite or request, discriminated by {@value #FUNC}. */
    public static final String SKIP_CONDITION = "skipCondition";

    /** A suite's or a request's tags, which a template call or a case adds to rather than replaces. */
    public static final String TAGS = "tags";

    /** A request's flow control, which holds its {@value #REPEAT_UNTIL}. */
    public static final String FLOW_CONTROL = "flowControl";

    /** A request's poll, which holds its {@value #CONDITION}. */
    public static final String REPEAT_UNTIL = "repeatUntil";

    /** A poll's condition, discriminated by {@value #FUNC}. */
    public static final String CONDITION = "condition";

    /** The discriminator of an {@value #AUTH}: the auth type. */
    public static final String TYPE = "type";

    /** The discriminator of a condition or an assertion: the func it applies. */
    public static final String FUNC = "func";

    /** The first operand of a condition or an assertion. */
    public static final String A = "a";

    /** The second operand of a condition or an assertion. */
    public static final String B = "b";

    /** An assertion's further conditions on the same value. */
    public static final String CHAIN = "chain";

    private SuiteKeys() {
        // constants only
    }
}
