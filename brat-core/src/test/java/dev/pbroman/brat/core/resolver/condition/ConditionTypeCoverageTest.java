/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.rules.BooleanConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.DateConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.FormatConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.NumberConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.StringConditionResolverRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Funcs on operand types they once answered wrongly or not at all, through every core rule at once, so
 * each case has one pinned answer whichever rule ends up giving it.
 */
class ConditionTypeCoverageTest {

    private final ConditionResolverRuleDispatcher dispatcher = new ConditionResolverRuleDispatcher(List.of(
            new StringConditionResolverRule(),
            new NumberConditionResolverRule(),
            new BooleanConditionResolverRule(),
            new DateConditionResolverRule(),
            new FormatConditionResolverRule(),
            new JsonConditionResolverRule()));

    static Stream<Arguments> answered() {
        return Stream.of(
                // a null a is only for isNull
                Arguments.of("isNull", null, null, true),
                Arguments.of("isNotNull", null, null, false),
                // the isNot spelling of a func whose name starts with Is
                Arguments.of("isNotIsoDateTime", "2026-11-07", null, true),
                // booleans
                Arguments.of("isTrue", "TRUE", null, true),
                Arguments.of("isFalse", "false", null, true),
                // size on text
                Arguments.of("hasSize", "abc", "3", true),
                // timestamps
                Arguments.of("isBefore", "2026-11-07T10:00:00Z", "2026-11-08T10:00:00Z", true),
                Arguments.of("isPast", "2026-11-07T10:00:00Z", null, true),
                Arguments.of("isEqualTo", "2026-11-07T10:00:00Z", "2026-11-07T11:00:00+01:00", true),
                Arguments.of("equals", "2026-11-07T10:00:00Z", "2026-11-07T11:00:00+01:00", false));
    }

    @ParameterizedTest(name = "{0} a={1} b={2} -> {3}")
    @MethodSource("answered")
    void resolve_answers(String func, Object a, Object b, boolean expected) {
        // when
        var result = dispatcher.resolve(new Condition(func, a, b));

        // then
        assertThat(result).isEqualTo(expected);
    }

    static Stream<Arguments> refused() {
        return Stream.of(
                // a null a, for any func but isNull
                Arguments.of("isNotEqualTo", null, "x"),
                Arguments.of("isNotOneOf", null, List.of("a", "b")),
                Arguments.of("notContains", null, "x"),
                Arguments.of("isEqualTo", null, "x"),
                Arguments.of("isEmpty", null, null),
                Arguments.of("isNotEmpty", null, null),
                Arguments.of("isNotBlank", null, null),
                Arguments.of("isTrue", null, null),
                Arguments.of("isNotTrue", null, null),
                Arguments.of("isFalse", List.of(true), null),
                Arguments.of("isFalse", Map.of("a", 1), null),
                Arguments.of("isFalse", "banana", null),
                Arguments.of("isFalse", "", null),
                Arguments.of("isTrue", "yes", null),
                Arguments.of("isUuid", List.of("x"), null),
                Arguments.of("isNotUrl", Map.of(), null),
                Arguments.of("isBefore", "2026-11-07", "2026-11-07T10:00:00Z"));
    }

    @ParameterizedTest(name = "{0} a={1} b={2} -> error")
    @MethodSource("refused")
    void resolve_refuses(String func, Object a, Object b) {
        // when / then
        assertThatThrownBy(() -> dispatcher.resolve(new Condition(func, a, b))).isInstanceOf(BratException.class);
    }

    static Stream<Arguments> typedAndTextB() {
        return Stream.of(
                Arguments.of("isEqualTo", 200, 200),
                Arguments.of("isEqualTo", true, true),
                Arguments.of("isEqualTo", "200", 200),
                Arguments.of("equals", "200", 200),
                Arguments.of("=", 1.5, 1.5),
                Arguments.of("isGreaterThan", 3, 2),
                Arguments.of("contains", "abc1", 1),
                Arguments.of("contains", List.of(1, 2), 2),
                Arguments.of("contains", List.of(true), true),
                Arguments.of("startsWith", "42nd", 42),
                Arguments.of("matches", "7", 7),
                Arguments.of("hasSize", "abc", 3),
                Arguments.of("hasSize", List.of(1, 2), 2),
                Arguments.of("hasSizeGreaterThan", List.of(1, 2), 1),
                Arguments.of("isOneOf", 201, List.of(200, 201)),
                Arguments.of("containsExactlyInAnyOrder", List.of(1, true), List.of(true, 1)),
                Arguments.of("isEqualTo", Map.of("id", 1, "on", true), Map.of("id", 1, "on", true)),
                Arguments.of("containsKey", Map.of("1", "x"), 1));
    }

    @ParameterizedTest(name = "a={1} {0} b={2}")
    @MethodSource("typedAndTextB")
    void resolve_aNumberOrBooleanInBAnswersLikeItsText(String func, Object a, Object b) {
        // when / then
        assertThat(dispatcher.resolve(new Condition(func, a, b))).isTrue();
        assertThat(dispatcher.resolve(new Condition(func, a, asText(b)))).isTrue();
    }

    /** The value with every scalar in it as text. */
    private static Object asText(Object value) {
        return switch (value) {
            case List<?> list ->
                list.stream().map(ConditionTypeCoverageTest::asText).toList();
            case Map<?, ?> map ->
                map.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> asText(entry.getValue())));
            default -> String.valueOf(value);
        };
    }

    static Stream<Arguments> scalarAgainstAStructure() {
        return Stream.of(
                Arguments.of("Service unavailable", Map.of("name", "John")),
                Arguments.of(42, Map.of("name", "John")),
                Arguments.of(true, List.of("true")),
                Arguments.of("[a]", List.of("a")));
    }

    @ParameterizedTest(name = "a={0} b={1}")
    @MethodSource("scalarAgainstAStructure")
    void resolve_aScalarIsUnequalToAStructureWhateverIgnoreNames(Object a, Object b) {
        // given
        var args = Map.of("ignore", "id");

        // when / then
        assertThat(dispatcher.resolve(new Condition("isEqualTo", a, b))).isFalse();
        assertThat(dispatcher.resolve(new Condition("isEqualTo", a, b, args))).isFalse();
        assertThat(dispatcher.resolve(new Condition("isNotEqualTo", a, b, args)))
                .isTrue();
    }

    @Test
    void resolve_refusesATypoOnANullAAsUnresolvable() {
        // when / then — no rule knows the name, so it is not even reported as a null
        assertThatThrownBy(() -> dispatcher.resolve(new Condition("isNotEqulTo", null, "x")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("no func named 'isNotEqulTo'");
    }
}
