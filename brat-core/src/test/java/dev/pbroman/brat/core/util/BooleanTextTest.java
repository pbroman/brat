/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class BooleanTextTest {

    @Test
    void parse_readsTrueAndFalseInAnyCase() {
        // when / then
        assertThat(BooleanText.parse("true")).contains(true);
        assertThat(BooleanText.parse("TRUE")).contains(true);
        assertThat(BooleanText.parse("false")).contains(false);
        assertThat(BooleanText.parse("False")).contains(false);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "yes", "on", "1", "0", " true", "false "})
    void parse_isEmptyForAnythingElse(String text) {
        // when / then
        assertThat(BooleanText.parse(text)).isEmpty();
    }
}
