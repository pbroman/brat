/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import dev.pbroman.brat.core.api.interpolation.ConfigDataInterpolator;
import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.BeforeEach;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

abstract class AbstractConfigDataTest {

    Interpolation interpolation;
    RuntimeData runtimeData;

    @BeforeEach
    void setUp() {
        interpolation = mock(Interpolation.class);
        when(interpolation.outcome(anyString(), any()))
                .thenReturn(new InterpolationOutcome("interpolated", "interpolated"));
        runtimeData = mock(RuntimeData.class);
    }

    protected <T extends ConfigData> void assertInterpolatedThrowsExceptionIfCopy(
            T configData, ConfigDataInterpolator<T> configDataInterpolation) {
        // given
        var interpolated = configDataInterpolation.interpolated(configData, interpolation, runtimeData);

        // then
        assertThatThrownBy(() -> configDataInterpolation.interpolated(interpolated, interpolation, runtimeData))
                .isInstanceOf(BratException.class);
    }
}
