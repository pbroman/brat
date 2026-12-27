/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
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
 * The base rule's contract for predicate keys: a key is a func's canonical spelling, every spelling
 * that normalises like it reaches it, and the rule's own code sees only the canonical one.
 */
class CanonicalFuncNamesTest {

    private static final ConditionFunc A_EQUALS_B =
            ConditionFunc.of((a, b, args) -> String.valueOf(a).equals(b));

    /** A rule that records which name its hooks were called with. */
    private static final class RecordingRule extends AbstractConditionResolverRule {

        private final List<String> accepted = new ArrayList<>();

        RecordingRule(Map<String, ConditionFunc> predicates) {
            super(predicates);
        }

        @Override
        protected String category() {
            return "Test";
        }

        @Override
        protected boolean accepts(Condition condition, String function) {
            accepted.add(function);
            return true;
        }

        @Override
        protected List<String> ignoreBNullCheck() {
            return List.of("isAlone");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"isWithin", "within", "ISWITHIN", "iswithin"})
    void constructor_keyIsReachedByEverySpellingThatNormalisesLikeIt(String spelling) {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition(spelling, "x", "x"));

        // then
        assertThat(result).contains(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"isNotWithin", "notWithin", "!within", "notIsWithin"})
    void constructor_keyIsReachedNegatedByEveryNegatedSpelling(String spelling) {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition(spelling, "x", "x"));

        // then
        assertThat(result).contains(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"isNotIsolated", "notIsolated", "notIsIsolated", "!isIsolated"})
    void constructor_keyWhoseNameStartsWithIsIsReachedNegatedInEverySpelling(String spelling) {
        // given — "isIsolated" is "is" + "Isolated", like isIsoDateTime
        var rule = new RecordingRule(Map.of("isIsolated", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition(spelling, "x", "x"));

        // then
        assertThat(result).contains(false);
    }

    @Test
    void constructor_keyWhoseNameStartsWithIsIsReachedWithoutItsIs() {
        // given — "Isolated" is isIsolated with its optional "is" left off
        var rule = new RecordingRule(Map.of("isIsolated", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition("Isolated", "x", "x"));

        // then
        assertThat(result).contains(true);
    }

    @Test
    void constructor_readsOnlyOneNegation() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition("!isNotWithin", "x", "x"));

        // then
        assertThat(result).isEmpty();
    }

    @Test
    void constructor_keyWithoutIsPrefixIsReachedWithOne() {
        // given
        var rule = new RecordingRule(Map.of("containsKey", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition("isContainsKey", "x", "x"));

        // then
        assertThat(result).contains(true);
    }

    @Test
    void constructor_keyWhoseIsBelongsToTheWordIsReachable() {
        // given — "island" normalises to "land", and so does the author's "island"
        var rule = new RecordingRule(Map.of("island", A_EQUALS_B));

        // when
        var result = verdict(rule, new Condition("island", "x", "x"));

        // then
        assertThat(result).contains(true);
    }

    @Test
    void constructor_ruleCodeSeesTheCanonicalNameWhateverTheAuthorWrote() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when
        verdict(rule, new Condition("NOTWITHIN", "x", "x"));

        // then
        assertThat(rule.accepted).containsExactly("isWithin");
    }

    @Test
    void constructor_ignoreBNullCheckMatchesCanonicalNames() {
        // given
        var rule = new RecordingRule(Map.of("isAlone", ConditionFunc.of((a, b, args) -> true)));

        // when
        var result = verdict(rule, new Condition("alone", "x", null));

        // then
        assertThat(result).contains(true);
    }

    @Test
    void constructor_messagesNameTheCanonicalSpelling() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when / then
        assertThatThrownBy(() -> verdict(rule, new Condition("within", "x", null)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'isWithin'");
    }

    @Test
    void constructor_throwsIfTwoKeysNormaliseAlike() {
        // given
        var predicates = new LinkedHashMap<String, ConditionFunc>();
        predicates.put("isWithin", A_EQUALS_B);
        predicates.put("within", A_EQUALS_B);

        // when / then
        assertThatThrownBy(() -> new RecordingRule(predicates))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'isWithin'")
                .hasMessageContaining("'within'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"notarize", "!within", "isNotWithin"})
    void constructor_throwsIfAKeyNormalisesToANegation(String key) {
        // when / then
        assertThatThrownBy(() -> new RecordingRule(Map.of(key, A_EQUALS_B)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'" + key + "'");
    }

    @Test
    void funcs_returnsTheCanonicalKeys() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B, "containsKey", A_EQUALS_B, ">=", A_EQUALS_B));

        // when
        var funcs = rule.funcs();

        // then
        assertThat(funcs).containsExactlyInAnyOrder("isWithin", "containsKey", ">=");
    }

    @Test
    void funcs_isUnmodifiable() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", A_EQUALS_B));

        // when
        Set<String> funcs = rule.funcs();

        // then
        assertThatThrownBy(() -> funcs.add("isOutside")).isInstanceOf(UnsupportedOperationException.class);
    }

    private static Optional<Boolean> verdict(ConditionResolverRule rule, Condition condition) {
        return rule.resolve(condition).map(ConditionResult::passed);
    }

    @Test
    void resolve_returnsTheDifferencesAFuncReports() {
        // given
        var result = ConditionResult.differs(new Difference.Missing("$.zip"));
        var rule = new RecordingRule(Map.of("isWithin", ConditionFunc.explaining((a, b, args) -> result)));

        // when / then
        assertThat(rule.resolve(new Condition("isWithin", "x", "y"))).contains(result);
    }

    @Test
    void resolve_dropsTheDifferencesOfANegatedFunc() {
        // given
        var result = ConditionResult.differs(new Difference.Missing("$.zip"));
        var rule = new RecordingRule(Map.of("isWithin", ConditionFunc.explaining((a, b, args) -> result)));

        // when / then
        assertThat(rule.resolve(new Condition("isNotWithin", "x", "y"))).contains(ConditionResult.holds());
    }

    @Test
    void resolve_throwsForAFuncThatReturnsNoResult() {
        // given
        var rule = new RecordingRule(Map.of("isWithin", ConditionFunc.explaining((a, b, args) -> null)));

        // when / then
        assertThatThrownBy(() -> rule.resolve(new Condition("isWithin", "x", "y")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("The Test func 'isWithin' returned no result");
    }
}
