/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionFuncTest {

    private static final ConditionPredicate ALWAYS = (a, b, args) -> true;
    private static final ConditionCheck HOLDS = (a, b, args) -> ConditionResult.holds();

    @Test
    void of_answersWithThePredicatesVerdictAndNoDifferences() {
        // given
        var func = ConditionFunc.of((a, b, args) -> a.equals(b) && args.isEmpty());

        // when / then
        assertThat(func.check().check("x", "x", Map.of())).isEqualTo(ConditionResult.holds());
        assertThat(func.check().check("x", "y", Map.of())).isEqualTo(ConditionResult.of(false));
    }

    @Test
    void of_keepsTheKeysInOrder() {
        // when / then
        assertThat(ConditionFunc.of(ALWAYS, "min", "max").argKeys()).containsExactly("min", "max");
    }

    @Test
    void explaining_keepsTheCheckAndTheKeysInOrder() {
        // when
        var func = ConditionFunc.explaining(HOLDS, "min", "max");

        // then
        assertThat(func.check()).isSameAs(HOLDS);
        assertThat(func.argKeys()).containsExactly("min", "max");
    }

    @Test
    void explaining_throwsForANullCheckOrKey() {
        // when / then
        assertThatThrownBy(() -> ConditionFunc.explaining(null)).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ConditionFunc.explaining(HOLDS, "min", null)).isInstanceOf(BratException.class);
    }

    @Test
    void of_withoutKeysTakesNoArguments() {
        // when / then
        assertThat(ConditionFunc.of(ALWAYS).argKeys()).isEmpty();
    }

    @Test
    void of_throwsForANullPredicate() {
        // when / then
        assertThatThrownBy(() -> ConditionFunc.of(null)).isInstanceOf(BratException.class);
    }

    @Test
    void of_throwsForANullKey() {
        // when / then
        assertThatThrownBy(() -> ConditionFunc.of(ALWAYS, "min", null)).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForNullKeys() {
        // when / then
        assertThatThrownBy(() -> new ConditionFunc(HOLDS, null)).isInstanceOf(BratException.class);
    }

    @Test
    void argKeys_areACopyNobodyCanChange() {
        // given
        var keys = new ArrayList<>(List.of("min"));
        var func = new ConditionFunc(HOLDS, keys);

        // when
        keys.add("max");

        // then
        assertThat(func.argKeys()).containsExactly("min");
        assertThatThrownBy(() -> func.argKeys().add("max")).isInstanceOf(UnsupportedOperationException.class);
    }
}
