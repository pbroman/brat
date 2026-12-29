/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.util.Constants.TOKEN_PREFIX;

/**
 * Rewrites a suite document's short assertions, <code>- ${response.statusCode}: 201</code>, into the
 * {@code a}, {@code func} and {@code b} they stand for, so that nothing after it knows there is a short form.
 */
final class ShortAssertions {

    /** The keys a short assertion's one key stands for. */
    private static final List<String> STANDS_FOR = List.of(SuiteKeys.A, SuiteKeys.FUNC, SuiteKeys.B);

    private ShortAssertions() {
        // static helpers only
    }

    /**
     * Returns {@code document} with every short assertion in its long form.
     * <p>
     * <strong>What a short assertion is.</strong> A mapping in the {@code responseActions.assertions} of a request
     * of the root suite, or of a sub-suite at any depth, with a key that holds <code>${</code>. Such a key anywhere
     * else is left as it is, for binding to report: in a {@code skipCondition}, in a poll's condition, in a link of
     * a {@code chain}.
     * <p>
     * <strong>What it becomes.</strong> The key is replaced, at its place among the others, by three: {@code a},
     * holding the key as text; {@code func}, holding {@value ShapePattern#MATCHES_SHAPE}; and {@code b}, holding
     * the value as it is, patterns included. The mapping's other keys stay as they are, whether binding knows them
     * or not.
     * <p>
     * <strong>Positions.</strong> {@code a}, {@code func} and {@code b} each get the position the index has for the
     * key, its whole chain included, and every value inside {@code b} keeps its own. No position is left under the
     * key's pointer, and every other one is unchanged.
     * <p>
     * A document without a short assertion is returned as it is. A suite, a request or a list of the wrong shape is
     * left as it is, for binding to report. Neither {@code document} nor its tree is modified.
     *
     * @param document the document, its templates expanded and its defaults applied, with no {@code !remove} and no
     *        unquoted placeholder left; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @return the document with its short assertions rewritten; never {@code null}
     * @throws BratException if an assertion has two keys that hold <code>${</code>, at the second, naming both and
     *         saying to write one assertion per {@code -}; if it has one beside {@code a}, {@code func} or
     *         {@code b}, at the short one, naming both; or if the value of the short one is {@code null} or left
     *         out, at the key, saying to write {@code !is null}
     */
    static YamlDocument rewrite(YamlDocument document, String origin) {
        var walk = new Walk(document, origin, new LinkedHashMap<>());
        var root = walk.suite(document.root(), "");
        return walk.rewritten().isEmpty() ? document : new YamlDocument(root, walk.positions());
    }

    /**
     * One pass over a document, rebuilding what holds an assertion.
     *
     * @param document the document
     * @param origin what to call it in an error
     * @param rewritten the pointer of each assertion rewritten, by the pointer its short key had; mutated
     */
    private record Walk(YamlDocument document, String origin, Map<String, String> rewritten) {

        /** The suite at {@code pointer}, its own short assertions and those of its sub-suites rewritten. */
        Object suite(Object node, String pointer) {
            var requests = with(node, pointer, SuiteKeys.REQUESTS, each(this::request));
            return with(requests, pointer, SuiteKeys.SUB_SUITES, each(this::suite));
        }

        private Object request(Object node, String pointer) {
            return with(
                    node,
                    pointer,
                    SuiteKeys.RESPONSE_ACTIONS,
                    (actions, at) -> with(actions, at, SuiteKeys.ASSERTIONS, each(this::assertion)));
        }

        private Object assertion(Object node, String pointer) {
            if (!(node instanceof Map<?, ?> assertion)) {
                return node;
            }
            var shortKeys = assertion.keySet().stream()
                    .map(String::valueOf)
                    .filter(key -> key.contains(TOKEN_PREFIX))
                    .toList();
            if (shortKeys.isEmpty()) {
                return node;
            }
            var shortKey = shortKeys.getFirst();
            check(assertion, shortKeys, pointer);
            rewritten.put(child(pointer, shortKey), pointer);
            var result = new LinkedHashMap<String, Object>();
            for (var entry : assertion.entrySet()) {
                var key = String.valueOf(entry.getKey());
                if (key.equals(shortKey)) {
                    result.put(SuiteKeys.A, shortKey);
                    result.put(SuiteKeys.FUNC, ShapePattern.MATCHES_SHAPE);
                    result.put(SuiteKeys.B, entry.getValue());
                } else {
                    result.put(key, entry.getValue());
                }
            }
            return result;
        }

        /** Refuses an assertion whose short form is not the only one, is not alone, or expects nothing. */
        private void check(Map<?, ?> assertion, List<String> shortKeys, String pointer) {
            var shortKey = shortKeys.getFirst();
            if (shortKeys.size() > 1) {
                var second = shortKeys.get(1);
                throw LoaderErrors.at(
                        origin,
                        document,
                        child(pointer, second),
                        "'" + second + "' beside '" + shortKey + "' would be a second assertion; write one assertion"
                                + " per '-'");
            }
            for (var key : STANDS_FOR) {
                if (assertion.containsKey(key)) {
                    throw LoaderErrors.at(
                            origin,
                            document,
                            child(pointer, shortKey),
                            "'" + shortKey + "' stands for " + STANDS_FOR + ", so '" + key + "' cannot be beside it");
                }
            }
            if (assertion.get(shortKey) == null) {
                throw LoaderErrors.at(
                        origin,
                        document,
                        child(pointer, shortKey),
                        "'" + shortKey + "' has no expected value; to expect null, write '" + ShapePattern.Kind.IS.tag()
                                + " null'");
            }
        }

        /** The document's index, with what was under each short key now under what replaced it. */
        SourceIndex positions() {
            // Sorted, so that what is under a key is one range, and moving it does not search the whole index.
            var positions = new TreeMap<>(document.positions().asMap());
            for (var entry : rewritten.entrySet()) {
                var from = entry.getKey();
                var assertion = entry.getValue();
                var position = positions.remove(from);
                if (position != null) {
                    for (var key : STANDS_FOR) {
                        positions.put(child(assertion, key), position);
                    }
                }
                // '0' follows '/', so this range holds exactly the pointers under the key.
                var under = positions.subMap(from + "/", from + "0");
                var moved = new LinkedHashMap<String, SourcePosition>();
                for (var value : under.entrySet()) {
                    moved.put(
                            child(assertion, SuiteKeys.B) + value.getKey().substring(from.length()), value.getValue());
                }
                under.clear();
                positions.putAll(moved);
            }
            return new SourceIndex(positions);
        }

        /** {@code node} with the value under {@code key} rewritten, or as it is if it has none. */
        private static Object with(
                Object node, String pointer, String key, BiFunction<Object, String, Object> rewriting) {
            if (!(node instanceof Map<?, ?> map) || !map.containsKey(key)) {
                return node;
            }
            var result = new LinkedHashMap<Object, Object>(map);
            result.put(key, rewriting.apply(map.get(key), child(pointer, key)));
            return result;
        }

        /** Rewrites each item of a list, and leaves anything else as it is. */
        private static BiFunction<Object, String, Object> each(BiFunction<Object, String, Object> rewriting) {
            return (node, pointer) -> {
                if (!(node instanceof List<?> list)) {
                    return node;
                }
                var result = new ArrayList<>();
                for (var i = 0; i < list.size(); i++) {
                    result.add(rewriting.apply(list.get(i), pointer + "/" + i));
                }
                return result;
            };
        }

        private static String child(String pointer, String key) {
            return pointer + "/" + JacksonUtils.pointerToken(key);
        }
    }
}
