/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.handler;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dev.pbroman.brat.core.data.result.HttpResponse;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.HttpHeaderUtils;
import dev.pbroman.brat.core.util.Require;
import org.apache.hc.core5.http.HttpHeaders;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static dev.pbroman.brat.core.util.Constants.BODY;
import static dev.pbroman.brat.core.util.Constants.HEADERS;
import static dev.pbroman.brat.core.util.Constants.JSON;
import static dev.pbroman.brat.core.util.Constants.REDIRECT_NOT_FOLLOWED;
import static dev.pbroman.brat.core.util.Constants.STATUS_CODE;

/**
 * Builds the {@code responseVars} namespace from an HTTP response, so that
 * {@code ${response.statusCode}}, {@code ${response.body}}, {@code ${response.headers.…}} and
 * {@code ${response.json.…}} have something to resolve against.
 * <p>
 * This belongs to the HTTP protocol rather than to {@code RuntimeData}, deliberately. The namespace
 * is protocol-shaped — {@code statusCode} and {@code headers} mean nothing to an FTP request — so a
 * second protocol flattens its own response, in its own handler's {@code responseVars}, instead of
 * adding a method to the type every protocol shares.
 * <p>
 * <strong>Every header value is kept here; the projection to one string happens later.</strong>
 * {@code ${response.headers.Content-Type}} substitutes a single string, so
 * {@code ResponseHeaderInterpolationRule} takes a header's first value when it resolves a token —
 * but it takes it from this namespace, which holds all of them. The distinction matters for a
 * repeated header such as {@code Set-Cookie}: the later values are unreachable from a token today,
 * and they are not discarded.
 */
public final class HttpResponseVars {

    private HttpResponseVars() {
        // utility class
    }

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /**
     * Flattens a response into the {@code responseVars} namespace.
     * <p>
     * Five keys, each omitted rather than held as {@code null} when it has no value — a consumer
     * reads an absent key and a null value identically, and omitting keeps the map printable:
     * <ul>
     *   <li>{@code statusCode} — the status as an {@link Integer}. Always present</li>
     *   <li>{@code body} — the response body verbatim. Omitted when the response has no body</li>
     *   <li>{@code headers} — a {@code Map<String, List<String>>} holding <em>every</em> value of
     *       each header, in the order the server sent them, looked up case-insensitively. Always
     *       present, possibly empty</li>
     *   <li>{@code json} — the body verbatim again, present only when it is JSON: an object or an array,
     *       or, where the {@code Content-Type} says JSON ({@code application/json}, or any ending in
     *       {@code +json}), any other JSON value, such as {@code "."}, {@code 42} or {@code null}. Without
     *       such a header, a plain-text body of {@code 42} is text, although it parses. It is the body
     *       <em>string</em> rather than a parsed tree because every consumer feeds {@code toString()} to
     *       JSONPath</li>
     *   <li>{@code redirectNotFollowed} — the {@code Location} of a redirect that was refused, as the
     *       response records it. Omitted when nothing was refused. It is there for a report to read;
     *       no {@code ${response.…}} token resolves it</li>
     * </ul>
     * The {@code json} key's absence is how a rule tells "the response held no JSON" from "the
     * response held JSON with nothing at that path", which are different failures to an author.
     *
     * @param response the response to flatten
     * @return an unmodifiable map of the namespace, whose {@code headers} entry is itself
     *         unmodifiable, case-insensitive and multi-valued; never {@code null}
     * @throws BratException if {@code response} is {@code null}
     */
    public static Map<String, Object> of(HttpResponse response) {
        Require.nonNull(response, "The response must not be null");

        var map = new HashMap<String, Object>();
        map.put(STATUS_CODE, response.statusCode());
        var headers = headersOf(response);
        map.put(HEADERS, headers);
        if (response.body() != null) {
            map.put(BODY, response.body());
            addJson(response, headers, map);
        }
        if (response.redirectNotFollowed() != null) {
            map.put(REDIRECT_NOT_FOLLOWED, response.redirectNotFollowed());
        }

        return Map.copyOf(map);
    }

    /**
     * Copies the headers into a case-insensitive map, keeping every value and the case the server
     * sent.
     * <p>
     * The map is case-insensitive rather than the keys being lower-cased, and that is the only shape
     * that works: {@code AbstractInterpolationRule.simpleInterpolation} looks a header up with the
     * author's placeholder text verbatim, and it is shared with {@code vars} and {@code constants},
     * where case-sensitivity is correct. So the insensitivity has to live in the map.
     *
     * @param response the response whose headers to copy
     * @return an unmodifiable, case-insensitive map of every value of each header
     */
    private static Map<String, List<String>> headersOf(HttpResponse response) {
        var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, List<String>> header : response.headers().entrySet()) {
            headers.put(header.getKey(), List.copyOf(header.getValue()));
        }
        return Collections.unmodifiableMap(headers);
    }

    /**
     * Records the body under {@code json} when it is JSON, as {@link #of(HttpResponse)} describes, and
     * otherwise leaves the key absent. A body that does not parse is an ordinary response, so nothing is
     * thrown for it.
     *
     * @param response the response whose body to test
     * @param headers its headers, looked up case-insensitively
     * @param map the namespace being built, added to only when the body qualifies
     */
    private static void addJson(HttpResponse response, Map<String, List<String>> headers, HashMap<String, Object> map) {
        try {
            var node = MAPPER.readTree(response.body());
            // An empty or blank body reads as a missing node.
            if (node.isContainer() || (!node.isMissingNode() && saysJson(headers))) {
                map.put(JSON, response.body());
            }
        } catch (JacksonException e) {
            // Not JSON: the absent key says so.
        }
    }

    private static boolean saysJson(Map<String, List<String>> headers) {
        var contentType = headers.getOrDefault(HttpHeaders.CONTENT_TYPE, List.of());
        return !contentType.isEmpty() && HttpHeaderUtils.isJson(contentType.getFirst());
    }
}
