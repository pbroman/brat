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
import java.util.stream.Stream;

import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static dev.pbroman.brat.core.util.Constants.AFTER;
import static dev.pbroman.brat.core.util.Constants.BEFORE;
import static dev.pbroman.brat.core.util.Constants.CONTAINS;
import static dev.pbroman.brat.core.util.Constants.ENDS_WITH;
import static dev.pbroman.brat.core.util.Constants.EQUAL;
import static dev.pbroman.brat.core.util.Constants.EQUALS;
import static dev.pbroman.brat.core.util.Constants.EQUALS_IGNORE_CASE;
import static dev.pbroman.brat.core.util.Constants.FUTURE;
import static dev.pbroman.brat.core.util.Constants.IS_BLANK;
import static dev.pbroman.brat.core.util.Constants.IS_EMPTY;
import static dev.pbroman.brat.core.util.Constants.MATCHES;
import static dev.pbroman.brat.core.util.Constants.NULL;
import static dev.pbroman.brat.core.util.Constants.PAST;
import static dev.pbroman.brat.core.util.Constants.STARTS_WITH;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_GREATER_THAN;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_GREATER_THAN_OR_EQUAL_TO;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_LESS_THAN;
import static dev.pbroman.brat.core.util.Constants.SYMBOL_LESS_THAN_OR_EQUAL_TO;
import static org.apache.commons.lang3.BooleanUtils.FALSE;
import static org.apache.commons.lang3.BooleanUtils.TRUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionResolverIntegrationTest {

    ConditionResolverRuleDispatcher ruleDispatcher;

    @BeforeEach
    void setUp() {
        ruleDispatcher = new ConditionResolverRuleDispatcher(List.of(
                new BooleanConditionResolverRule(),
                new FormatConditionResolverRule(),
                new JsonConditionResolverRule(),
                new NumberConditionResolverRule(),
                new DateConditionResolverRule(),
                new StringConditionResolverRule()));
    }

    @ParameterizedTest
    @MethodSource("happyPaths")
    void conditionIsTrue(Condition condition) {
        assertThat(ruleDispatcher.resolve(condition)).isTrue();
    }

    @Test
    void functionNotFound() {
        assertThatThrownBy(() -> ruleDispatcher.resolve(new Condition("bollocks", 1, 2)))
                .isInstanceOf(BratException.class);
    }

    private static Stream<Arguments> happyPaths() {
        return Stream.of(
                // String conditions
                Arguments.of(new Condition(NULL, null, null)),
                Arguments.of(new Condition("isnull", null, null)),
                Arguments.of(new Condition("notNull", "a", null)),
                Arguments.of(new Condition("notisNull", "", null)),
                Arguments.of(new Condition(IS_EMPTY, "", null)),
                Arguments.of(new Condition("isEmpty", "", null)),
                Arguments.of(new Condition("notEmpty", "a", null)),
                Arguments.of(new Condition("!empty", "a", null)),
                Arguments.of(new Condition("!isEmpty", "a", null)),
                Arguments.of(new Condition(EQUALS, "foo", "foo")),
                Arguments.of(new Condition("notEquals", "foo", "bar")),
                Arguments.of(new Condition("!equals", "foo", "bar")),
                Arguments.of(new Condition(STARTS_WITH, "foo", "fo")),
                Arguments.of(new Condition("!startsWith", "foo", "a")),
                Arguments.of(new Condition(ENDS_WITH, "foo", "oo")),
                Arguments.of(new Condition(MATCHES, "foo", "f.*")),
                Arguments.of(new Condition("notMatches", "foo", "b.*")),
                Arguments.of(new Condition("!matches", "foo", "b.*")),
                Arguments.of(new Condition(CONTAINS, "foo", "o")),
                Arguments.of(new Condition("notContains", "foo", "a")),
                Arguments.of(new Condition("!contains", "foo", "a")),
                Arguments.of(new Condition(EQUALS_IGNORE_CASE, "foo", "fOO")),
                Arguments.of(new Condition(IS_BLANK, "   ", null)),
                Arguments.of(new Condition("ISBLANK", "   ", null)),
                Arguments.of(new Condition("!blank", "foo", null)),
                Arguments.of(new Condition("notblank", "foo", null)),
                Arguments.of(new Condition("notisblank", "foo", null)),

                // Integer conditions
                Arguments.of(new Condition("!null", 1, null)),
                Arguments.of(new Condition(SYMBOL_EQUAL_TO, 1, 1)),
                Arguments.of(new Condition("!=", 1, 2)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN_OR_EQUAL_TO, 1, 1)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN_OR_EQUAL_TO, 2, 1)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN_OR_EQUAL_TO, 1, 1)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN_OR_EQUAL_TO, 1, 2)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN, 2, 1)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN, 1, 2)),

                // Double conditions
                Arguments.of(new Condition("notnull", 1.0, null)),
                Arguments.of(new Condition(SYMBOL_EQUAL_TO, 1.0, 1.0)),
                Arguments.of(new Condition("!=", 1.0, 1.1)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN_OR_EQUAL_TO, 1.0, 1.0)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN_OR_EQUAL_TO, 1.1, 1.0)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN_OR_EQUAL_TO, 1.0, 1.0)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN_OR_EQUAL_TO, 1.0, 1.1)),
                Arguments.of(new Condition(SYMBOL_GREATER_THAN, 1.1, 1.0)),
                Arguments.of(new Condition(SYMBOL_LESS_THAN, 1.0, 1.1)),

                // Boolean conditions
                Arguments.of(new Condition("notNull", Boolean.TRUE, null)),
                Arguments.of(new Condition(TRUE, Boolean.TRUE, null)),
                Arguments.of(new Condition(FALSE, Boolean.FALSE, null)),

                // Mixed conditions
                Arguments.of(new Condition(EQUALS, "1", 1)),
                Arguments.of(new Condition(EQUALS, "true", Boolean.TRUE)),
                Arguments.of(new Condition(EQUALS, "1.0", 1.0)),
                Arguments.of(new Condition(EQUALS, 1, "1")),
                Arguments.of(new Condition(EQUALS, Boolean.TRUE, "true")),
                Arguments.of(new Condition(EQUALS, 1.0, "1.0")),
                Arguments.of(new Condition(SYMBOL_EQUAL_TO, 1.0, "1.0")),
                Arguments.of(new Condition(SYMBOL_EQUAL_TO, 1.0, 1)),
                Arguments.of(new Condition(TRUE, "true", null)),

                // Date conditions
                Arguments.of(new Condition(EQUAL, "2000-02-01", "2000-02-01")),
                Arguments.of(new Condition(EQUAL, "2000-02-01", "02/01/2000")),
                Arguments.of(new Condition(EQUAL, "2000-02-01", "01.02.2000")),
                Arguments.of(new Condition(EQUAL, "02/01/2000", "01.02.2000")),
                Arguments.of(new Condition(BEFORE, "2000-01-01", "2000-02-01")),
                Arguments.of(new Condition(AFTER, "2000-03-01", "2000-02-01")),
                Arguments.of(new Condition(PAST, "2000-02-01", null)),
                Arguments.of(new Condition(FUTURE, "3000-02-01", null)));
    }

    @Test
    void resolve_throwsForANullCondition() {
        // when / then — the dispatcher answers or throws; it never returns "no verdict"
        assertThatThrownBy(() -> ruleDispatcher.resolve(null)).isInstanceOf(BratException.class);
    }

    @Test
    void resolve_masksASecretWhenNoRuleResolvesTheCondition() {
        // given
        var interpolated = new Condition(
                "isNoSuchFunc",
                "s3cr3t",
                null,
                null,
                Map.of("a", new InterpolationOutcome("s3cr3t", "${secrets.flag} → ***", true)));

        // when / then
        assertThatThrownBy(() -> ruleDispatcher.resolve(interpolated))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("***")
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void resolve_isEmptyOnAStructureIsAnsweredByTheJsonRule() {
        // when / then — the string rule would have read the text "[]" and answered false
        assertThat(ruleDispatcher.resolve(new Condition("isEmpty", List.of(), null)))
                .isTrue();
        assertThat(ruleDispatcher.resolve(new Condition("isNotEmpty", List.of(), null)))
                .isFalse();
        assertThat(ruleDispatcher.resolve(new Condition("isEmpty", Map.of(), null)))
                .isTrue();
    }

    @Test
    void resolve_isEmptyOnTextIsStillTheStringRules() {
        // when / then
        assertThat(ruleDispatcher.resolve(new Condition("isEmpty", "", null))).isTrue();
        assertThat(ruleDispatcher.resolve(new Condition("isEmpty", "[]", null))).isFalse();
    }

    @Test
    void resolve_aTextOnlyFuncOnAStructureFailsLoudly() {
        // given — no structural func is called startsWith, so the string rule receives it
        var condition = new Condition("startsWith", List.of("a"), "[a");

        // when / then
        assertThatThrownBy(() -> ruleDispatcher.resolve(condition))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("sequence");
    }
}
