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
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JsonPathUtils;

import static dev.pbroman.brat.core.util.Constants.ARG_IGNORE;
import static dev.pbroman.brat.core.util.Constants.ARG_MAX;
import static dev.pbroman.brat.core.util.Constants.ARG_MIN;
import static dev.pbroman.brat.core.util.Constants.CONTAINS;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_ANY_OF;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_EXACTLY;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_EXACTLY_IN_ANY_ORDER;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_KEY;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_ONLY;
import static dev.pbroman.brat.core.util.Constants.DOES_NOT_HAVE_DUPLICATES;
import static dev.pbroman.brat.core.util.Constants.EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE_BETWEEN;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE_GREATER_THAN;
import static dev.pbroman.brat.core.util.Constants.IS_EMPTY;
import static dev.pbroman.brat.core.util.Constants.JSON_CONDITION;
import static dev.pbroman.brat.core.util.Constants.ONE_OF;
import static dev.pbroman.brat.core.util.Constants.SORTED;
import static dev.pbroman.brat.core.util.Constants.SORTED_DESCENDING;
import static java.util.stream.Collectors.toSet;

/**
 * Core resolver for conditions over structured values — the mappings and sequences a JSONPath
 * expression or a YAML-native operand produces.
 * <p>
 * It answers only when {@code a} is a {@link Map} or a {@link List}, which is what lets it share func
 * names with the string rule: {@code contains} on text is the string rule's, {@code contains} on a
 * sequence is this one's, and the operand decides. Its priority sits above the string rule so it is
 * offered those conditions first. There are two exceptions: {@code isOneOf}, which only this rule answers
 * and which it accepts for any {@code a}, and {@code isEqualTo}, which it also accepts when only {@code b} is
 * a mapping or a sequence. A scalar never equals either, so {@code isEqualTo} is then {@code false}, whatever
 * its {@code ignore} names.
 * <p>
 * <strong>Comparison is by value.</strong> A mapping ignores key order, a sequence does not, and two
 * scalars are equal when they read the same: a number equals any number or numeric text of the same
 * value ({@code 42}, {@code "42"} and {@code 42.0} are equal), and anything else is compared by its
 * text ({@code true} equals {@code "true"}). This is what lets a {@code b} holding text, such as a value
 * taken from a header, match the numbers and booleans a JSON response parsed into. Every func here that
 * compares elements uses this one notion of equality.
 * <p>
 * <strong>{@code isEqualTo} says where the two differ</strong>, comparing field by field and element by element
 * from {@code $}, which is {@code a}. A field only {@code b} has is missing, one only {@code a} has is
 * unexpected, and a field that holds {@code null} is there. Elements are compared by position, so those of the
 * longer sequence beyond the shorter one's end are missing or unexpected. Values that are not both mappings or
 * both sequences are compared as a whole: a mapping where text was expected is one difference. The order is
 * that of {@code b}, each mapping's unexpected fields following in the order of {@code a}. A key named by
 * {@code ignore} is never reported.
 * <p>
 * It follows that <strong>text that reads as a number compares as that number</strong>: {@code "007"}
 * equals {@code "7"}, and {@code "01234"} equals {@code 1234} — the same as a scalar {@code isEqualTo},
 * which the number rule resolves by value. Where the exact text matters, a single value is checked with
 * the string rule's {@code equals}; no func here compares a sequence's elements as exact text. Mapping
 * keys are the exception: they are compared as written, so a key {@code "01"} is not the key
 * {@code "1"}. {@code containsKey} takes the text of {@code b}, so {@code b: 1} finds the key {@code "1"}.
 * <p>
 * <strong>{@code isOneOf}</strong> holds when {@code a} equals one of the elements of {@code b}, by the
 * equality above — {@code containsAnyOf} with the operands' roles swapped. A {@code b} that is not a
 * sequence is one element. An {@code a} that is itself a sequence or mapping is compared as a single
 * value against each element, never element by element. It takes no {@code args}, and a failure is
 * reported with the func the author wrote, so {@code isOneOf} never reads as a collection check on
 * {@code a}. {@code isNotOneOf} is its negation.
 * <p>
 * <strong>{@code isSorted} and {@code isSortedDescending}</strong> order a sequence by value when every
 * element is a number or numeric text, so {@code ["9", "10"]} and {@code [1, "2"]} are sorted. In any other
 * sequence the elements must be comparable with each other: texts are ordered as text, and a number beside
 * text that is not one is an error.
 * <p>
 * <strong>{@code isEmpty}</strong> holds when {@code a} is a sequence with no elements or a mapping
 * with no entries; {@code isNotEmpty} is its negation. It needs no {@code b} and ignores one given, and
 * it takes no {@code args}. For text this rule declines, and the string rule answers.
 */
