/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.configdata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.api.interpolation.RequestDefinitionInterpolator;
import dev.pbroman.brat.core.data.HttpBody;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.TokenScanner;
import dev.pbroman.brat.core.util.HttpHeaderUtils;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_BODY_FILE;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_BODY_FILE_CONTENT;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_BODY_JSON;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_BODY_RAW;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_FORM_PREFIX;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_HEADER_PREFIX;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_METHOD;
import static dev.pbroman.brat.core.data.HttpRequestDefinition.OUTCOME_URL;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.checkNotInterpolated;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateMapWithOutcomes;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolatedBodyFile;
import static dev.pbroman.brat.core.util.Constants.MASK;
import static org.apache.hc.core5.http.ContentType.APPLICATION_FORM_URLENCODED;
import static org.apache.hc.core5.http.ContentType.APPLICATION_JSON;
import static org.apache.hc.core5.http.HttpHeaders.CONTENT_TYPE;

/**
 * Interpolates every field of an {@link HttpRequestDefinition}.
 */
public final class HttpRequestDefinitionInterpolator implements RequestDefinitionInterpolator<HttpRequestDefinition> {

    @Override
    public Class<HttpRequestDefinition> definitionType() {
        return HttpRequestDefinition.class;
    }

    /**
     * Interpolates the request's {@code url} and {@code method}, its body, and every {@code header} and
     * {@code args} value.
     * <p>
     * Outcome keys are {@code url}, {@code method}, then the body's, then {@code header.<name>} and
     * {@code args.<key>} — a map is flattened into this one with a prefix rather than nested, so a
     * renderer sees one flat set of keys. Header names keep the author's own capitalisation, since that
     * is what a report should echo.
     * <p>
     * {@code url} and {@code method} are always interpolated and always recorded; everything else is
     * optional.
     * <p>
     * <strong>The body</strong>, by kind:
     * <ul>
     *   <li>{@code raw}: interpolated as one value, outcome {@code body.raw};</li>
     *   <li>{@code file}: its path interpolated (outcome {@code body.file}), then the file read and its
     *       content interpolated (outcome {@code body.fileContent}, which names the resolved path and the
     *       content's size rather than the content). The copy's body carries the content, so a request
     *       handler never reads from disk. A bare path resolves relative to the suite document, whose
     *       location the runtime data carries;</li>
     *   <li>{@code form}: each entry's value interpolated, outcome {@code body.form.<key>}, in the order
     *       written. The copy's form holds the resolved values, which its payload encodes;</li>
     *   <li>{@code json}: walked as a tree and rebuilt with its structure and key order intact. Keys are
     *       never interpolated. Each string value is interpolated: one that is a single {@code ${...}}
     *       token and nothing else keeps its resolved value's type — a map, a list, a number, a boolean,
     *       or {@code null}, which is sent as JSON {@code null} — while one with text around its tokens
     *       becomes a string, and fails as below when a token inside it resolves to {@code null}. A
     *       number, a boolean or a {@code null} as written is kept as it is. A body that is a single
     *       string ({@code json: "${vars.order}"}) is interpolated the same way, so a captured value can
     *       be the whole body; one that resolves to {@code null} fails, as {@code json: null} does at load. The
     *       copy's json holds the resolved values, which its payload serialises.
     *       <br>Outcomes, in this order: first {@code body.json}, whose value is the copy's json and whose
     *       reporting string is that json as JSON, pretty-printed one field per line, with every value
     *       whose own outcome {@code containsSecret} shown as the string {@code ***} in its place, and
     *       which {@code containsSecret} when any of them does; then one outcome per string value holding
     *       a {@code ${...}} token, in document order, keyed {@code body.json} followed by the value's
     *       JSON Pointer — each key escaped as RFC 6901 says ({@code ~} as {@code ~0}, {@code /} as
     *       {@code ~1}), each list entry by its index — so {@code body.json/user/name},
     *       {@code body.json/items/0}. A value without a token has no outcome of its own. A body that is
     *       a single string has only {@code body.json}, which is then that string's own outcome.</li>
     * </ul>
     * <strong>The {@code Content-Type} of a form or a JSON body.</strong> When the body is a form or JSON
     * and the headers declare no {@code Content-Type} (under any capitalisation), the copy gains one
     * after the authored headers — {@code application/x-www-form-urlencoded} for a form,
     * {@code application/json} for JSON — with the outcome {@code header.Content-Type} reading
     * {@code body form → application/x-www-form-urlencoded} or {@code body json → application/json}. A
     * declared one is kept as it resolved: a form's is then checked by the copy's constructor, a JSON
     * body's not at all, so {@code application/problem+json} or a deliberately wrong type is sent as
     * written.
     *
     * @param target the request definition to interpolate
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data; its suite location is what a bare {@code file} body path
     *        resolves against
     * @return a new request definition whose every declared field is interpolated
     * @throws BratException if {@code target} is already an interpolated copy; if the interpolated
     *         headers contain two names differing only in case; if a {@code file} body cannot be
     *         resolved, read, or interpolated; if a value resolves to JSON {@code null} where it must be
     *         text — anywhere but as a whole value inside a {@code json} body; if a {@code json} body
     *         that is a single token resolves to {@code null} as a whole; or if a form's declared
     *         {@code Content-Type} resolves to another media type
     */
    @Override
    public HttpRequestDefinition interpolated(
            HttpRequestDefinition target, Interpolation interpolation, RuntimeData runtimeData) {
        checkNotInterpolated(target);

        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        var urlOutcome = interpolation.outcome(target.getUrl(), runtimeData);
        outcomes.put(OUTCOME_URL, urlOutcome);

        var methodOutcome = interpolation.outcome(target.getMethod(), runtimeData);
        outcomes.put(OUTCOME_METHOD, methodOutcome);

        var body = target.getBody() == null
                ? null
                : interpolatedBody(target.getBody(), interpolation, runtimeData, outcomes);

        var headerOutcomes = interpolateMapWithOutcomes(interpolation, runtimeData, target.getHeaders());
        putPrefixed(outcomes, OUTCOME_HEADER_PREFIX, headerOutcomes);
        var headers = resolveOrNull(target.getHeaders(), headerOutcomes);
        if (body != null && body.getForm() != null) {
            headers = withContentType(headers, outcomes, "form", APPLICATION_FORM_URLENCODED.getMimeType());
        }
        if (body != null && body.getJson() != null) {
            headers = withContentType(headers, outcomes, "json", APPLICATION_JSON.getMimeType());
        }

        // The handler's own arguments, interpolated like everything else so a ${secrets.…} inside one
        // resolves and is masked in the report. What the keys mean is the handler's business.
        var argOutcomes = interpolateMapWithOutcomes(interpolation, runtimeData, target.getArgs());
        putPrefixed(outcomes, InterpolatorUtils.ARGS_PREFIX, argOutcomes);

        return new HttpRequestDefinition(
                urlOutcome.asString(),
                methodOutcome.asString(),
                body,
                headers,
                resolveOrNull(target.getArgs(), argOutcomes),
                outcomes);
    }

