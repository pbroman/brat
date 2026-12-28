/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.FuncName;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.util.Constants.TOKEN_PREFIX;

/**
 * The rules an expanded suite document's patterns must satisfy: where one may stand, and what each may hold.
 * <p>
 * Checked on the tree rather than on the bound suite, since binding a request definition would send a pattern
 * as data or lose it, and checked after expansion, since a template's arg may supply a pattern, its content or
 * the func it stands under.
 */
final class ShapePatternChecks {

    /** What a message calls the pattern whose content has rules of its own. */
    private static final String IS = "'" + ShapePattern.Kind.IS.tag() + "'";

    private ShapePatternChecks() {
        // static helpers only
    }

    /**
     * Checks every {@link ShapePattern} in {@code document}, throwing at the first, in document order, that breaks
     * a rule. A document without shapes and patterns passes, whatever else is wrong with it.
     * <p>
     * <strong>Where a pattern may stand.</strong> In the {@code b} of a condition whose {@code func} is
     * {@value ShapePattern#MATCHES_SHAPE}, at any depth, {@code b} itself included. The func counts in every
     * spelling that reaches it ({@code MatchesShape}, {@code !matchesShape}, {@code notMatchesShape}). The
     * conditions are these, and nothing else that looks like one, such as a request body holding {@code func} and
     * {@code b}:
     * <ul>
     *   <li>the {@code skipCondition} of a suite, a sub-suite at any depth or a request;</li>
     *   <li>a request's {@code flowControl.repeatUntil.condition};</li>
     *   <li>each of a request's {@code responseActions.assertions}, and each link of its {@code chain}, by the
     *       link's own func.</li>
     * </ul>
     * <strong>What each kind holds:</strong>
     * <ul>
     *   <li>{@code !is}: a func, or a list of at least one. A func is its name, as text that is not blank and
     *       holds no <code>${</code>, or a mapping of {@code func}, that same name, and optionally {@code args}:
     *       a mapping whose values are text, numbers or booleans. A mapping takes no other key;</li>
     *   <li>{@code !any}: nothing;</li>
     *   <li>{@code !each}: a list of exactly one entry, of any shape;</li>
     *   <li>{@code !oneOf}: a list of at least one entry, each of any shape.</li>
     * </ul>
     * <strong>A shape names a field once</strong>: no mapping in one holds both {@code nickname} and
     * {@code nickname?}, whether the shape holds patterns or not. The {@code args} of an {@code !is} are no
     * fields, and may.
     * <p>
     * Whether a func exists, and takes the {@code args} given, is not checked.
     *
     * @param document the expanded document, with no {@code !remove} and no unquoted placeholder left; must not be
     *        {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @throws BratException at a pattern standing anywhere else, naming its tag and saying that only the
     *         {@code b} of {@value ShapePattern#MATCHES_SHAPE} takes one; or at one whose content breaks its
     *         kind's rule, naming its tag and what it takes; or at the second of two keys naming one field, naming
     *         both. Placed as {@link LoaderErrors#at} places one: at the
     *         pattern, or for a wrong key or value inside an {@code !is} mapping or list, at that
     */
    static void check(YamlDocument document, String origin) {
        var shapes = new HashSet<String>();
        shapesInSuite(document.root(), "", shapes);
        new Check(document, origin, shapes).node(document.root(), "", false);
    }

    /** Collects the pointer of every {@code b} in the suite at {@code pointer}, and under it, that is a shape. */
    private static void shapesInSuite(Object node, String pointer, Set<String> into) {
        if (!(node instanceof Map<?, ?> suite)) {
            return;
        }
        shapeInCondition(suite.get(SuiteKeys.SKIP_CONDITION), pointer + "/" + SuiteKeys.SKIP_CONDITION, into);
        var requests = listAt(suite, SuiteKeys.REQUESTS);
        for (var i = 0; i < requests.size(); i++) {
            shapesInRequest(requests.get(i), pointer + "/" + SuiteKeys.REQUESTS + "/" + i, into);
        }
        var subSuites = listAt(suite, SuiteKeys.SUB_SUITES);
        for (var i = 0; i < subSuites.size(); i++) {
            shapesInSuite(subSuites.get(i), pointer + "/" + SuiteKeys.SUB_SUITES + "/" + i, into);
        }
    }

