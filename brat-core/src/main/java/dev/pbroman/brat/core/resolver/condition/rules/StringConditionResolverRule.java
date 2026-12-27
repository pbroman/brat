/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.resolver.ConditionCheck;
import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionPredicate;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.HttpHeaderUtils;
import org.apache.commons.lang3.Strings;

import static dev.pbroman.brat.core.util.Constants.ARG_MAX;
import static dev.pbroman.brat.core.util.Constants.ARG_MIN;
import static dev.pbroman.brat.core.util.Constants.CONTAINS;
import static dev.pbroman.brat.core.util.Constants.CONTAINS_IGNORING_CASE;
import static dev.pbroman.brat.core.util.Constants.ENDS_WITH;
import static dev.pbroman.brat.core.util.Constants.EQUALS;
import static dev.pbroman.brat.core.util.Constants.EQUALS_IGNORE_CASE;
import static dev.pbroman.brat.core.util.Constants.EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.EQUAL_TO_IGNORING_CASE;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE_BETWEEN;
import static dev.pbroman.brat.core.util.Constants.HAS_SIZE_GREATER_THAN;
import static dev.pbroman.brat.core.util.Constants.IS_BLANK;
import static dev.pbroman.brat.core.util.Constants.IS_EMPTY;
import static dev.pbroman.brat.core.util.Constants.IS_NULL;
import static dev.pbroman.brat.core.util.Constants.MATCHES;
import static dev.pbroman.brat.core.util.Constants.MEDIA_TYPE;
import static dev.pbroman.brat.core.util.Constants.NULL;
import static dev.pbroman.brat.core.util.Constants.STARTS_WITH;
import static dev.pbroman.brat.core.util.Constants.STRING_CONDITION;

/**
 * Core resolver for string conditions: it compares the text of its operands.
 * <p>
 * <strong>It answers only for a scalar {@code a}.</strong> For an {@code a} that is a {@link List} or a
 * {@link Map}, every func here throws a {@link BratException} naming the func and whether {@code a}
 * was a sequence or a mapping, never its content. The structural funcs that share a
 * name with a string func ({@code isEqualTo}, {@code contains}, {@code isEmpty}) are answered for a
 * structure by the JSON rule, which is offered a condition first; what reaches this rule with a
 * structure is a func only text has.
 * <p>
 * {@code isNull} is the one exception: a structure is never null, so it answers {@code false}, and
 * {@code isNotNull} {@code true}.
 * <p>
 * <strong>{@code hasSize}, {@code hasSizeGreaterThan} and {@code hasSizeBetween}</strong> count the
 * characters of the text as a reader would: in code points, so a character outside the Basic
 * Multilingual Plane, such as an emoji, is one. {@code hasSize} and {@code hasSizeGreaterThan} take the
 * size as {@code b}; {@code hasSizeBetween} takes {@code min} and {@code max} in {@code args}, both
 * inclusive, and no {@code b}. A size that is not a whole number, or an unknown or missing argument,
 * is an error.
 * <p>
 * {@code b} is not checked otherwise: it is read as text whatever it is.
 */
public final class StringConditionResolverRule extends AbstractConditionResolverRule {

    /**
     * Constructs the string condition rule with its funcs.
     */
    public StringConditionResolverRule() {
        super(coreFuncs());
    }

    private static Map<String, ConditionFunc> coreFuncs() {
        var funcs = new HashMap<String, ConditionFunc>();
        funcs.put(IS_NULL, ConditionFunc.of((a, b, args) -> NULL.equals(parse(a))));
        ConditionPredicate equalTo = (a, b, args) -> parse(a).equals(parse(b));
        ConditionPredicate equalToIgnoringCase = (a, b, args) -> parse(a).equalsIgnoreCase(parse(b));
        funcs.put(EQUAL_TO, ConditionFunc.of(equalTo));
        funcs.put(EQUALS, ConditionFunc.of(equalTo));
        funcs.put(EQUAL_TO_IGNORING_CASE, ConditionFunc.of(equalToIgnoringCase));
        funcs.put(EQUALS_IGNORE_CASE, ConditionFunc.of(equalToIgnoringCase));
        funcs.put(IS_BLANK, ConditionFunc.of((a, b, args) -> parse(a).isBlank()));
        funcs.put(IS_EMPTY, ConditionFunc.of((a, b, args) -> parse(a).isEmpty()));
        funcs.put(CONTAINS, ConditionFunc.of((a, b, args) -> parse(a).contains(parse(b))));
        funcs.put(CONTAINS_IGNORING_CASE, ConditionFunc.of((a, b, args) -> Strings.CI.contains(parse(a), parse(b))));
        funcs.put(
                MEDIA_TYPE,
                ConditionFunc.of((a, b, args) ->
                        HttpHeaderUtils.mediaType(parse(a)).equals(HttpHeaderUtils.mediaType(parse(b)))));
        funcs.put(STARTS_WITH, ConditionFunc.of((a, b, args) -> parse(a).startsWith(parse(b))));
        funcs.put(ENDS_WITH, ConditionFunc.of((a, b, args) -> parse(a).endsWith(parse(b))));
        funcs.put(MATCHES, ConditionFunc.of((a, b, args) -> parse(a).matches(parse(b))));
        funcs.put(HAS_SIZE, ConditionFunc.of((a, b, args) -> textSize(a) == OperandUtils.size(b)));
        funcs.put(HAS_SIZE_GREATER_THAN, ConditionFunc.of((a, b, args) -> textSize(a) > OperandUtils.size(b)));
        funcs.put(
                HAS_SIZE_BETWEEN,
                ConditionFunc.of(
                        (a, b, args) -> OperandUtils.sizeBetween(
                                textSize(a), args, subject(STRING_CONDITION, HAS_SIZE_BETWEEN)),
                        ARG_MIN,
                        ARG_MAX));

        funcs.replaceAll((name, func) ->
                IS_NULL.equals(name) ? func : new ConditionFunc(textOnly(name, func.check()), func.argKeys()));
        return funcs;
    }

    /**
     * Wraps a check so that it refuses a structured {@code a} before reading it as text.
     *
     * @param function the func's canonical name, named in the error
     * @param check the check to guard
     * @return the guarded check
     */
    private static ConditionCheck textOnly(String function, ConditionCheck check) {
        return (a, b, args) -> {
            OperandUtils.requireText(a, subject(STRING_CONDITION, function));
            return check.check(a, b, args);
        };
    }

    /**
     * The number of characters in the text of {@code value}, counted in code points.
     *
     * @param value {@code a}, a scalar
     * @return the count
     */
    private static int textSize(Object value) {
        var text = parse(value);
        return text.codePointCount(0, text.length());
    }

    private static String parse(Object value) {
        return String.valueOf(value);
    }

    @Override
    protected String category() {
        return STRING_CONDITION;
    }

    /**
     * The lowest core priority: every value has a string form, so this rule never declines and must
     * be the last of the categories to be offered a condition.
     */
    @Override
    public int priority() {
        return 10;
    }

    @Override
    protected List<String> ignoreBNullCheck() {
        return List.of(IS_NULL, IS_EMPTY, IS_BLANK, HAS_SIZE_BETWEEN);
    }
}
