/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionPredicate;
import dev.pbroman.brat.core.data.Condition;

import static dev.pbroman.brat.core.util.Constants.ARG_MAX;
import static dev.pbroman.brat.core.util.Constants.ARG_MIN;
import static dev.pbroman.brat.core.util.Constants.ARG_OFFSET;
import static dev.pbroman.brat.core.util.Constants.BETWEEN;
import static dev.pbroman.brat.core.util.Constants.CLOSE_TO;
import static dev.pbroman.brat.core.util.Constants.EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.GREATER_THAN;
import static dev.pbroman.brat.core.util.Constants.GREATER_THAN_OR_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.LESS_THAN;
import static dev.pbroman.brat.core.util.Constants.LESS_THAN_OR_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.NUMBER_CONDITION;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_GREATER_THAN;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_GREATER_THAN_OR_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_LESS_THAN;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_LESS_THAN_OR_EQUAL_TO;

/**
 * Core resolver for number conditions.
 */
public final class NumberConditionResolverRule extends AbstractConditionResolverRule {

    /**
     * Constructs the number condition rule with its funcs.
     */
    public NumberConditionResolverRule() {
        super(coreFuncs());
    }

    private static Map<String, ConditionFunc> coreFuncs() {
        var funcs = new HashMap<String, ConditionFunc>();
        ConditionPredicate equalTo = (a, b, args) -> parse(a).compareTo(parse(b)) == 0;
        ConditionPredicate greaterThan = (a, b, args) -> parse(a).compareTo(parse(b)) > 0;
        ConditionPredicate lessThan = (a, b, args) -> parse(a).compareTo(parse(b)) < 0;
        ConditionPredicate greaterOrEqual = (a, b, args) -> parse(a).compareTo(parse(b)) >= 0;
        ConditionPredicate lessOrEqual = (a, b, args) -> parse(a).compareTo(parse(b)) <= 0;
        funcs.put(EQUAL_TO, ConditionFunc.of(equalTo));
        funcs.put(SYMBOL_EQUAL_TO, ConditionFunc.of(equalTo));
        funcs.put(GREATER_THAN, ConditionFunc.of(greaterThan));
        funcs.put(SYMBOL_GREATER_THAN, ConditionFunc.of(greaterThan));
        funcs.put(LESS_THAN, ConditionFunc.of(lessThan));
        funcs.put(SYMBOL_LESS_THAN, ConditionFunc.of(lessThan));
        funcs.put(GREATER_THAN_OR_EQUAL_TO, ConditionFunc.of(greaterOrEqual));
        funcs.put(SYMBOL_GREATER_THAN_OR_EQUAL_TO, ConditionFunc.of(greaterOrEqual));
        funcs.put(LESS_THAN_OR_EQUAL_TO, ConditionFunc.of(lessOrEqual));
        funcs.put(SYMBOL_LESS_THAN_OR_EQUAL_TO, ConditionFunc.of(lessOrEqual));
        funcs.put(
                BETWEEN,
                ConditionFunc.of(
                        (a, b, args) -> {
                            var value = parse(a);
                            return value.compareTo(parse(requiredArg(args, NUMBER_CONDITION, BETWEEN, ARG_MIN))) >= 0
                                    && value.compareTo(parse(requiredArg(args, NUMBER_CONDITION, BETWEEN, ARG_MAX)))
                                            <= 0;
                        },
                        ARG_MIN,
                        ARG_MAX));
        funcs.put(
                CLOSE_TO,
                ConditionFunc.of(
                        (a, b, args) -> parse(a).subtract(parse(b))
                                        .abs()
                                        .compareTo(parse(requiredArg(args, NUMBER_CONDITION, CLOSE_TO, ARG_OFFSET)))
                                <= 0,
                        ARG_OFFSET));
        return funcs;
    }

    /**
     * Parses as an exact decimal rather than a binary double. Every value reaches BRAT as text, so
     * there is no precision to recover by going through {@code double} — and plenty to lose: as
     * doubles {@code |0.51 - 0.5|} is {@code 0.010000000000000009}, which would make
     * {@code isCloseTo} with a {@code 0.01} offset reject the very comparison it was written for.
     * <p>
     * Comparison is always {@link BigDecimal#compareTo}, never {@link BigDecimal#equals}, so
     * {@code 1.50} and {@code 1.5} are equal despite differing in scale.
     * <p>
     * Stricter than {@code Double.valueOf} in one way that matters: {@code NaN} and {@code Infinity}
     * are not decimals, so a condition over them is declined and falls through to the string rule.
     */
    private static BigDecimal parse(Object value) {
        return new BigDecimal(String.valueOf(value).trim());
    }

    @Override
    protected String category() {
        return NUMBER_CONDITION;
    }

    @Override
    public int priority() {
        return 20;
    }

    /**
     * {@code isBetween} carries its bounds in {@code params}, so it has no {@code b} to check.
     */
    @Override
    protected List<String> ignoreBNullCheck() {
        return List.of(BETWEEN);
    }

    @Override
    protected boolean accepts(Condition condition, String function) {
        return isNumber(condition.getA()) && (condition.getB() == null || isNumber(condition.getB()));
    }

    private static boolean isNumber(Object value) {
        try {
            parse(value);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