    /**
     * The body with its declared kind interpolated, recording its outcomes.
     *
     * @param body the authored body
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the definition's outcomes, mutated
     * @return the interpolated body
     */
    private static HttpBody interpolatedBody(
            HttpBody body,
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes) {
        if (body.getRaw() != null) {
            var raw = interpolation.outcome(body.getRaw(), runtimeData);
            outcomes.put(OUTCOME_BODY_RAW, raw);
            return HttpBody.raw(raw.asString());
        }
        if (body.getFile() != null) {
            var path = interpolation.outcome(body.getFile(), runtimeData);
            outcomes.put(OUTCOME_BODY_FILE, path);
            var content = interpolatedBodyFile(path.asString(), interpolation, runtimeData);
            outcomes.put(OUTCOME_BODY_FILE_CONTENT, content);
            return new HttpBody(null, path.asString(), null, null, content.asString());
        }
        if (body.getJson() != null) {
            return interpolatedJson(body.getJson(), interpolation, runtimeData, outcomes);
        }
        return interpolatedForm(body.getForm(), interpolation, runtimeData, outcomes);
    }

    /**
     * The form with every value interpolated, recording one outcome per entry.
     *
     * @param form the authored form entries
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the definition's outcomes, mutated
     * @return the interpolated form body
     */
    private static HttpBody interpolatedForm(
            Map<String, String> form,
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes) {
        var resolved = new LinkedHashMap<String, String>();
        for (var entry : form.entrySet()) {
            var outcome = interpolation.outcome(entry.getValue(), runtimeData);
            outcomes.put(OUTCOME_FORM_PREFIX + entry.getKey(), outcome);
            resolved.put(entry.getKey(), outcome.asString());
        }
        return HttpBody.form(resolved);
    }

    /**
     * The json body with every string value interpolated, recording the whole body's outcome and one per
     * value holding a token.
     *
     * @param json the authored json value
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the definition's outcomes, mutated
     * @return the interpolated json body
     */
    private static HttpBody interpolatedJson(
            Object json,
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes) {
        if (json instanceof String text) {
            var outcome = interpolatedJsonString(text, interpolation, runtimeData);
            if (outcome == null) {
                outcomes.put(OUTCOME_BODY_JSON, new InterpolationOutcome(text, text));
                return HttpBody.json(text);
            }
            if (outcome.value() == null) {
                throw new BratException("The json body resolved to null: " + outcome.reportingString()
                        + ". A json body needs a value. To send a bare JSON null, write raw: \"null\"");
            }
            outcomes.put(OUTCOME_BODY_JSON, outcome);
            return HttpBody.json(outcome.value());
        }
        var valueOutcomes = new LinkedHashMap<String, InterpolationOutcome>();
        var resolved = new JsonWalk(interpolation, runtimeData, valueOutcomes).walk(json, "");
        var containsSecret = valueOutcomes.values().stream().anyMatch(InterpolationOutcome::containsSecret);
        outcomes.put(
                OUTCOME_BODY_JSON,
                new InterpolationOutcome(
                        resolved.value(), JacksonUtils.toJson(resolved.shown(), true), containsSecret));
        for (var entry : valueOutcomes.entrySet()) {
            outcomes.put(OUTCOME_BODY_JSON + entry.getKey(), entry.getValue());
        }
        return HttpBody.json(resolved.value());
    }

