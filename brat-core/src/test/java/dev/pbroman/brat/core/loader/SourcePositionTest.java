/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourcePositionTest {

    @Test
    void toString_rendersLineAndColumn() {
        // when / then
        assertThat(new SourcePosition(3, 7)).hasToString("line 3, column 7");
    }

    @Test
    void toString_rendersEachStepOfTheChainAfterAComma() {
        // given
        var position = new SourcePosition(6, 7).via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // when / then
        assertThat(position).hasToString("line 6, column 7, inherited by the request at line 14, column 5");
    }

    @Test
    void via_leavesThePositionItWasCalledOnUnchanged() {
        // given
        var written = new SourcePosition(6, 7);

        // when
        var carried = written.via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // then
        assertThat(written.via()).isEmpty();
        assertThat(carried.via()).hasSize(1);
    }
}
