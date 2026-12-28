/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TypeConditionResolverRuleTest {

    private static final List<String> FUNCS =
            List.of("isString", "isNumber", "isInteger", "isBoolean", "isObject", "isArray");

    private final TypeConditionResolverRule rule = new TypeConditionResolverRule();

    static Stream<Arguments> values() {
        return Stream.of(
                Arguments.of("x", List.of("isString")),
                Arguments.of("", List.of("isString")),
                Arguments.of("42", List.of("isString")),
                Arguments.of("true", List.of("isString")),
                Arguments.of(42, List.of("isNumber", "isInteger")),
                Arguments.of(1.0, List.of("isNumber", "isInteger")),
                Arguments.of(new BigDecimal("1E+3"), List.of("isNumber", "isInteger")),
                Arguments.of(new BigDecimal("0.00"), List.of("isNumber", "isInteger")),
                Arguments.of(1.5, List.of("isNumber")),
                Arguments.of(true, List.of("isBoolean")),
                Arguments.of(Map.of(), List.of("isObject")),
                Arguments.of(List.of(1), List.of("isArray")));
    }

    @ParameterizedTest
    @MethodSource("values")
    void resolve_holdsForExactlyTheFuncsOfTheValuesKind(Object value, List<String> expected) {
        // when
        var holding = FUNCS.stream()
                .filter(func ->
                        rule.resolve(new Condition(func, value)).orElseThrow().passed())
                .toList();

        // then
        assertThat(holding).isEqualTo(expected);
    }

    @Test
    void resolve_takesNoArgs() {
        // when / then
        assertThatThrownBy(() -> rule.resolve(new Condition("isString", "x", null, Map.of("min", "1"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("takes no args");
    }

    @Test
    void resolve_takesANumberTooLargeForADoubleForAnInteger() {
        // when / then
        assertThat(rule.resolve(new Condition("isInteger", Double.POSITIVE_INFINITY))
                        .orElseThrow()
                        .passed())
                .isTrue();
    }
}
