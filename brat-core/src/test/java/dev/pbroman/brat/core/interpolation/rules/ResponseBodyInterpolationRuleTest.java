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

import static dev.pbroman.brat.core.util.Constants.BODY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResponseBodyInterpolationRuleTest extends AbstractInterpolationTest {

    @Override
    protected String ownToken() {
        return "${response.body}";
    }

    private final String input = "${response.body}";

    @BeforeEach
    void setUp() {
        underTest = new ResponseBodyInterpolationRule();
    }

    protected RuntimeData setUpRuntimeData() {
        var runtimeData = new RuntimeData(Map.of(), Map.of());
        runtimeData.setResponseVars(Map.of(BODY, "baa"));
        return runtimeData;
    }

    @Test
    void happyPath() throws Exception {
        // given
        var expected = "baa";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void bodyIsNotPresent_throwsException() throws Exception {
        // given
        runtimeData = new RuntimeData(Map.of(), Map.of());

        // then
        assertThatThrownBy(() -> interpolate(input, runtimeData)).isInstanceOf(BratException.class);
    }
}
