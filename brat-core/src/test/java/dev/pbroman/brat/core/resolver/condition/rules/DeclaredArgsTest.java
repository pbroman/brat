/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The base rule's contract for {@code args}: a func gets the keys it declares and nothing else.
 */
class DeclaredArgsTest {

    /** A rule taking text only, with one func that has arguments and two that have none. */
    private static final class RecordingRule extends AbstractConditionResolverRule {

        private final List<Map<String, String>> seen;

        RecordingRule(List<Map<String, String>> seen) {
            super(Map.of(
                    "isWithin", ConditionFunc.of((a, b, args) -> seen.add(args), "km", "from"),
                    "isShiny", ConditionFunc.of((a, b, args) -> seen.add(args)),
                    "isNull", ConditionFunc.of((a, b, args) -> seen.add(args))));
            this.seen = seen;
        }

        @Override
        protected String category() {
            return "Test";
        }

        @Override
        protected boolean accepts(Condition condition, String function) {
            return condition.getA() instanceof String;
        }

        @Override
        protected List<String> ignoreBNullCheck() {
            return List.of("isWithin", "isShiny");
        }
    }

    private final RecordingRule rule = new RecordingRule(new ArrayList<>());

    @Test
    void resolve_handsOverTheDeclaredArgs() {
        // given
        var args = Map.of("km", "5");

        // when
        var result = verdict(rule, new Condition("isWithin", "here", null, args));

        // then
        assertThat(result).contains(true);
        assertThat(rule.seen).containsExactly(args);
    }

    @Test
    void resolve_rejectsAnUndeclaredArgBeforeThePredicateRuns() {
        // given
        var condition = new Condition("isWithin", "here", null, Map.of("km", "5", "kn", "s3cr3t"));

        // when / then
        assertThatThrownBy(() -> verdict(rule, condition))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("[kn]")
                .hasMessageContaining("the Test func 'isWithin'")
                .hasMessageContaining("[km, from]")
                .hasMessageNotContaining("s3cr3t");
        assertThat(rule.seen).isEmpty();
    }

    @Test
    void resolve_rejectsAnyArgOfAFuncDeclaringNone() {
        // when / then
        assertThatThrownBy(() -> verdict(rule, new Condition("shiny", "here", null, Map.of("km", "5"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("the Test func 'isShiny', which takes no args");
    }

    @Test
    void resolve_rejectsAnUndeclaredArgOfANegatedFunc() {
        // when / then
        assertThatThrownBy(() -> verdict(rule, new Condition("isNotShiny", "here", null, Map.of("km", "5"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("[km]");
    }

    @Test
    void resolve_rejectsAnUndeclaredArgOfIsNullOnANull() {
        // when / then
        assertThatThrownBy(() -> verdict(rule, new Condition("isNull", null, null, Map.of("km", "5"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("[km]");
    }

    @Test
    void resolve_declinesAnotherCategoryWithoutJudgingItsArgs() {
        // given: 42 is not this rule's, so the args may well be another rule's
        var condition = new Condition("isWithin", 42, null, Map.of("kn", "5"));

        // when / then
        assertThat(verdict(rule, condition)).isEmpty();
    }

    static Stream<Arguments> coreFuncsWithoutThatArg() {
        return Stream.of(
                Arguments.of(new StringConditionResolverRule(), "contains", "abc", "b"),
                Arguments.of(new StringConditionResolverRule(), "isEqualTo", "abc", "abc"),
                Arguments.of(new NumberConditionResolverRule(), "isGreaterThan", "2", "1"),
                Arguments.of(new DateConditionResolverRule(), "isBefore", "2026-01-01", "2026-01-02"),
                Arguments.of(new BooleanConditionResolverRule(), "isTrue", "true", null),
                Arguments.of(new FormatConditionResolverRule(), "isEmail", "a@b.de", null),
                Arguments.of(new JsonConditionResolverRule(), "contains", List.of("a"), "a"),
                Arguments.of(new JsonConditionResolverRule(), "isSorted", List.of("a"), null));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("coreFuncsWithoutThatArg")
    void resolve_coreFuncsRejectAnArgTheyDoNotTake(ConditionResolverRule core, String func, Object a, Object b) {
        // when / then
        assertThatThrownBy(() -> verdict(core, new Condition(func, a, b, Map.of("ignoreCase", "true"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("[ignoreCase]")
                .hasMessageContaining("'" + func + "'");
    }

    private static Optional<Boolean> verdict(ConditionResolverRule rule, Condition condition) {
        return rule.resolve(condition).map(ConditionResult::passed);
    }
}
