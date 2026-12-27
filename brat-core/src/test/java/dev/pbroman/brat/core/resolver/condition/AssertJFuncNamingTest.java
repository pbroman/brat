/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import java.util.List;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.rules.BooleanConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.DateConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.FormatConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.NumberConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.StringConditionResolverRule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AssertJ-aligned func names, the {@code is}-before-negation normalisation order,
 * and type-inferred dispatch across categories.
 */
class AssertJFuncNamingTest {

    private ConditionResolverRuleDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new ConditionResolverRuleDispatcher(List.of(
                new BooleanConditionResolverRule(),
                new FormatConditionResolverRule(),
                new JsonConditionResolverRule(),
                new NumberConditionResolverRule(),
                new DateConditionResolverRule(),
                new StringConditionResolverRule()));
    }

    // --- canonical AssertJ names ---

    @Test
    void resolve_resolvesIsEqualToOnStrings() {
        // when / then
        assertThat(holds(new Condition("isEqualTo", "abc", "abc"))).isTrue();
        assertThat(holds(new Condition("isEqualTo", "abc", "abd"))).isFalse();
    }

    @Test
    void resolve_resolvesIsGreaterThanAndFriendsOnNumbers() {
        // when / then
        assertThat(holds(new Condition("isGreaterThan", "5", "3"))).isTrue();
        assertThat(holds(new Condition("isLessThan", "5", "3"))).isFalse();
        assertThat(holds(new Condition("isGreaterThanOrEqualTo", "5", "5"))).isTrue();
        assertThat(holds(new Condition("isLessThanOrEqualTo", "5", "5"))).isTrue();
    }

    @Test
    void resolve_resolvesIsEqualToIgnoringCase() {
        // when / then
        assertThat(holds(new Condition("isEqualToIgnoringCase", "ABC", "abc"))).isTrue();
    }

    @Test
    void resolve_matchesFuncNamesCaseInsensitively() {
        // when / then
        assertThat(holds(new Condition("ISEQUALTO", "abc", "abc"))).isTrue();
        assertThat(holds(new Condition("isequalto", "abc", "abc"))).isTrue();
    }

    // --- the normalisation-order bug: is-prefix stripped before negation is matched ---

    @Test
    void resolve_resolvesIsNotEqualTo() {
        // when / then
        assertThat(holds(new Condition("isNotEqualTo", "abc", "abd"))).isTrue();
        assertThat(holds(new Condition("isNotEqualTo", "abc", "abc"))).isFalse();
    }

    @Test
    void resolve_resolvesIsNotNull() {
        // when / then
        assertThat(holds(new Condition("isNotNull", "abc", null))).isTrue();
        assertThat(holds(new Condition("isNotNull", null, null))).isFalse();
    }

    @Test
    void resolve_stillResolvesTheBareNegationForms() {
        // when / then
        assertThat(holds(new Condition("notContains", "abcdef", "xyz"))).isTrue();
        assertThat(holds(new Condition("!contains", "abcdef", "xyz"))).isTrue();
    }

    // --- type-inferred dispatch, and the escapes that override it ---

    @Test
    void resolve_dispatchesIsEqualToOnNumericOperandsToTheNumberRule() {
        // given — the same number written two ways: equal numerically, unequal as strings

        // when / then
        assertThat(holds(new Condition("isEqualTo", "1.50", "1.5"))).isTrue();
    }

    @Test
    void resolve_fallsBackToTheStringRuleWhenTheOperandsAreNotNumeric() {
        // when / then
        assertThat(holds(new Condition("isEqualTo", "1.50", "abc"))).isFalse();
        assertThat(holds(new Condition("isEqualTo", "abc", "abc"))).isTrue();
    }

    @Test
    void resolve_keepsEqualsAsAnExactStringComparison() {
        // when / then — the escape: `equals` never means numeric equality
        assertThat(holds(new Condition("equals", "1.50", "1.5"))).isFalse();
    }

    @Test
    void resolve_keepsTheSymbolicOperatorsNumeric() {
        // when / then
        assertThat(holds(new Condition("=", "1.50", "1.5"))).isTrue();
        assertThat(holds(new Condition(">", "5", "3"))).isTrue();
    }

    @Test
    void resolve_throwsWhenNoRuleAcceptsTheOperands() {
        // when / then — a numeric-only func on non-numeric operands is nobody's to answer
        assertThatThrownBy(() -> holds(new Condition("isGreaterThan", "abc", "def")))
                .isInstanceOf(BratException.class);
    }

    // --- one func name, two categories: the operand decides which rule answers ---

    @Test
    void resolve_sendsContainsOnASequenceToTheJsonRule() {
        // when / then — element membership, not substring
        assertThat(holds(new Condition("contains", java.util.List.of("admin", "user"), "admin")))
                .isTrue();
        assertThat(holds(new Condition("contains", java.util.List.of("administrator"), "admin")))
                .isFalse();
    }

    @Test
    void resolve_sendsContainsOnTextToTheStringRule() {
        // when / then — substring, not membership
        assertThat(holds(new Condition("contains", "administrator", "admin"))).isTrue();
    }

    @Test
    void resolve_sendsIsEqualToOnStructuresToTheJsonRule() {
        // when / then — compared as structures, so key order does not matter
        var actual = java.util.Map.of("name", "John", "city", "Berlin");
        var expected = java.util.Map.of("city", "Berlin", "name", "John");
        assertThat(holds(new Condition("isEqualTo", actual, expected))).isTrue();
    }

    private boolean holds(Condition condition) {
        return dispatcher.resolve(condition).passed();
    }
}
