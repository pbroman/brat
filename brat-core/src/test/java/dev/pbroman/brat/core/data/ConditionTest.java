/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import dev.pbroman.brat.core.interpolation.configdata.ConditionInterpolator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionTest extends AbstractConfigDataTest {

    Condition validCondition = new Condition("func", "a", "b");
    ConditionInterpolator conditionInterpolation = new ConditionInterpolator();

    @BeforeEach
    @Test
    void interpolated_isCorrect() {
        // when
        var interpolated = conditionInterpolation.interpolated(validCondition, interpolation, runtimeData);

        // then
        assertThat(interpolated.getFunc()).isEqualTo("func");
        assertThat(interpolated.getA()).isEqualTo("interpolated");
        assertThat(interpolated.getB()).isEqualTo("interpolated");
        assertThat(interpolated.getOutcomes().keySet()).containsExactly("a", "b");
    }

    @Test
    void interpolated_throwsExceptionIfCopy() {
        assertInterpolatedThrowsExceptionIfCopy(validCondition, conditionInterpolation);
    }

    @Test
    void interpolated_skipsNullB() {
        // given
        var unaryCondition = new Condition("isNull", "a");

        // when
        var interpolated = conditionInterpolation.interpolated(unaryCondition, interpolation, runtimeData);

        // then
        assertThat(interpolated.getB()).isNull();
        assertThat(interpolated.getOutcomes()).doesNotContainKey("b");
    }

    @Test
    void interpolated_skipsNullA() {
        // given
        var condition = new Condition("func", null, "b");

        // when
        var interpolated = conditionInterpolation.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat(interpolated.getA()).isNull();
        assertThat(interpolated.getOutcomes()).doesNotContainKey("a");
    }
}
