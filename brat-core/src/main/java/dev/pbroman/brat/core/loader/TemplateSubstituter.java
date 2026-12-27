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
import java.util.Optional;
import java.util.Set;
import java.util.function.IntConsumer;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.TokenScanner;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.interpolation.InterpolationPatterns.FUNCTION_CALL_PREFIX;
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

    /** What a copy that counts nothing is told. */
    private static final IntConsumer NOT_COUNTED = values -> {};

    private final TemplateExpander.Caller caller;
    private final TemplateExpander.Template template;
    /** What the function-arg warning calls the list it substitutes: a template's name quoted, or the request. */
    private final String subject;

    private final Optional<SourcePosition> callPosition;
    /** Told of each value the substitution produces, as it is produced; throws to stop it. */
    private final IntConsumer produced;
    /** Whether values are counted: not while the defaults are resolved, which are not part of the list. */
    private boolean counting;
    /** How a value from the template got to the call: {@link TemplateExpander#USED}, or a case's step. */
    private final String relation;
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
     * @param callPointer the call's pointer in the caller's document
     * @param produced told how many values the substitution produces, as it produces them; it may throw to
     *        stop the substitution, which then propagates
     */
    TemplateSubstituter(
            TemplateExpander.Caller caller,
            TemplateExpander.Template template,
            String name,
            Map<String, Object> givenArgs,
            String callPointer,
            IntConsumer produced) {
        this(
                caller,
                template,
                "'" + name + "'",
                givenArgs,
                argPointers(givenArgs, callPointer),
                caller.document().positions().at(callPointer),
                TemplateExpander.USED,
                produced);
    }

    /**
     * Prepares a substitution whose args were written in more than one place — a call's and a case's — or
     * whose template's values reach the caller by another step than {@link TemplateExpander#USED}.
     *
     * @param caller the document the call is in
     * @param template the template it calls, checked
     * @param subject what a warning calls the list substituted: the template's name in quotes, or
     *        {@code the request} for a request standing in for a template
     * @param givenArgs the args given, checked, by name
     * @param givenAt the pointer, in the caller's document, each given arg's value was written at
     * @param usedAt the position a value of the template is used at, its own chain appended after the step
     *        to it; empty to place such a value in the template's file alone
     * @param relation the step a value of the template takes to {@code usedAt}
     * @param produced told how many values the substitution produces, as it produces them; it may throw to
     *        stop the substitution, which then propagates
     */
    TemplateSubstituter(
            TemplateExpander.Caller caller,
            TemplateExpander.Template template,
            String subject,
            Map<String, Object> givenArgs,
            Map<String, String> givenAt,
            Optional<SourcePosition> usedAt,
            String relation,
            IntConsumer produced) {
        this.caller = caller;
        this.template = template;
        this.subject = subject;
        this.callPosition = usedAt;
        this.relation = relation;
        this.produced = produced;
        this.given = givenArgs.keySet();
        values.putAll(givenArgs);
        writtenAt.putAll(givenAt);
    }

    /** Where a call at {@code callPointer} wrote each of {@code givenArgs}: in its {@code args}. */
    private static Map<String, String> argPointers(Map<String, Object> givenArgs, String callPointer) {
        var result = new HashMap<String, String>();
        for (var arg : givenArgs.keySet()) {
            result.put(arg, callPointer + "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(arg));
        }
        return result;
    }

    /**
     * Substitutes the template's list for this call, and warns about each arg holding a function call that
     * lands in more than one place. Each value of the substituted list — a mapping, a list or a scalar, an
     * arg's value placed whole included, keys not — is passed to {@code produced} as it is produced; the
     * defaults' own values are not.
     *
     * @return the substituted items and their positions
     * @throws BratException as {@link TemplateExpander#expand} says for one call
     */
    Substituted substitute() {
        resolveDefaults();
        counting = true;
        var items = new ArrayList<Object>();
        var positions = new LinkedHashMap<String, SourcePosition>();
        var written = template.items();
        for (var i = 0; i < written.size(); i++) {
            items.add(substitute(written.get(i), "/" + template.kind() + "/" + i, "/" + i, positions));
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
        if (node instanceof ShapePattern pattern) {
            return pattern.withContent(substitute(pattern.content(), from, to, into));
        }
        if (node instanceof String text) {
            var whole = Placeholders.whole(text);
            if (whole.isPresent()) {
                var arg = whole.get();
                landings.merge(arg, 1, Integer::sum);
                placeWhole(arg, to, into);
                return copyOf(values.get(arg), counting ? produced : NOT_COUNTED);
            }
            count();
            return asText(text, from, false);
        }
        count();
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

    /** Counts one value produced, unless the defaults are being resolved. */
    private void count() {
        if (counting) {
            produced.accept(1);
        }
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
            if (value == null || value instanceof Map || value instanceof List || value instanceof ShapePattern) {
                throw inTemplateError(
                        pointer,
                        "'" + placeholder.written() + "' is " + (key ? "in a key" : "inside text") + ", and '" + arg
                                + "' holds " + kindOf(value)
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

    /** What a message calls a value that cannot go inside text. */
    private static String kindOf(Object value) {
        return switch (value) {
            case null -> "null";
            case Map<?, ?> map -> "a mapping";
            case ShapePattern pattern -> "a pattern";
            default -> "a list";
        };
    }

    /** Records, under {@code to}, the positions of {@code arg}'s value where it was written. */
    private void placeWhole(String arg, String to, Map<String, SourcePosition> into) {
        var source = writtenAt.get(arg);
        var fromCall = given.contains(arg);
        var index = fromCall ? caller.positions() : template.positions();
        for (var entry : TemplateExpander.subtree(index, source).entrySet()) {
            var position = fromCall
                    ? entry.getValue()
                    : TemplateExpander.placed(entry.getValue(), template.origin(), relation, callPosition);
            into.put(to + entry.getKey().substring(source.length()), position);
        }
    }

    /** Warns about each arg holding a function call that lands in more than one place. */
    private void warnAboutRepeatedFunctions() {
        for (var entry : landings.entrySet()) {
            var arg = entry.getKey();
            if (entry.getValue() > 1
                    && values.get(arg) instanceof String text
                    && TokenScanner.tokensIn(text).stream()
                            .anyMatch(token -> token.text().startsWith(FUNCTION_CALL_PREFIX))) {
                var message = "'" + arg + "' holds a function call and lands in " + entry.getValue() + " places of "
                        + subject + ", and each runs it anew. To send one value, pass it once and read it back from"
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
                .map(position -> TemplateExpander.placed(position, template.origin(), relation, callPosition));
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
     * A copy of {@code node} sharing no map or list with it, each of its values — a mapping, a list or a
     * scalar, keys not, a pattern counting as what it holds — passed to {@code produced} as it is copied.
     *
     * @param node a tree
     * @param produced told of each value copied, one at a time; may throw to stop the copy, which then
     *        propagates
     * @return its copy; a scalar as it is
     */
    static Object copyOf(Object node, IntConsumer produced) {
        if (node instanceof ShapePattern pattern) {
            return pattern.withContent(copyOf(pattern.content(), produced));
        }
        produced.accept(1);
        if (node instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), copyOf(entry.getValue(), produced));
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            var copy = new ArrayList<>(list.size());
            for (var item : list) {
                copy.add(copyOf(item, produced));
            }
            return copy;
        }
        return node;
    }
}
