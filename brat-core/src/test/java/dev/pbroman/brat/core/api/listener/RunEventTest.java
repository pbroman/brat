/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.listener;

import java.time.Instant;
import java.util.List;

import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunEventTest {

    private static final RunPlan PLAN = new RunPlan(
            new Suite("s", null, null, null, null, null, null, null, null, null, null, null), Selector.ALL, List.of());

    @Test
    void runStarted_throwsForANullMask() {
        // when / then
        assertThatThrownBy(() -> new RunEvent.RunStarted(Instant.now(), null, PLAN))
                .isInstanceOf(BratException.class);
    }

    @Test
    void runStarted_throwsForANullPlan() {
        // when / then
        assertThatThrownBy(() -> new RunEvent.RunStarted(Instant.now(), new ValueMask(), null))
                .isInstanceOf(BratException.class);
    }
}
