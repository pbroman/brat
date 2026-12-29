/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import dev.pbroman.brat.core.api.resolver.ConditionResolver;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.api.resolver.Difference.Missing;
import dev.pbroman.brat.core.api.resolver.Difference.NotEqual;
import dev.pbroman.brat.core.api.resolver.Difference.NotMet;
import dev.pbroman.brat.core.api.resolver.Difference.Unexpected;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.FuncName;
import dev.pbroman.brat.core.util.FailureMessages;
import dev.pbroman.brat.core.util.JsonPathUtils;
import dev.pbroman.brat.core.util.Require;
import org.apache.commons.lang3.Strings;

import static dev.pbroman.brat.core.api.util.ArgsUtils.rejectUnknownArgs;
import static dev.pbroman.brat.core.util.Constants.IS_NULL;

/**
 * Compares values with shapes, as {@link ShapeConditionResolverRule} documents it.
 */
final class ShapeMatcher {

    private static final String AN_OBJECT = "an object";
    private static final String AN_ARRAY = "an array";

    private final ConditionResolver valueFuncs;
    private final boolean ignoreUnknown;

    /**
     * Constructs a matcher.
     *
     * @param valueFuncs what answers the value funcs, those an {@code !is} names; must not be {@code null}
     * @param ignoreUnknown whether fields a shape does not mention are let through
     */
    ShapeMatcher(ConditionResolver valueFuncs, boolean ignoreUnknown) {
        this.valueFuncs = valueFuncs;
        this.ignoreUnknown = ignoreUnknown;
    }

    /**
     * Compares a value with a shape.
     *
     * @param shape the shape, its patterns holding what the loader accepts
     * @param value the value; may be {@code null}
     * @return every difference, in the order the rule documents; empty exactly when the value matches; never
     *         {@code null}
     * @throws BratException if a value func throws, its message led by the path of the value
     */
    List<Difference> differences(Object shape, Object value) {
        return compare(shape, value, JsonPathUtils.ROOT);
    }

    private List<Difference> compare(Object shape, Object value, String path) {
        return switch (shape) {
            case ShapePattern pattern -> comparePattern(pattern, value, path);
            case Map<?, ?> fields -> compareObject(fields, value, path);
            case List<?> entries -> compareArray(entries, value, path);
            case null, default -> sameValue(shape, value) ? List.of() : List.of(new NotEqual(path, shape, value));
        };
    }

    private static boolean sameValue(Object expected, Object actual) {
        // A number too large for a double was read as infinite, and equals no number written in a shape.
        if (expected instanceof Number && actual instanceof Number && isFinite(expected) && isFinite(actual)) {
            return new BigDecimal(expected.toString()).compareTo(new BigDecimal(actual.toString())) == 0;
        }
        return Objects.equals(expected, actual);
    }

    private static boolean isFinite(Object number) {
        return !(number instanceof Double value) || Double.isFinite(value);
    }

    private List<Difference> compareObject(Map<?, ?> shape, Object value, String path) {
        if (!(value instanceof Map<?, ?> object)) {
            return List.of(new NotMet(path, AN_OBJECT, value));
        }
        var differences = new ArrayList<Difference>();
        var mentioned = new HashSet<String>();
        for (var entry : shape.entrySet()) {
            var key = String.valueOf(entry.getKey());
            var field = ShapePattern.fieldOf(key);
            mentioned.add(field);
            var fieldPath = JsonPathUtils.field(path, field);
            if (object.containsKey(field)) {
                differences.addAll(compare(entry.getValue(), object.get(field), fieldPath));
            } else if (field.equals(key)) {
                differences.add(new Missing(fieldPath));
            }
        }
        if (!ignoreUnknown) {
            for (var key : object.keySet()) {
                var field = String.valueOf(key);
                if (!mentioned.contains(field)) {
                    differences.add(new Unexpected(JsonPathUtils.field(path, field)));
                }
            }
        }
        return differences;
    }

