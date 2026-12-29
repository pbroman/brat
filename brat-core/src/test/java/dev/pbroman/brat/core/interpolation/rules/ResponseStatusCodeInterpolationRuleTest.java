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

import static dev.pbroman.brat.core.util.Constants.STATUS_CODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResponseStatusCodeInterpolationRuleTest extends AbstractInterpolationTest {

    @Override
    protected String ownToken() {
        return "${response.statusCode}";
    }

    private final String input = "${response.statusCode}";

    @BeforeEach
    void setUp() {
        underTest = new ResponseStatusCodeInterpolationRule();
    }

    protected RuntimeData setUpRuntimeData() {
        var runtimeData = new RuntimeData(Map.of(), Map.of());
        runtimeData.setResponseVars(Map.of(STATUS_CODE, 200));
        return runtimeData;
    }

    @Test
    void outcome_resolvesToTheNumber() {
        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(200);
    }

    @Test
    void outcome_keepsAStatusCodeHeldAsText() {
        // given
        runtimeData.setResponseVars(Map.of(STATUS_CODE, "2.1.0"));

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo("2.1.0");
    }

    @Test
    void outcome_reportsTheTokenAndTheNumber() {
        // when
        var outcome = claimed(input, runtimeData);

        // then
        assertThat(outcome.reportingString()).isEqualTo("${response.statusCode} → 200");
    }

    @Test
    void statusCodeIsNotPresent_throwsException() {
        // given
        runtimeData = new RuntimeData(Map.of(), Map.of());

        // then
        assertThatThrownBy(() -> interpolate(input, runtimeData)).isInstanceOf(BratException.class);
    }

    @Test
    void outcome_declinesATokenThatOnlyStartsWithTheNamespace() {
        // when - the namespace carries no key, so the token must be exactly it
        var result = underTest.outcome("${response.statusCode.extra}", runtimeData);

        // then
        assertThat(result).isEmpty();
    }
}
