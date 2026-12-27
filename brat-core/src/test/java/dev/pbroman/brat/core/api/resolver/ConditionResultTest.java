/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionResultTest {

    private static final Difference ZIP = new Difference.Missing("$.zip");

    @Test
    void of_isTheVerdictWithoutDifferences() {
        // when / then
        assertThat(ConditionResult.of(true)).isEqualTo(new ConditionResult(true, List.of()));
        assertThat(ConditionResult.of(false)).isEqualTo(new ConditionResult(false, List.of()));
        assertThat(ConditionResult.holds()).isEqualTo(ConditionResult.of(true));
    }

    @Test
    void differs_doesNotHoldAndKeepsTheDifferencesInOrder() {
        // given
        var city = new Difference.Unexpected("$.city");

        // when
        var result = ConditionResult.differs(ZIP, city);

        // then
        assertThat(result.passed()).isFalse();
        assertThat(result.differences()).containsExactly(ZIP, city);
    }

    @Test
    void differs_throwsWithoutADifference() {
        // when / then
        assertThatThrownBy(ConditionResult::differs).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ConditionResult.differs((Difference[]) null)).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ConditionResult.differs(ZIP, null)).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForDifferencesOfAConditionThatHolds() {
        // when / then
        assertThatThrownBy(() -> new ConditionResult(true, List.of(ZIP))).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForNullDifferencesOrANullAmongThem() {
        // when / then
        assertThatThrownBy(() -> new ConditionResult(false, null)).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new ConditionResult(false, Arrays.asList(ZIP, null)))
                .isInstanceOf(BratException.class);
    }

    @Test
    void differences_areACopyNobodyCanChange() {
        // given
        var differences = new ArrayList<>(List.of(ZIP));
        var result = new ConditionResult(false, differences);

        // when
        differences.clear();

        // then
        assertThat(result.differences()).containsExactly(ZIP);
        assertThatThrownBy(() -> result.differences().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void negated_isTheOppositeWithoutDifferences() {
        // when / then
        assertThat(ConditionResult.differs(ZIP).negated()).isEqualTo(ConditionResult.holds());
        assertThat(ConditionResult.holds().negated()).isEqualTo(ConditionResult.of(false));
    }
}
