/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FuncNameTest {

    @ParameterizedTest
    @CsvSource({
        "isEqualTo, equalto, isequalto, false",
        "EQUALTO, equalto, equalto, false",
        "' contains ', contains, contains, false",
        "isNotEqualTo, equalto, isequalto, true",
        "notEqualTo, equalto, equalto, true",
        "!isEqualTo, equalto, isequalto, true",
        "isNotIsoDateTime, isodatetime, isisodatetime, true",
        "!isNotEqualTo, notequalto, isnotequalto, true",
        ">=, >=, >=, false"
    })
    void parse_normalisesTheSpelling(String spelling, String name, String unstripped, boolean negated) {
        // when / then
        assertThat(FuncName.parse(spelling)).isEqualTo(new FuncName(name, unstripped, negated));
    }

    @Test
    void parse_throwsForNull() {
        // when / then
        assertThatThrownBy(() -> FuncName.parse(null)).isInstanceOf(BratException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"isIsoDateTime", "isoDateTime", "notIsoDateTime", "isNotIsoDateTime", "!ISISODATETIME"})
    void names_holdsForEverySpellingOfTheFunc(String spelling) {
        // when / then
        assertThat(FuncName.parse(spelling).names("isIsoDateTime")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"isDateTime", "!isNotIsoDateTime", "iso"})
    void names_isFalseForAnotherFunc(String spelling) {
        // when / then
        assertThat(FuncName.parse(spelling).names("isIsoDateTime")).isFalse();
    }

    @Test
    void names_throwsForNull() {
        // when / then
        assertThatThrownBy(() -> FuncName.parse("isEqualTo").names(null)).isInstanceOf(BratException.class);
    }
}