public final class JsonConditionResolverRule extends AbstractConditionResolverRule {

    /**
     * Constructs the JSON condition rule with its funcs.
     */
    public JsonConditionResolverRule() {
        super(coreFuncs());
    }

    private static Map<String, ConditionFunc> coreFuncs() {
        var funcs = new HashMap<String, ConditionFunc>();
        funcs.put(
                EQUAL_TO,
                ConditionFunc.explaining(
                        (a, b, args) -> {
                            var ignored = ignoredKeys(args);
                            var differences = differences(withoutIgnored(b, ignored), withoutIgnored(a, ignored));
                            return new ConditionResult(differences.isEmpty(), differences);
                        },
                        ARG_IGNORE));
        funcs.put(CONTAINS, ConditionFunc.of((a, b, args) -> elements(a).containsAll(elements(b))));
        funcs.put(
                CONTAINS_ONLY,
                ConditionFunc.of((a, b, args) -> new HashSet<>(elements(a)).equals(new HashSet<>(elements(b)))));
        funcs.put(
                CONTAINS_ANY_OF,
                ConditionFunc.of((a, b, args) -> elements(a).stream().anyMatch(elements(b)::contains)));
        funcs.put(CONTAINS_EXACTLY, ConditionFunc.of((a, b, args) -> elements(a).equals(elements(b))));
        funcs.put(
                CONTAINS_EXACTLY_IN_ANY_ORDER,
                ConditionFunc.of((a, b, args) -> sameElements(elements(a), elements(b))));
        funcs.put(ONE_OF, ConditionFunc.of((a, b, args) -> elements(b).contains(canonical(a))));
        funcs.put(CONTAINS_KEY, ConditionFunc.of((a, b, args) -> hasKey(asMap(a), b)));
        funcs.put(HAS_SIZE, ConditionFunc.of((a, b, args) -> sizeOf(a) == OperandUtils.size(b)));
        funcs.put(HAS_SIZE_GREATER_THAN, ConditionFunc.of((a, b, args) -> sizeOf(a) > OperandUtils.size(b)));
        funcs.put(
                HAS_SIZE_BETWEEN,
                ConditionFunc.of(
                        (a, b, args) ->
                                OperandUtils.sizeBetween(sizeOf(a), args, subject(JSON_CONDITION, HAS_SIZE_BETWEEN)),
                        ARG_MIN,
                        ARG_MAX));
        funcs.put(DOES_NOT_HAVE_DUPLICATES, ConditionFunc.of((a, b, args) -> {
            var elements = elements(a);
            return new HashSet<>(elements).size() == elements.size();
        }));
        funcs.put(IS_EMPTY, ConditionFunc.of((a, b, args) -> sizeOf(a) == 0));
        funcs.put(SORTED, ConditionFunc.of((a, b, args) -> isOrdered(asList(a), true)));
        funcs.put(SORTED_DESCENDING, ConditionFunc.of((a, b, args) -> isOrdered(asList(a), false)));
        return funcs;
    }

    /**
     * Compares two values by the equality the class documents, and says where they differ.
     *
     * @param expected the value expected, of any shape
     * @param actual the value found, of any shape
     * @return the differences, in the order the class documents; empty exactly when the two are equal
     */
    private static List<Difference> differences(Object expected, Object actual) {
        var differences = new ArrayList<Difference>();
        collectDifferences(JsonPathUtils.ROOT, expected, actual, differences);
        return differences;
    }

    /**
     * Adds the differences between two values, and between everything in them, to {@code differences}.
     *
     * @param path the path of both values
     * @param expected the value expected
     * @param actual the value found
     * @param differences where to add them, mutated
     */
    private static void collectDifferences(String path, Object expected, Object actual, List<Difference> differences) {
        if (expected instanceof Map<?, ?> expectedMap && actual instanceof Map<?, ?> actualMap) {
            collectFieldDifferences(path, expectedMap, actualMap, differences);
        } else if (expected instanceof List<?> expectedList && actual instanceof List<?> actualList) {
            collectElementDifferences(path, expectedList, actualList, differences);
        } else if (!Objects.equals(canonical(expected), canonical(actual))) {
            differences.add(new Difference.NotEqual(path, expected, actual));
        }
    }

