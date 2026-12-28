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

import static dev.pbroman.brat.core.util.Constants.IS_ARRAY;
import static dev.pbroman.brat.core.util.Constants.IS_BOOLEAN;
import static dev.pbroman.brat.core.util.Constants.IS_INTEGER;
import static dev.pbroman.brat.core.util.Constants.IS_NUMBER;
import static dev.pbroman.brat.core.util.Constants.IS_OBJECT;
import static dev.pbroman.brat.core.util.Constants.IS_STRING;
import static dev.pbroman.brat.core.util.Constants.TYPE_CONDITION;

/**
 * Core resolver for "what kind of JSON value is this": {@code isString}, {@code isNumber}, {@code isInteger},
 * {@code isBoolean}, {@code isObject} and {@code isArray}.
 * <p>
 * Each judges {@code a} alone, takes no {@code b} and no {@code args}, and answers for a value of any kind
 * rather than failing on some. <strong>They are strict</strong>: the text {@code "42"} is a string and no number,
 * and the text {@code "true"} no boolean. {@code isInteger} holds for a number without a fractional part, however
 * it is written: {@code 1}, {@code 1.0} and {@code 1e3}, but not {@code 1.5}. It also
 * holds for one too large for a {@code double}, which a response's {@code 1e400} is read as. {@code isObject} and
 * {@code isArray} say nothing about what is inside.
 */
public final class TypeConditionResolverRule extends AbstractConditionResolverRule {

    /**
     * Constructs the type condition rule with its funcs.
     */
    public TypeConditionResolverRule() {
        super(coreFuncs());
    }

    private static Map<String, ConditionFunc> coreFuncs() {
        var funcs = new HashMap<String, ConditionFunc>();
        funcs.put(IS_STRING, ConditionFunc.of((a, b, args) -> a instanceof String));
        funcs.put(IS_NUMBER, ConditionFunc.of((a, b, args) -> a instanceof Number));
        funcs.put(IS_INTEGER, ConditionFunc.of((a, b, args) -> a instanceof Number number && isWhole(number)));
        funcs.put(IS_BOOLEAN, ConditionFunc.of((a, b, args) -> a instanceof Boolean));
        funcs.put(IS_OBJECT, ConditionFunc.of((a, b, args) -> a instanceof Map));
        funcs.put(IS_ARRAY, ConditionFunc.of((a, b, args) -> a instanceof List));
        return funcs;
    }

    private static boolean isWhole(Number number) {
        if (number instanceof Double value && value.isInfinite()) {
            return true;
        }
        return new BigDecimal(number.toString()).stripTrailingZeros().scale() <= 0;
    }

    @Override
    protected String category() {
        return TYPE_CONDITION;
    }

    @Override
    protected List<String> ignoreBNullCheck() {
        return List.of(IS_STRING, IS_NUMBER, IS_INTEGER, IS_BOOLEAN, IS_OBJECT, IS_ARRAY);
    }
}
