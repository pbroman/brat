/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.util.Constants;

// Gains a reader once runs select by tag, which will also give it every enclosing suite's tags.
/**
 * One request in a suite: what to send, what to check about the response, and how to pace it.
 * <p>
 * A structural container, deliberately <em>not</em> a {@link ConfigData}: its interpolatable content
 * <em>is</em> other types, interpolated at different moments during the run, so there is no instant
 * at which "the request, interpolated" is a meaningful object.
 *
 * @param name names the node in reports and forms the last segment of its path. The loader requires
 *        it, requires it to be unique among its siblings, and rejects a {@code /} in it — this type
 *        enforces none of that
 * @param description optional prose, shown in reports and read by nothing
 * @param id optional, author-supplied, never generated. Means only "this node survives a rename" —
 *        baselines and trend history key on it and fall back to the path without one. The loader
 *        rejects a duplicate id within one document
 * @param tags this request's own tags, as written, in declaration order; never {@code null}. The loader
 *        holds them to {@link Constants#TAG_PATTERN}, rejects a tag listed
 *        twice, and rejects tags on a setup or teardown request — this type enforces none of that
 * @param auth credentials for this request, or {@code null} to inherit the nearest suite's. A
 *        declared block replaces the inherited one wholesale, so {@code type: none} cancels it
 * @param timeout how long to wait for this request, in milliseconds and in text form, possibly
 *        holding {@code ${...}} tokens; or {@code null} to use the default. Resolved into the
 *        {@link RequestOptions} the handler receives, which is where it is validated
 * @param followRedirects whether an HTTP request follows redirects — {@code true} or {@code false} in
 *        text form, possibly holding {@code ${...}} tokens; or {@code null} to inherit the nearest
 *        suite's, and {@code false} when nothing declares one. Resolved into the
 *        {@link RequestOptions} the handler receives, which is where it is validated. HTTP only
 * @param skipCondition skip this request when it holds, or {@code null} to always run it
 * @param phase when this request runs relative to everything else under its suite; never {@code null}, defaulting to
 *        {@link Phase#MAIN}
 * @param requestHandlers which handler executes this request, keyed by protocol; never {@code null}.
 *        Merges per key with what it inherits, rather than replacing wholesale
 * @param requestDefinition what to send. Typed to the interface rather than to
 *        {@code HttpRequestDefinition} so that a protocol plugin's definition needs no change here
 * @param responseActions what to check and capture from the response, or {@code null} for neither
 * @param flowControl how to pace the request, or {@code null} to run it once with no wait
 */
public record Request(
        String name,
        String description,
        String id,
        List<String> tags,
        Auth auth,
        String timeout,
        String followRedirects,
        Condition skipCondition,
        Phase phase,
        Map<String, String> requestHandlers,
        RequestDefinition requestDefinition,
        ResponseActions responseActions,
        FlowControl flowControl) {

    /**
     * Normalises the three fields with defaults and copies the mutable ones.
     * <p>
     * {@code tags}, {@code phase} and {@code requestHandlers} are never {@code null} on a constructed
     * instance, so the walk needs no null checks for any of them. Nothing else is defaulted: an absent
     * {@code requestDefinition} is a load error rather than something to substitute for, and the
     * loader is where that is caught.
     */
    public Request {
        tags = tags == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(tags));
        phase = phase == null ? Phase.MAIN : phase;
        requestHandlers =
                requestHandlers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(requestHandlers));
    }
}