    private static void shapesInRequest(Object node, String pointer, Set<String> into) {
        if (!(node instanceof Map<?, ?> request)) {
            return;
        }
        shapeInCondition(request.get(SuiteKeys.SKIP_CONDITION), pointer + "/" + SuiteKeys.SKIP_CONDITION, into);
        if (request.get(SuiteKeys.FLOW_CONTROL) instanceof Map<?, ?> flowControl
                && flowControl.get(SuiteKeys.REPEAT_UNTIL) instanceof Map<?, ?> repeatUntil) {
            shapeInCondition(
                    repeatUntil.get(SuiteKeys.CONDITION),
                    pointer + "/" + SuiteKeys.FLOW_CONTROL + "/" + SuiteKeys.REPEAT_UNTIL + "/" + SuiteKeys.CONDITION,
                    into);
        }
        if (request.get(SuiteKeys.RESPONSE_ACTIONS) instanceof Map<?, ?> actions) {
            var assertions = listAt(actions, SuiteKeys.ASSERTIONS);
            for (var i = 0; i < assertions.size(); i++) {
                shapesInAssertion(
                        assertions.get(i),
                        pointer + "/" + SuiteKeys.RESPONSE_ACTIONS + "/" + SuiteKeys.ASSERTIONS + "/" + i,
                        into);
            }
        }
    }

    private static void shapesInAssertion(Object node, String pointer, Set<String> into) {
        shapeInCondition(node, pointer, into);
        if (node instanceof Map<?, ?> assertion) {
            var links = listAt(assertion, SuiteKeys.CHAIN);
            for (var i = 0; i < links.size(); i++) {
                shapeInCondition(links.get(i), pointer + "/" + SuiteKeys.CHAIN + "/" + i, into);
            }
        }
    }

    private static void shapeInCondition(Object node, String pointer, Set<String> into) {
        if (node instanceof Map<?, ?> condition
                && condition.get(SuiteKeys.FUNC) instanceof String func
                && FuncName.parse(func).names(ShapePattern.MATCHES_SHAPE)) {
            into.add(pointer + "/" + SuiteKeys.B);
        }
    }

    /** The list under {@code key}, or an empty one for a value of any other kind, which binding reports. */
    private static List<?> listAt(Map<?, ?> map, String key) {
        return map.get(key) instanceof List<?> list ? list : List.of();
    }

    /**
     * One pass over a document's tree, in document order.
     *
     * @param document the document
     * @param origin what to call it in an error
     * @param shapes the pointers a shape begins at
     */
    private record Check(YamlDocument document, String origin, Set<String> shapes) {

        /** Checks each pattern at or under {@code pointer}; {@code inShape} when a shape holds that value. */
        void node(Object node, String pointer, boolean inShape) {
            var allowed = inShape || shapes.contains(pointer);
            switch (node) {
                case ShapePattern pattern -> {
                    if (!allowed) {
                        throw error(
                                pointer,
                                "'" + pattern.kind().tag() + "' is a pattern, and only the '" + SuiteKeys.B + "' of '"
                                        + ShapePattern.MATCHES_SHAPE + "' takes one");
                    }
                    content(pattern, pointer);
                    if (pattern.kind() != ShapePattern.Kind.IS) {
                        node(pattern.content(), pointer, true);
                    }
                }
                case Map<?, ?> map -> {
                    if (allowed) {
                        fieldsNamedOnce(map, pointer);
                    }
                    for (var entry : map.entrySet()) {
                        node(entry.getValue(), child(pointer, entry.getKey()), allowed);
                    }
                }
                case List<?> list -> {
                    for (var i = 0; i < list.size(); i++) {
                        node(list.get(i), pointer + "/" + i, allowed);
                    }
                }
                case null, default -> {
                    // a plain value
                }
            }
        }

