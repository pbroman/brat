/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.listener;

import java.time.Instant;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunEventTest {

    @Test
    void runStarted_throwsForANullMask() {
        // when / then
        assertThatThrownBy(() -> new RunEvent.RunStarted(Instant.now(), null)).isInstanceOf(BratException.class);
    }
}
