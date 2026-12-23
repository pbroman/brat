/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.loader.SuiteLoader;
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

    @Test
    void requestsByPath_holdsEveryRequestAtAnyDepthAndOfAnyPhase() {
        // given
        var suite = SuiteLoader.httpOnly().load("""
                name: s
                subSuites:
                  - name: a
                    requests:
                      - name: r
                        requestDefinition: {url: http://a}
                    subSuites:
                      - name: deep
                        requests:
                          - name: r
                            requestDefinition: {url: http://deep}
                  - name: b
                    requests:
                      - name: r
                        requestDefinition: {url: http://b}
                requests:
                  - name: logout
                    phase: teardown
                    requestDefinition: {url: http://x}
                  - name: login
                    phase: setup
                    requestDefinition: {url: http://x}
                """);

        // when
        var requests = SuitePathUtils.requestsByPath(suite);

        // then - a suite's own in declaration order, then its sub-suites'
        assertThat(requests.keySet()).containsExactly("s/logout", "s/login", "s/a/r", "s/a/deep/r", "s/b/r");
        assertThat(requests.get("s/a/deep/r"))
                .isSameAs(suite.subSuites()
                        .getFirst()
                        .subSuites()
                        .getFirst()
                        .requests()
                        .getFirst());
    }

    @Test
    void requestsByPath_isEmptyForASuiteWithNoRequests() {
        // given
        var suite = SuiteLoader.httpOnly().load("""
                name: s
                subSuites:
                  - name: empty
                """);

        // when / then
        assertThat(SuitePathUtils.requestsByPath(suite)).isEmpty();
    }

    @Test
    void requestsByPath_isUnmodifiable() {
        // given
        var requests = SuitePathUtils.requestsByPath(SuiteLoader.httpOnly().load("name: s"));

        // when / then
        assertThatThrownBy(() -> requests.put("s/r", null)).isInstanceOf(UnsupportedOperationException.class);
    }
}
