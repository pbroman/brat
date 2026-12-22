/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import dev.pbroman.brat.core.data.TestSuite;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuitePathUtilsTest {

    @Test
    void root_isTheSuitesName() {
        // given
        var suite = new TestSuite("order api", null, null, null, null, null, null, null, null, null, null, null);

        // when / then
        assertThat(SuitePathUtils.root(suite)).isEqualTo("order api");
    }

    @Test
    void child_joinsTheParentsPathAndTheNameWithTheDelimiter() {
        // when / then
        assertThat(SuitePathUtils.child("order api/happy path", "create [a b]"))
                .isEqualTo("order api/happy path/create [a b]");
    }

    @Test
    void segments_splitsAtEveryDelimiterTheReverseOfChild() {
        // given
        var path = SuitePathUtils.child(SuitePathUtils.child("order api", "happy path"), "create [a]");

        // when / then
        assertThat(SuitePathUtils.segments(path)).containsExactly("order api", "happy path", "create [a]");
    }

    @Test
    void segments_keepsTheEmptySegmentOfALeadingTrailingOrDoubledDelimiter() {
        // when / then
        assertThat(SuitePathUtils.segments("/a")).containsExactly("", "a");
        assertThat(SuitePathUtils.segments("a/")).containsExactly("a", "");
        assertThat(SuitePathUtils.segments("a//b")).containsExactly("a", "", "b");
    }

    @Test
    void segments_ofTheEmptyPathIsOneEmptySegment() {
        // when / then
        assertThat(SuitePathUtils.segments("")).containsExactly("");
    }

    @Test
    void segments_isUnmodifiable() {
        // when / then
        assertThatThrownBy(() -> SuitePathUtils.segments("a/b").add("c"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