    private List<Difference> compareArray(List<?> shape, Object value, String path) {
        if (!(value instanceof List<?> array)) {
            return List.of(new NotMet(path, AN_ARRAY, value));
        }
        var differences = new ArrayList<Difference>();
        for (var i = 0; i < Math.max(shape.size(), array.size()); i++) {
            var elementPath = JsonPathUtils.element(path, i);
            if (i >= array.size()) {
                differences.add(new Missing(elementPath));
            } else if (i >= shape.size()) {
                differences.add(new Unexpected(elementPath));
            } else {
                differences.addAll(compare(shape.get(i), array.get(i), elementPath));
            }
        }
        return differences;
    }

    private List<Difference> comparePattern(ShapePattern pattern, Object value, String path) {
        return switch (pattern.kind()) {
            case ANY -> List.of();
            case EACH -> compareEach(entries(pattern).getFirst(), value, path);
            case ONE_OF -> compareOneOf(entries(pattern), value, path);
            case IS -> compareIs(valueFuncs(pattern), value, path);
        };
    }

    private List<Difference> compareEach(Object entry, Object value, String path) {
        if (!(value instanceof List<?> array)) {
            return List.of(new NotMet(path, AN_ARRAY, value));
        }
        var differences = new ArrayList<Difference>();
        for (var i = 0; i < array.size(); i++) {
            differences.addAll(compare(entry, array.get(i), JsonPathUtils.element(path, i)));
        }
        return differences;
    }

    private List<Difference> compareOneOf(List<?> entries, Object value, String path) {
        for (var entry : entries) {
            if (compare(entry, value, path).isEmpty()) {
                return List.of();
            }
        }
        return List.of(new NotMet(path, oneOfInShort(entries), value));
    }

    private List<Difference> compareIs(List<ValueFunc> funcs, Object value, String path) {
        for (var func : funcs) {
            var differences = ask(func, value, path);
            if (!differences.isEmpty()) {
                return differences;
            }
        }
        return List.of();
    }

    /** Asks one value func about a value, or answers for it where null is concerned. */
    private List<Difference> ask(ValueFunc func, Object value, String path) {
        var name = FuncName.parse(func.name());
        try {
            if (name.names(IS_NULL)) {
                rejectUnknownArgs(func.args(), "the func '" + IS_NULL + "'");
                return (value == null) == name.negated() ? notMet(func, value, path) : List.of();
            }
            if (value == null) {
                return notMet(func, null, path);
            }
            var result = valueFuncs.resolve(new Condition(func.name(), value, func.requiredB(), func.requiredArgs()));
            if (result.passed()) {
                return List.of();
            }
            return result.differences().isEmpty() ? notMet(func, value, path) : below(path, result.differences());
        } catch (BratException e) {
            throw new BratException(path + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new BratException(path + ": " + FailureMessages.causeOf(e, "The func '" + func.name() + "'"), e);
        }
    }

    /** Built only for a value that fails: writing out what a func compares with can cost more than asking it. */
    private static List<Difference> notMet(ValueFunc func, Object value, String path) {
        return List.of(new NotMet(path, func.toString(), value));
    }

    /** The differences a value func reported, whose paths begin at the value it was given, as seen from {@code a}. */
    private static List<Difference> below(String path, List<Difference> differences) {
        var moved = new ArrayList<Difference>();
        for (var difference : differences) {
            var movedPath = path + Strings.CS.removeStart(difference.path(), JsonPathUtils.ROOT);
            moved.add(
                    switch (difference) {
                        case NotEqual it -> new NotEqual(movedPath, it.expected(), it.actual());
                        case NotMet it -> new NotMet(movedPath, it.expectation(), it.actual());
                        case Missing it -> new Missing(movedPath);
                        case Unexpected it -> new Unexpected(movedPath);
                    });
        }
        return moved;
    }

    private static String oneOfInShort(List<?> entries) {
        return entries.stream().map(ShapeMatcher::inShort).collect(Collectors.joining(", ", "one of ", ""));
    }

    /** A shape in a few words. Text is quoted but not escaped, so that a secret in it is still found and masked. */
    private static String inShort(Object shape) {
        return switch (shape) {
            case ShapePattern pattern ->
                switch (pattern.kind()) {
                    case ANY -> pattern.toString();
                    case EACH -> AN_ARRAY;
                    case ONE_OF -> oneOfInShort(entries(pattern));
                    case IS ->
                        valueFuncs(pattern).stream().map(ValueFunc::toString).collect(Collectors.joining(" and "));
                };
            case Map<?, ?> fields -> AN_OBJECT;
            case List<?> entries -> AN_ARRAY;
            case String text -> "\"" + text + "\"";
            case BigDecimal number -> number.toPlainString();
            case null, default -> String.valueOf(shape);
        };
    }

    /** A value a func compares with. As in {@link #inShort}, text is quoted but not escaped. */
    private static String inFull(Object value) {
        return switch (value) {
            case Map<?, ?> map ->
                map.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + inFull(entry.getValue()))
                        .collect(Collectors.joining(", ", "{", "}"));
            case List<?> list -> list.stream().map(ShapeMatcher::inFull).collect(Collectors.joining(", ", "[", "]"));
            case null, default -> inShort(value);
        };
    }

