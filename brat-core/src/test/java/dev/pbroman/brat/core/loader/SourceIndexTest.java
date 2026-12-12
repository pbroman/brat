/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceIndexTest {

    private static final SourcePosition REQUEST = new SourcePosition(10, 5);

    private static SourceIndex index() {
        var positions = new LinkedHashMap<String, SourcePosition>();
        positions.put("/requests/0", REQUEST);
        positions.put("/requests/0/requestDefinition", new SourcePosition(11, 5));
        positions.put(
                "/requests/0/requestDefinition/headers/Accept",
                new SourcePosition(4, 7).via(SuiteDefaults.INHERITED_BY, REQUEST));
        positions.put(
                "/requests/0/requestDefinition/headers/X-Tenant",
                new SourcePosition(5, 7).via(SuiteDefaults.INHERITED_BY, REQUEST));
        positions.put("/requests/10", new SourcePosition(30, 5));
        return new SourceIndex(positions);
    }

    @Test
    void firstCarriedAtOrBelow_findsTheFirstCarriedValueBelowThePointer() {
        // when / then
        assertThat(index().firstCarriedAtOrBelow("/requests/0/requestDefinition"))
                .hasValueSatisfying(position -> assertThat(position.line()).isEqualTo(4));
    }

    @Test
    void firstCarriedAtOrBelow_findsACarriedValueAtThePointerItself() {
        // when / then
        assertThat(index().firstCarriedAtOrBelow("/requests/0/requestDefinition/headers/X-Tenant"))
                .hasValueSatisfying(position -> assertThat(position.line()).isEqualTo(5));
    }

    @Test
    void firstCarriedAtOrBelow_isEmptyWhereEveryValueSitsWhereItWasWritten() {
        // when / then - /requests/1 is not a prefix of /requests/10, nor /requests/0's children of it
        assertThat(index().firstCarriedAtOrBelow("/requests/1")).isEmpty();
        assertThat(index().firstCarriedAtOrBelow("/requests/10")).isEmpty();
    }
}
