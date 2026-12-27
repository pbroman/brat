/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.Optional;

import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

abstract class AbstractConditionResolverRuleTest {

    protected ConditionResolverRule resolver;

    /** Whether the rule under test holds the condition, or empty if it declines. */
    protected Optional<Boolean> verdict(Condition condition) {
        return verdict(resolver, condition);
    }

    protected static Optional<Boolean> verdict(ConditionResolverRule rule, Condition condition) {
        return rule.resolve(condition).map(ConditionResult::passed);
    }

    @Test
    void isNotForMe() {
        // when
        var result = resolver.resolve(new Condition("isBollocks", false, null));

        // then
        assertThat(result).isEmpty();
    }

    @Test
    void checksConditionIsNotNull() {
        assertThatThrownBy(() -> resolver.resolve(null)).isInstanceOf(BratException.class);
    }
}
