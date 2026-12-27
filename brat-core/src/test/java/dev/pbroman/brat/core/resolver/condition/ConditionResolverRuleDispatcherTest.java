/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the dispatcher says when every rule declined: whether the func exists at all.
 */
class ConditionResolverRuleDispatcherTest {

    /** A rule that declines everything, knowing the given funcs. */
    private record DecliningRule(Set<String> funcs) implements ConditionResolverRule {

        @Override
        public Optional<ConditionResult> resolve(Condition condition) {
            return Optional.empty();
        }
    }

    private final ConditionResolverRuleDispatcher dispatcher = new ConditionResolverRuleDispatcher(
            List.of(new DecliningRule(Set.of("isWithin", "contains")), new DecliningRule(Set.of("isBetween"))));

    @Test
    void funcs_isEmptyUnlessARuleSaysOtherwise() {
        // given
        ConditionResolverRule rule = condition -> Optional.empty();

        // when / then
        assertThat(rule.funcs()).isEmpty();
    }

    @Test
    void resolve_returnsTheAnsweringRulesResultAsItIs() {
        // given
        var answer = ConditionResult.differs(new Difference.Missing("$.zip"));
        ConditionResolverRule answering = condition -> Optional.of(answer);
        var withAnAnswer =
                new ConditionResolverRuleDispatcher(List.of(new DecliningRule(Set.of("isWithin")), answering));

        // when / then
        assertThat(withAnAnswer.resolve(new Condition("isWithin", "x"))).isSameAs(answer);
    }

    @Test
    void resolve_namesAnUnknownFuncAndListsTheKnownOnes() {
        // when / then
        assertThatThrownBy(() -> holds(new Condition("isNubmer", "s3cr3t")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("no func named 'isNubmer'")
                .hasMessageContaining("[contains, isBetween, isWithin]")
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void resolve_treatsADoubleNegationAsUnknown() {
        // when / then
        assertThatThrownBy(() -> holds(new Condition("!isNotWithin", "x")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("no func named '!isNotWithin'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"isBetween", "between", "isNotBetween", "!BETWEEN"})
    void resolve_saysAKnownFuncDoesNotTakeTheseValues(String spelling) {
        // when / then
        assertThatThrownBy(() -> holds(new Condition(spelling, "abc")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("does not take these values")
                .hasMessageContaining("abc " + spelling)
                .hasMessageNotContaining("no func named");
    }

    @Test
    void resolve_masksASecretInTheValuesAFuncDoesNotTake() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        outcomes.put("a", new InterpolationOutcome("s3cr3t", "${secrets.key} → ***", true));
        var condition = new Condition("isBetween", "s3cr3t", null, Map.of(), outcomes);

        // when / then
        assertThatThrownBy(() -> holds(condition))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("***")
                .hasMessageNotContaining("s3cr3t");
    }

    private boolean holds(Condition condition) {
        return dispatcher.resolve(condition).passed();
    }
}