    private static void collectFieldDifferences(
            String path, Map<?, ?> expected, Map<?, ?> actual, List<Difference> differences) {
        for (var entry : expected.entrySet()) {
            var key = entry.getKey();
            var fieldPath = JsonPathUtils.field(path, String.valueOf(key));
            if (actual.containsKey(key)) {
                collectDifferences(fieldPath, entry.getValue(), actual.get(key), differences);
            } else {
                differences.add(new Difference.Missing(fieldPath));
            }
        }
        for (var key : actual.keySet()) {
            if (!expected.containsKey(key)) {
                differences.add(new Difference.Unexpected(JsonPathUtils.field(path, String.valueOf(key))));
            }
        }
    }

    private static void collectElementDifferences(
            String path, List<?> expected, List<?> actual, List<Difference> differences) {
        var inBoth = Math.min(expected.size(), actual.size());
        for (var i = 0; i < inBoth; i++) {
            collectDifferences(JsonPathUtils.element(path, i), expected.get(i), actual.get(i), differences);
        }
        for (var i = inBoth; i < expected.size(); i++) {
            differences.add(new Difference.Missing(JsonPathUtils.element(path, i)));
        }
        for (var i = inBoth; i < actual.size(); i++) {
            differences.add(new Difference.Unexpected(JsonPathUtils.element(path, i)));
        }
    }

    /**
     * The elements of {@code value} in their canonical form, ready to compare by value.
     *
     * @param value a sequence, or anything else as a single element
     * @return the canonical elements; empty for {@code null}
     */
    private static List<?> elements(Object value) {
        return asList(canonical(value));
    }

