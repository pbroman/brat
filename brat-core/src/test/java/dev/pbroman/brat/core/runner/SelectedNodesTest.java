/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.loader.SuiteLoader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SelectedNodesTest {

    private static final TestSuite SUITE = SuiteLoader.httpOnly().load("""
            name: s
            requests:
              - name: login
                phase: setup
                requestDefinition: {url: http://x}
                responseActions:
                  setVars: {token: "${response.json.$.token}"}
              - name: logout
                phase: teardown
                requestDefinition: {url: http://x}
            subSuites:
              - name: a
                requests:
                  - name: r
                    requestDefinition: {url: http://x}
                    responseActions:
                      setVars: {orderId: "${response.json.$.id}"}
              - name: ab
                subSuites:
                  - name: deep
                    requests:
                      - name: r
                        requestDefinition: {url: http://x}
              - name: empty
            """);

    private static SelectedNodes selecting(String path) {
        return SelectedNodes.of(RunPlanner.plan(Selector.ALL.selecting(path), SUITE));
    }

    private static SelectedNodes all() {
        return SelectedNodes.of(RunPlanner.plan(Selector.ALL, SUITE));
    }

    @Test
    void runs_isTrueForTheSelectedRequestsOfAnyPhase() {
        // when
        var nodes = selecting("s/ab/deep/r");

        // then
        assertThat(nodes.runs("s/ab/deep/r")).isTrue();
        assertThat(nodes.runs("s/login")).isTrue();
        assertThat(nodes.runs("s/logout")).isTrue();
        assertThat(nodes.runs("s/a/r")).isFalse();
    }

    @Test
    void runs_isFalseForAPathThePlanDoesNotHold() {
        assertThat(selecting("s/a/r").runs("s/nothing")).isFalse();
    }

    @Test
    void runs_isTrueForEveryPathWhenAllIsSelected() {
        // when
        var nodes = all();

        // then
        assertThat(nodes.runs("s/a/r")).isTrue();
        assertThat(nodes.runs("s/nothing")).isTrue();
    }

    @Test
    void isActive_isTrueForEverySuiteAboveASelectedRequest() {
        // when
        var nodes = selecting("s/ab/deep/r");

        // then
        assertThat(nodes.isActive("s")).isTrue();
        assertThat(nodes.isActive("s/ab")).isTrue();
        assertThat(nodes.isActive("s/ab/deep")).isTrue();
    }

    @Test
    void isActive_comparesWholeNames() {
        // then - s/a is a prefix of s/ab, not a suite above it
        assertThat(selecting("s/ab/deep/r").isActive("s/a")).isFalse();
    }

    @Test
    void isActive_isTrueForASuiteWhoseSetupRequestIsSelectedAlone() {
        // when
        var nodes = selecting("s/login");

        // then
        assertThat(nodes.isActive("s")).isTrue();
        assertThat(nodes.isActive("s/a")).isFalse();
    }

    @Test
    void isActive_isTrueForASuiteWithNoRequestsOnlyWhenAllIsSelected() {
        assertThat(all().isActive("s/empty")).isTrue();
        assertThat(selecting("s/a/r").isActive("s/empty")).isFalse();
    }

    @Test
    void captures_isTrueForAVarARequestThePlanRunsCaptures() {
        // when
        var nodes = selecting("s/a/r");

        // then - the setup request's, which runs with the selected one, and its own
        assertThat(nodes.captures("token")).isTrue();
        assertThat(nodes.captures("orderId")).isTrue();
    }

    @Test
    void captures_isFalseForAVarOnlyAnUnselectedRequestCapturesOrNoneDoes() {
        // when
        var nodes = selecting("s/ab/deep/r");

        // then
        assertThat(nodes.captures("orderId")).isFalse();
        assertThat(nodes.captures("nobody")).isFalse();
    }
}
