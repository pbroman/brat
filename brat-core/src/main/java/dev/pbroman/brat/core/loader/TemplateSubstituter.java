/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.interpolation.InterpolationPatterns.FUNCTION_PREFIX;
import static dev.pbroman.brat.core.util.Constants.TOKEN_PREFIX;

/**
 * One template call's substitution of its template's list: each placeholder replaced by its arg's value,
 * each value placed where it was written, as {@link TemplateExpander#expand} describes.
 *
 * <p>The call's args are already checked when one is made: every given arg is declared, and every
 * required one is given. An instance substitutes once.
 */
final class TemplateSubstituter {

    /**
     * The items a call expands into, and where each of their values was written.
     *
     * @param items the template's list, substituted for this call
     * @param positions the position of each value in {@code items}, keyed by its pointer relative to the
     *        list ({@code /0/name}), placed as {@link TemplateExpander#expand} says
     */
    record Substituted(List<Object> items, Map<String, SourcePosition> positions) {}

    private final TemplateExpander.Caller caller;
    private final TemplateExpander.Template template;
    private final String name;
    private final Optional<SourcePosition> callPosition;
    /** Each arg whose value is from the call. */
    private final Set<String> given;
    /** Each arg's value: the given ones as given, then the defaults, substituted. */
    private final Map<String, Object> values = new LinkedHashMap<>();
    /** Where each arg's value was written: the call's pointer in the suite, or the default's in the template. */
    private final Map<String, String> writtenAt = new HashMap<>();
    /** How many places of the list each arg lands in. */
    private final Map<String, Integer> landings = new HashMap<>();

