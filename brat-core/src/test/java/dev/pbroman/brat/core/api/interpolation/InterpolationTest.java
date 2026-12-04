/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.interpolation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InterpolationTest {

    @Test
    void interpolate_returnsOutcomeValue() {
        // given
        Interpolation underTest =
                (input, runtimeData) -> new InterpolationOutcome(input + "-resolved", "reportingString");

        // when
        var result = underTest.interpolate("token", null);

        // then
        assertThat(result).isEqualTo("token-resolved");
    }
}