        /** Checks that no two keys of a shape's mapping name one field, one of them as optional. */
        private void fieldsNamedOnce(Map<?, ?> shape, String pointer) {
            var fields = new HashSet<String>();
            for (var key : shape.keySet()) {
                var field = ShapePattern.fieldOf(String.valueOf(key));
                if (!fields.add(field)) {
                    throw error(
                            child(pointer, key),
                            "'" + field + "' and '" + field + ShapePattern.OPTIONAL_SUFFIX
                                    + "' name the same field, which a shape may do only once");
                }
            }
        }

        /** Checks what one pattern holds, but not the patterns inside it. */
        private void content(ShapePattern pattern, String pointer) {
            var content = pattern.content();
            var size = content instanceof List<?> list ? list.size() : 0;
            var expected =
                    switch (pattern.kind()) {
                        case IS -> {
                            funcs(content, pointer);
                            yield null;
                        }
                        case ANY -> content == null ? null : "nothing after it";
                        case EACH -> size == 1 ? null : "a list of exactly one entry, which every element must match";
                        case ONE_OF -> size > 0 ? null : "a list of at least one entry";
                    };
            if (expected != null) {
                throw error(pointer, "'" + pattern.kind().tag() + "' takes " + expected);
            }
        }

        /** Checks what an {@code !is} holds: one func, or a list of at least one. */
        private void funcs(Object content, String pointer) {
            if (content instanceof List<?> funcs && !funcs.isEmpty()) {
                for (var i = 0; i < funcs.size(); i++) {
                    func(funcs.get(i), pointer + "/" + i);
                }
            } else {
                func(content, pointer);
            }
        }

        /** Checks one func of an {@code !is}: a name, or a mapping of {@code func} and {@code args}. */
        private void func(Object func, String pointer) {
            if (!(func instanceof Map<?, ?> map)) {
                if (!isFuncName(func)) {
                    throw error(
                            pointer,
                            IS + " takes the name of a func, a mapping of '" + ShapePattern.FUNC_KEY + "' and '"
                                    + ShapePattern.ARGS_KEY + "', or a list of those; a name holds no '" + TOKEN_PREFIX
                                    + "'");
                }
                return;
            }
            for (var key : map.keySet()) {
                if (!ShapePattern.FUNC_KEY.equals(key) && !ShapePattern.ARGS_KEY.equals(key)) {
                    throw error(
                            child(pointer, key),
                            "Unknown key '" + key + "' in " + IS + ", which takes '" + ShapePattern.FUNC_KEY + "' and '"
                                    + ShapePattern.ARGS_KEY + "'");
                }
            }
            if (!isFuncName(map.get(ShapePattern.FUNC_KEY))) {
                throw error(
                        map.containsKey(ShapePattern.FUNC_KEY) ? child(pointer, ShapePattern.FUNC_KEY) : pointer,
                        IS + " needs a '" + ShapePattern.FUNC_KEY + "': the name of a func, with no '" + TOKEN_PREFIX
                                + "' in it");
            }
            if (map.containsKey(ShapePattern.ARGS_KEY)) {
                args(map.get(ShapePattern.ARGS_KEY), child(pointer, ShapePattern.ARGS_KEY));
            }
        }

        private void args(Object node, String pointer) {
            if (!(node instanceof Map<?, ?> args)) {
                throw error(pointer, "'" + ShapePattern.ARGS_KEY + "' in " + IS + " must be a mapping");
            }
            for (var arg : args.entrySet()) {
                var value = arg.getValue();
                if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                    throw error(
                            child(pointer, arg.getKey()),
                            "The argument '" + arg.getKey() + "' in " + IS + " must be text, a number or a boolean");
                }
            }
        }

        private static boolean isFuncName(Object value) {
            return value instanceof String name && !name.isBlank() && !name.contains(TOKEN_PREFIX);
        }

        private static String child(String pointer, Object key) {
            return pointer + "/" + JacksonUtils.pointerToken(String.valueOf(key));
        }

        private BratException error(String pointer, String message) {
            return LoaderErrors.at(origin, document, pointer, message);
        }
    }
}
