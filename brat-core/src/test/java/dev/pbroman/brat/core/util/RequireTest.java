/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.util.ArrayList;
import java.util.List;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequireTest {

    @Test
    void nonNull_doesNothingForANonNullValue() {
        // when / then
        assertThatCode(() -> Require.nonNull("a value", "must be set")).doesNotThrowAnyException();
    }

    @Test
    void nonNull_throwsWithTheGivenMessageForANullValue() {
        // when / then
        assertThatThrownBy(() -> Require.nonNull(null, "the value must be set"))
                .isInstanceOf(BratException.class)
                .hasMessage("the value must be set");
    }

    @Test
    void nonBlank_doesNothingForAValueWithContent() {
        // when / then
        assertThatCode(() -> Require.nonBlank("a value", "must be set")).doesNotThrowAnyException();
    }

    @Test
    void nonBlank_doesNotTrimTheValueItAccepts() {
        // when / then - whitespace around content is content's business, not a guard's
        assertThatCode(() -> Require.nonBlank("  a value  ", "must be set")).doesNotThrowAnyException();
    }

    @Test
    void nonBlank_throwsWithTheGivenMessageForANullValue() {
        // when / then
        assertThatThrownBy(() -> Require.nonBlank(null, "the value must be set"))
                .isInstanceOf(BratException.class)
                .hasMessage("the value must be set");
    }

    @Test
    void nonBlank_throwsWithTheGivenMessageForAnEmptyValue() {
        // when / then
        assertThatThrownBy(() -> Require.nonBlank("", "the value must be set"))
                .isInstanceOf(BratException.class)
                .hasMessage("the value must be set");
    }

    @Test
    void nonBlank_throwsWithTheGivenMessageForAWhitespaceOnlyValue() {
        // when / then - whitespace only is blank, not a one-character value
        assertThatThrownBy(() -> Require.nonBlank(" \t\n ", "the value must be set"))
                .isInstanceOf(BratException.class)
                .hasMessage("the value must be set");
    }

    @Test
    void noNullElements_doesNothingForAListWithoutNulls() {
        // when / then
        assertThatCode(() -> Require.noNullElements(List.of("a", "b"), "must be set"))
                .doesNotThrowAnyException();
    }

    @Test
    void noNullElements_doesNothingForAnEmptyList() {
        // when / then
        assertThatCode(() -> Require.noNullElements(List.of(), "must be set")).doesNotThrowAnyException();
    }

    @Test
    void noNullElements_throwsWithTheGivenMessageForANullList() {
        // when / then
        assertThatThrownBy(() -> Require.noNullElements(null, "the list must be set"))
                .isInstanceOf(BratException.class)
                .hasMessage("the list must be set");
    }

    @Test
    void noNullElements_throwsWithTheGivenMessageForAListHoldingNull() {
        // given
        var list = new ArrayList<String>();
        list.add("a");
        list.add(null);

        // when / then
        assertThatThrownBy(() -> Require.noNullElements(list, "no element may be null"))
                .isInstanceOf(BratException.class)
                .hasMessage("no element may be null");
    }
}