    private static List<?> entries(ShapePattern pattern) {
        return (List<?>) pattern.content();
    }

    private static List<ValueFunc> valueFuncs(ShapePattern pattern) {
        var content = pattern.content();
        return content instanceof List<?> list
                ? list.stream().map(ValueFunc::of).toList()
                : List.of(ValueFunc.of(content));
    }

    /**
     * One func an {@code !is} names.
     *
     * @param name its name as written
     * @param hasB whether it was given something to compare with
     * @param b what it compares with; {@code null} for nothing, and for a token that resolved to {@code null}
     * @param args its arguments as text; one that resolved to {@code null} is held as {@code null}
     */
    private record ValueFunc(String name, boolean hasB, Object b, Map<String, String> args) {

        /** Reads a func's name, or a mapping in the short form or the long one. */
        static ValueFunc of(Object written) {
            if (!(written instanceof Map<?, ?> map)) {
                return new ValueFunc((String) written, false, null, Map.of());
            }
            if (!ShapePattern.isLongForm(map)) {
                var only = map.entrySet().iterator().next();
                return new ValueFunc(String.valueOf(only.getKey()), true, only.getValue(), Map.of());
            }
            var args = new LinkedHashMap<String, String>();
            if (map.get(ShapePattern.ARGS_KEY) instanceof Map<?, ?> writtenArgs) {
                for (var arg : writtenArgs.entrySet()) {
                    args.put(String.valueOf(arg.getKey()), Objects.toString(arg.getValue(), null));
                }
            }
            return new ValueFunc(
                    (String) map.get(ShapePattern.FUNC_KEY),
                    map.containsKey(ShapePattern.B_KEY),
                    map.get(ShapePattern.B_KEY),
                    args);
        }

        /** What it compares with, {@code null} if it was given nothing; one that resolved to null is an error. */
        Object requiredB() {
            if (hasB) {
                Require.nonNull(b, String.format("What the func '%s' compares with resolved to null", name));
            }
            return b;
        }

        /** The arguments, once each is known to have a value. */
        Map<String, String> requiredArgs() {
            for (var arg : args.entrySet()) {
                Require.nonNull(arg.getValue(), "The argument '" + arg.getKey() + "' has no value");
            }
            return args;
        }

        @Override
        public String toString() {
            var written = ShapePattern.Kind.IS.tag() + " " + name + (hasB ? " " + inFull(b) : "");
            return args.isEmpty() ? written : written + " " + args;
        }
    }
}