    /**
     * The form every comparison in this rule is made in, so that equality is by value across the
     * types a JSON response and a YAML operand arrive as.
     *
     * @param value any value, possibly {@code null}
     * @return {@code null} for {@code null}; for a mapping, a mapping of the same keys to the
     *         canonical values, in the same order — keys are left as they are, so two keys that differ
     *         as text never merge; for a sequence, a list of the canonical elements, in
     *         the same order; for a finite number, or for text that is a decimal number as written, one
     *         normalised text per value ({@code 42}, {@code "42"} and {@code 42.0} all become
     *         {@code "42"}); for anything else, its text
     */
    private static Object canonical(Object value) {
        return switch (value) {
            case null -> null;
            case Map<?, ?> map -> {
                var canonical = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    canonical.put(entry.getKey(), canonical(entry.getValue()));
                }
                yield canonical;
            }
            case List<?> list -> {
                var canonical = new ArrayList<>(list.size());
                for (var element : list) {
                    canonical.add(canonical(element));
                }
                yield canonical;
            }
            default -> {
                var text = String.valueOf(value);
                var decimal = decimalOrNull(text);
                yield decimal == null ? text : decimal.stripTrailingZeros().toString();
            }
        };
    }

    /**
     * Reads {@code text} as a decimal number, if it is one.
     * <p>
     * The first-character check keeps ordinary text off the exception path, which is the common case.
     *
     * @param text the text to read
     * @return the number, or {@code null} if {@code text} is not a decimal number as written — which
     *         includes {@code NaN} and {@code Infinity}, since those are not decimals
     */
    private static BigDecimal decimalOrNull(String text) {
        if (text.isEmpty()) {
            return null;
        }
        var first = text.charAt(0);
        if (!Character.isDigit(first) && first != '-' && first != '+' && first != '.') {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * The elements to compare against: a sequence as it stands, anything else as a single element,
     * so {@code b: "admin"} and {@code b: [admin, user]} both read naturally.
     */
    private static List<?> asList(Object value) {
        return switch (value) {
            case null -> List.of();
            case List<?> list -> list;
            default -> List.of(value);
        };
    }

    /**
     * Whether a mapping has a key that reads as {@code key} does.
     *
     * @param map the mapping, whose keys are text when it came from JSON
     * @param key the key as the author wrote it: text, or a number or boolean such as the {@code 1} of
     *        {@code b: 1}, which stands for its text
     * @return whether the mapping has that key
     */
    private static boolean hasKey(Map<?, ?> map, Object key) {
        return map.containsKey(String.valueOf(key));
    }

    private static Map<?, ?> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw new BratException("This function needs a mapping, but a was " + describe(value));
    }

    /**
     * Same elements in any order, counting duplicates — so {@code [a, a, b]} does not match
     * {@code [a, b, b]}. A frequency map rather than sorting, since JSON values need not be
     * comparable.
     */
    private static boolean sameElements(List<?> actual, List<?> expected) {
        return actual.size() == expected.size() && frequencies(actual).equals(frequencies(expected));
    }

    private static Map<Object, Long> frequencies(List<?> values) {
        // Counted by hand rather than with groupingBy: that collector rejects a null key, and a
        // JSON array may hold nulls.
        var counts = new HashMap<Object, Long>();
        for (var value : values) {
            counts.merge(value, 1L, Long::sum);
        }
        return counts;
    }

    private static Set<String> ignoredKeys(Map<String, String> args) {
        var ignore = args.get(ARG_IGNORE);
        if (ignore == null) {
            return Set.of();
        }
        return Arrays.stream(ignore.split(",")).map(String::trim).collect(toSet());
    }

    /**
     * A copy with the named keys removed at every depth, so a comparison can skip the fields that
     * change on every run — generated ids, timestamps.
     */
    private static Object withoutIgnored(Object value, Set<String> ignored) {
        if (ignored.isEmpty()) {
            return value;
        }
        return switch (value) {
            case Map<?, ?> map -> {
                var kept = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    if (!ignored.contains(String.valueOf(entry.getKey()))) {
                        kept.put(entry.getKey(), withoutIgnored(entry.getValue(), ignored));
                    }
                }
                yield kept;
            }
            case List<?> list -> {
                var kept = new ArrayList<>();
                for (var element : list) {
                    kept.add(withoutIgnored(element, ignored));
                }
                yield kept;
            }
            case null, default -> value;
        };
    }

    /**
     * The number of elements of a sequence or entries of a mapping.
     */
    private static int sizeOf(Object value) {
        return switch (value) {
            case List<?> list -> list.size();
            case Map<?, ?> map -> map.size();
            default ->
                throw new BratException("This function needs a sequence or a mapping, but a was " + describe(value));
        };
    }

    /**
     * Whether the elements are in order, which is vacuously true for fewer than two of them.
     */
    private static boolean isOrdered(List<?> values, boolean ascending) {
        var ordered = asNumbersIfAllAre(values);
        for (var i = 1; i < ordered.size(); i++) {
            var comparison = compare(ordered.get(i - 1), ordered.get(i));
            if (ascending ? comparison > 0 : comparison < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * The elements as numbers if every one is a number or numeric text, otherwise as they are. Decided for
     * the whole sequence, since reading only some of its texts as numbers would mix two orders.
     */
    private static List<?> asNumbersIfAllAre(List<?> values) {
        var numbers = new ArrayList<BigDecimal>(values.size());
        for (var value : values) {
            var number = decimalOrNull(String.valueOf(value));
            if (number == null) {
                return values;
            }
            numbers.add(number);
        }
        return numbers;
    }

    /**
     * Orders two JSON values.
     * <p>
     * Numbers compare numerically as exact decimals, so a sequence mixing {@code 1} and {@code 2.5}
     * — ordinary in JSON, an {@code Integer} beside a {@code Double} — orders as a reader expects
     * rather than throwing on the type difference. Anything else must be mutually {@link Comparable}.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compare(Object left, Object right) {
        if (left == null || right == null) {
            throw new BratException("A sequence holding null has no order");
        }
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return new BigDecimal(leftNumber.toString()).compareTo(new BigDecimal(rightNumber.toString()));
        }
        if (left instanceof Comparable comparable && left.getClass().isInstance(right)) {
            return comparable.compareTo(right);
        }
        throw new BratException("Cannot order " + describe(left) + " against " + describe(right));
    }

    private static String describe(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    @Override
    protected String category() {
        return JSON_CONDITION;
    }

    /**
     * Above the string rule, so a func both answer to is offered here first; below the number and
     * date rules, which decline a structure anyway.
     */
    @Override
    public int priority() {
        return 15;
    }

    /**
     * Only structures are this rule's: {@code contains} on a {@link String} belongs to the string
     * rule, and declining is what routes it there. For {@code isEqualTo} a structure on either side will do,
     * so a response that is not the structure expected is unequal to it rather than compared as text.
     */
    @Override
    protected boolean accepts(Condition condition, String function) {
        return ONE_OF.equals(function)
                || isStructure(condition.getA())
                || EQUAL_TO.equals(function) && isStructure(condition.getB());
    }

    private static boolean isStructure(Object value) {
        return value instanceof Map || value instanceof List;
    }

    /**
     * The funcs that judge {@code a} alone. Everything else needs {@code b}, which is why
     * {@code contains} with none fails loudly instead of quietly testing against nothing.
     */
    @Override
    protected List<String> ignoreBNullCheck() {
        return List.of(IS_EMPTY, HAS_SIZE_BETWEEN, DOES_NOT_HAVE_DUPLICATES, SORTED, SORTED_DESCENDING);
    }
}
