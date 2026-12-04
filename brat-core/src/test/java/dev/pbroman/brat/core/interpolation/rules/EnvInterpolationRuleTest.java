/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.rules;

import java.util.Map;

import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.AbstractInterpolationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvInterpolationRuleTest extends AbstractInterpolationTest {

    @Override
    protected String ownToken() {
        return "${env.moo}";
    }

    @BeforeEach
    void setUp() {
        underTest = new EnvInterpolationRule();
    }

    protected RuntimeData setUpRuntimeData() {
        return new RuntimeData(Map.of(), Map.of("moo", "baa"));
    }

    @Test
    void happyPath() {
        // given
        var input = "${env.moo}";
        var expected = "baa";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void onMissingReplacement_throwsBratException() {
        // given
        var input = "${env.missing}";

        // then
        assertThatThrownBy(() -> interpolate(input, runtimeData)).isInstanceOf(BratException.class);
    }

    @Test
    void onMissingReplacement_saysWhereAnEnvValueComesFrom() {
        // given - env is not the OS environment, and the message is where a reader learns that
        var input = "${env.missing}";

        // then
        assertThatThrownBy(() -> interpolate(input, runtimeData))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'missing'")
                .hasMessageContaining("env.yaml")
                .hasMessageContaining("env.missing=")
                .hasMessageNotContaining("environment variable");
    }
}
