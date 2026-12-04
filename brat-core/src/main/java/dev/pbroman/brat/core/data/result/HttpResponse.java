/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.result;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The result of executing an HTTP request.
 * <p>
 * {@code headers} lookups are case-insensitive, per the HTTP spec, regardless of the case the
 * server actually sent (some send {@code content-type}, others {@code Content-Type}). Multiple
 * values for the same header name are preserved in full. A {@code null} {@code headers}
 * argument is treated as empty rather than rejected, and so is a {@code null} value list for an
 * individual header — a header present with no values reads back as an empty list. The returned
 * {@code headers} map is always unmodifiable, independent of whether the map passed in was.
 *
 * @param statusCode the status code
 * @param headers every header, every value
 * @param body the body, or {@code null} when there was none
 * @param redirectNotFollowed the {@code Location} of a redirect that was refused although the request
 *        follows redirects — because following it would send credentials to another origin — as
 *        received; or {@code null} when nothing was refused
 */
public record HttpResponse(int statusCode, Map<String, List<String>> headers, String body, String redirectNotFollowed) {

    /**
     * Copies the headers into a case-insensitive, unmodifiable map, so lookups need not guess at
     * the casing a server used.
     */
    public HttpResponse {
        var caseInsensitiveHeaders = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        if (headers != null) {
            for (var entry : headers.entrySet()) {
                var values = entry.getValue();
                // Not List.copyOf: it rejects a null element, and a header value list is parsed
                // network data where a null is ordinary. See headers_preserveANullValueWithinAList.
                caseInsensitiveHeaders.put(
                        entry.getKey(),
                        values == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(values)));
            }
        }
        headers = Collections.unmodifiableMap(caseInsensitiveHeaders);
    }

    /**
     * A response that refused no redirect: {@code redirectNotFollowed} is {@code null}.
     *
     * @param statusCode the status code
     * @param headers every header, every value
     * @param body the body, or {@code null} when there was none
     */
    public HttpResponse(int statusCode, Map<String, List<String>> headers, String body) {
        this(statusCode, headers, body, null);
    }
}