    /**
     * A json string value interpolated, or {@code null} when it holds no token and no escape and stays as written.
     * <p>
     * A single token keeps its resolved value's type, {@code null} included; text around a token makes it
     * text, so a token resolving to {@code null} there fails.
     *
     * @param text the string value as written
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @return its outcome, or {@code null} for a value without a token or an escape
     * @throws BratException if a token inside text resolves to {@code null}
     */
    private static InterpolationOutcome interpolatedJsonString(
            String text, Interpolation interpolation, RuntimeData runtimeData) {
        var holdsEscape = !TokenScanner.unescaped(text, 0, text.length()).equals(text);
        if (!holdsEscape && TokenScanner.tokensIn(text).isEmpty()) {
            return null;
        }
        var outcome = interpolation.outcome(text, runtimeData);
        if (TokenScanner.isToken(text)) {
            return outcome;
        }
        // text around a token can only be text, and asString refuses a null
        return new InterpolationOutcome(outcome.asString(), outcome.reportingString(), outcome.containsSecret());
    }

    /**
     * A json value interpolated, beside the same value as a report shows it.
     *
     * @param value the value sent
     * @param shown the value with every secret-bearing value replaced by the mask
     */
    private record Resolved(Object value, Object shown) {}

    /**
     * Walks a json tree, interpolating its string values and recording an outcome per value that held a
     * token, keyed by that value's JSON Pointer.
     *
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes where each value's outcome is recorded, mutated
     */
    private record JsonWalk(
            Interpolation interpolation, RuntimeData runtimeData, Map<String, InterpolationOutcome> outcomes) {

        Resolved walk(Object node, String pointer) {
            return switch (node) {
                case Map<?, ?> map -> {
                    var value = new LinkedHashMap<Object, Object>();
                    var shown = new LinkedHashMap<Object, Object>();
                    for (var entry : map.entrySet()) {
                        var child = walk(
                                entry.getValue(),
                                pointer + "/" + JacksonUtils.pointerToken(String.valueOf(entry.getKey())));
                        value.put(entry.getKey(), child.value());
                        shown.put(entry.getKey(), child.shown());
                    }
                    yield new Resolved(value, shown);
                }
                case List<?> list -> {
                    var value = new ArrayList<Object>();
                    var shown = new ArrayList<Object>();
                    for (var i = 0; i < list.size(); i++) {
                        var child = walk(list.get(i), pointer + "/" + i);
                        value.add(child.value());
                        shown.add(child.shown());
                    }
                    yield new Resolved(value, shown);
                }
                case String text -> {
                    var outcome = interpolatedJsonString(text, interpolation, runtimeData);
                    if (outcome == null) {
                        yield new Resolved(text, text);
                    }
                    outcomes.put(pointer, outcome);
                    yield new Resolved(outcome.value(), outcome.containsSecret() ? MASK : outcome.value());
                }
                case null, default -> new Resolved(node, node);
            };
        }
    }

    /**
     * {@code headers} with a body kind's {@code Content-Type} added when none is declared, recording its
     * outcome.
     *
     * @param headers the interpolated headers, or {@code null}
     * @param outcomes the definition's outcomes, mutated
     * @param kind the body kind, as the outcome names it
     * @param mediaType the media type to add
     * @return the headers to send
     */
    private static Map<String, String> withContentType(
            Map<String, String> headers, Map<String, InterpolationOutcome> outcomes, String kind, String mediaType) {
        if (HttpHeaderUtils.get(headers, CONTENT_TYPE) != null) {
            return headers;
        }
        var withContentType = headers == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<>(headers);
        withContentType.put(CONTENT_TYPE, mediaType);
        outcomes.put(
                OUTCOME_HEADER_PREFIX + CONTENT_TYPE,
                new InterpolationOutcome(mediaType, "body " + kind + " → " + mediaType));
        return withContentType;
    }

    /**
     * Copies every outcome into {@code outcomes} under a prefixed key, flattening a nested block into
     * its parent rather than nesting it.
     *
     * @param outcomes the map to copy into, mutated
     * @param prefix the key prefix, including its trailing dot
     * @param source the outcomes to copy
     */
    private static void putPrefixed(
            Map<String, InterpolationOutcome> outcomes, String prefix, Map<String, InterpolationOutcome> source) {
        for (var entry : source.entrySet()) {
            outcomes.put(prefix + entry.getKey(), entry.getValue());
        }
    }

    private static Map<String, String> resolveOrNull(
            Map<String, String> original, Map<String, InterpolationOutcome> outcomes) {
        if (original == null) {
            return null;
        }
        var result = new LinkedHashMap<String, String>();
        for (var entry : outcomes.entrySet()) {
            result.put(entry.getKey(), entry.getValue().asString());
        }
        return result;
    }
}