    /**
     * Prepares the substitution of one call.
     *
     * @param caller the document the call is in
     * @param template the template it calls, checked
     * @param name the template's name
     * @param givenArgs the args the call gives, checked, by name
     * @param callPointer the call's pointer in the suite document
     */
    TemplateSubstituter(
            TemplateExpander.Caller caller,
            TemplateExpander.Template template,
            String name,
            Map<String, Object> givenArgs,
            String callPointer) {
        this.caller = caller;
        this.template = template;
        this.name = name;
        this.callPosition = caller.document().positions().at(callPointer);
        this.given = givenArgs.keySet();
        values.putAll(givenArgs);
        for (var arg : givenArgs.keySet()) {
            writtenAt.put(arg, callPointer + "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(arg));
        }
    }

    /**
     * Substitutes the template's list for this call, and warns about each arg holding a function call that
     * lands in more than one place.
     *
     * @return the substituted items and their positions
     * @throws BratException as {@link TemplateExpander#expand} says for one call
     */
    Substituted substitute() {
        resolveDefaults();
        var items = new ArrayList<Object>();
        var positions = new LinkedHashMap<String, SourcePosition>();
        var requests = template.requests();
        for (var i = 0; i < requests.size(); i++) {
            items.add(substitute(requests.get(i), "/" + SuiteKeys.REQUESTS + "/" + i, "/" + i, positions));
        }
        warnAboutRepeatedFunctions();
        return new Substituted(items, positions);
    }

    /** Gives each arg the call leaves out its default, substituted with the required args' values. */
    private void resolveDefaults() {
        var discarded = new HashMap<String, SourcePosition>();
        for (var entry : template.args().entrySet()) {
            if (!values.containsKey(entry.getKey())) {
                var pointer = "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(entry.getKey());
                values.put(entry.getKey(), substitute(entry.getValue().fallback(), pointer, "", discarded));
                writtenAt.put(entry.getKey(), pointer);
            }
        }
        // A placeholder in a default lands in the default, not in the list: only the list's are counted.
        landings.clear();
    }

    /**
     * {@code node}, written at {@code from} in the template, substituted; its positions recorded in
     * {@code into} under {@code to}.
     */
    private Object substitute(Object node, String from, String to, Map<String, SourcePosition> into) {
        inTemplate(from).ifPresent(position -> into.put(to, position));
        if (node instanceof String text) {
            var whole = Placeholders.whole(text);
            if (whole.isPresent()) {
                var arg = whole.get();
                landings.merge(arg, 1, Integer::sum);
                placeWhole(arg, to, into);
                return copyOf(values.get(arg));
            }
            return asText(text, from, false);
        }
        if (node instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            var writtenAs = new HashMap<String, String>();
            for (var entry : map.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var child = from + "/" + JacksonUtils.pointerToken(key);
                var substituted = asText(key, child, true);
                var earlier = writtenAs.putIfAbsent(substituted, key);
                if (earlier != null) {
                    throw inTemplateError(
                            child,
                            "'" + earlier + "' and '" + key + "' are the same key once substituted: '" + substituted
                                    + "'");
                }
                result.put(
                        substituted,
                        substitute(entry.getValue(), child, to + "/" + JacksonUtils.pointerToken(substituted), into));
            }
            return result;
        }
        if (node instanceof List<?> list) {
            var result = new ArrayList<>(list.size());
            for (var i = 0; i < list.size(); i++) {
                result.add(substitute(list.get(i), from + "/" + i, to + "/" + i, into));
            }
            return result;
        }
        return node;
    }

    /** {@code text} at {@code pointer}, each placeholder replaced by its arg's value as text. */
    private String asText(String text, String pointer, boolean key) {
        var placeholders = Placeholders.scan(text);
        if (placeholders.isEmpty()) {
            return text;
        }
        var texts = new HashMap<String, String>();
        for (var placeholder : placeholders) {
            var arg = placeholder.content();
            var value = values.get(arg);
            if (value == null || value instanceof Map || value instanceof List) {
                throw inTemplateError(
                        pointer,
                        "'" + placeholder.written() + "' is " + (key ? "in a key" : "inside text") + ", and '" + arg
                                + "' holds " + (value == null ? "null" : value instanceof Map ? "a mapping" : "a list")
                                + ": only text, a number or a boolean can go there");
            }
            var asText = value instanceof BigDecimal number ? number.toPlainString() : String.valueOf(value);
            if ((key || placeholder.inToken()) && asText.contains(TOKEN_PREFIX)) {
                throw inTemplateError(
                        pointer,
                        "'" + placeholder.written() + "' is used " + (key ? "in a key" : "inside a ${…} token")
                                + ", and '" + arg + "' holds ${…}: such a label must be plain text, known at load;"
                                + " pass the value in a separate arg");
            }
            landings.merge(arg, 1, Integer::sum);
            texts.put(arg, asText);
        }
        return Placeholders.replace(text, texts);
    }

    /** Records, under {@code to}, the positions of {@code arg}'s value where it was written. */
    private void placeWhole(String arg, String to, Map<String, SourcePosition> into) {
        var source = writtenAt.get(arg);
        var fromCall = given.contains(arg);
        var index = fromCall ? caller.positions() : template.positions();
        for (var entry : subtree(index, source).entrySet()) {
            var position = fromCall
                    ? entry.getValue()
                    : TemplateExpander.placed(entry.getValue(), template.origin(), callPosition);
            into.put(to + entry.getKey().substring(source.length()), position);
        }
    }

    /**
     * The entries of {@code index} at {@code pointer} and under it.
     *
     * @param index positions sorted by pointer
     * @param pointer a pointer
     * @return its entry, if any, and every entry whose pointer starts with {@code pointer/}
     */
    private static Map<String, SourcePosition> subtree(NavigableMap<String, SourcePosition> index, String pointer) {
        var result = new LinkedHashMap<String, SourcePosition>();
        var own = index.get(pointer);
        if (own != null) {
            result.put(pointer, own);
        }
        // '0' follows '/', so this range holds exactly the pointers that start with pointer + "/".
        result.putAll(index.subMap(pointer + "/", true, pointer + "0", false));
        return result;
    }

    /** Warns about each arg holding a function call that lands in more than one place. */
    private void warnAboutRepeatedFunctions() {
        for (var entry : landings.entrySet()) {
            var arg = entry.getKey();
            if (entry.getValue() > 1
                    && values.get(arg) instanceof String text
                    && text.contains(TOKEN_PREFIX + FUNCTION_PREFIX)) {
                var message = "'" + arg + "' holds a function call and lands in " + entry.getValue() + " places of '"
                        + name + "', and each runs it anew. To send one value, pass it once and read it back from"
                        + " the response, or fix it in setVars and pass ${vars.…}";
                var pointer = writtenAt.get(arg);
                caller.warnings()
                        .accept(LoaderErrors.placed(
                                caller.origin(),
                                given.contains(arg) ? caller.document() : placedTemplate(pointer),
                                pointer,
                                message));
            }
        }
    }

    /** Where the template wrote the value at {@code pointer}, used at this call. */
    private Optional<SourcePosition> inTemplate(String pointer) {
        return Optional.ofNullable(template.positions().get(pointer))
                .map(position -> TemplateExpander.placed(position, template.origin(), callPosition));
    }

    /** A document placing only {@code pointer}, in the template, used at this call. */
    private YamlDocument placedTemplate(String pointer) {
        var index = new HashMap<String, SourcePosition>();
        inTemplate(pointer).ifPresent(position -> index.put(pointer, position));
        return new YamlDocument(template.document().root(), new SourceIndex(index));
    }

    /** An error about the template's value at {@code pointer}, for this call. */
    private BratException inTemplateError(String pointer, String message) {
        return LoaderErrors.at(caller.origin(), placedTemplate(pointer), pointer, message);
    }

    /**
     * A copy of {@code node} sharing no map or list with it.
     *
     * @param node a tree
     * @return its copy; a scalar as it is
     */
    private static Object copyOf(Object node) {
        if (node instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), copyOf(entry.getValue()));
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            var copy = new ArrayList<>(list.size());
            for (var item : list) {
                copy.add(copyOf(item));
            }
            return copy;
        }
        return node;
    }
}
