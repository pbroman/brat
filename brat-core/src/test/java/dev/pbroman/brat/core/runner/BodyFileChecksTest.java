/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import dev.pbroman.brat.core.data.HttpBody;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BodyFileChecksTest {

    @TempDir
    Path dir;

    private static Request requestWithBody(String name, HttpBody body) {
        var definition = new HttpRequestDefinition("http://url", "GET", body, null);
        return new Request(name, null, null, null, null, null, null, null, null, null, definition, null, null);
    }

    private static TestSuite suite(List<Request> requests, List<TestSuite> subSuites) {
        return new TestSuite("suite", null, null, null, null, null, null, null, null, null, requests, subSuites);
    }

    private static RunPlan all(TestSuite suite) {
        return RunPlanner.plan(Selector.ALL, suite);
    }

    @Test
    void check_passesWhenEveryTokenFreeBodyFileExists() throws IOException {
        // given
        var file = dir.resolve("order.json");
        Files.writeString(file, "{}");
        var suite = suite(List.of(requestWithBody("one", HttpBody.file("file:" + file))), null);

        // when / then
        assertThatCode(() -> BodyFileChecks.check(all(suite), null)).doesNotThrowAnyException();
    }

    @Test
    void check_throwsNamingEveryMissingFile() {
        // given - one launch per typo is the cost of reporting only the first
        var suite = suite(
                List.of(
                        requestWithBody("one", HttpBody.file("file:" + dir.resolve("first.json"))),
                        requestWithBody("two", HttpBody.file("file:" + dir.resolve("second.json")))),
                null);

        // then
        assertThatThrownBy(() -> BodyFileChecks.check(all(suite), null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("first.json")
                .hasMessageContaining("second.json");
    }

    @Test
    void check_namesTheRequestThatDeclaredTheMissingFile() {
        // given
        var suite = suite(
                List.of(requestWithBody("create an order", HttpBody.file("file:" + dir.resolve("x.json")))), null);

        // then - the path of the request, so an author can find the key that named it
        assertThatThrownBy(() -> BodyFileChecks.check(all(suite), null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("create an order");
    }

    @Test
    void check_skipsAPathHoldingAToken() {
        // given - it may name a different file per environment, so its unresolved text proves nothing
        var suite = suite(List.of(requestWithBody("one", HttpBody.file("file:" + dir + "/${env.stage}.json"))), null);

        // when / then
        assertThatCode(() -> BodyFileChecks.check(all(suite), null)).doesNotThrowAnyException();
    }

    @Test
    void check_walksSubSuites() {
        // given
        var nested = suite(List.of(requestWithBody("deep", HttpBody.file("file:" + dir.resolve("deep.json")))), null);
        var root = suite(null, List.of(nested));

        // then
        assertThatThrownBy(() -> BodyFileChecks.check(all(root), null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("deep.json");
    }

    @Test
    void check_ignoresRequestsWithNoFileBody() {
        // given
        var suite = suite(
                List.of(
                        requestWithBody("raw", HttpBody.raw("{}")),
                        requestWithBody("none", null),
                        new Request(
                                "no definition",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null)),
                null);

        // when / then
        assertThatCode(() -> BodyFileChecks.check(all(suite), null)).doesNotThrowAnyException();
    }

    @Test
    void check_resolvesABarePathAgainstTheSuiteLocation() throws IOException {
        // given - the suite sits beside the body file and names it without a prefix
        var file = dir.resolve("order.json");
        Files.writeString(file, "{}");
        var suite = suite(List.of(requestWithBody("one", HttpBody.file("order.json"))), null);

        // when / then
        assertThatCode(() -> BodyFileChecks.check(all(suite), "file:" + dir.resolve("orders.yaml")))
                .doesNotThrowAnyException();
    }

    @Test
    void check_throwsWhenABarePathHasNoSuiteLocation() {
        // given - a null suite location is legal until something needs resolving against it
        var suite = suite(List.of(requestWithBody("one", HttpBody.file("order.json"))), null);

        // then
        assertThatThrownBy(() -> BodyFileChecks.check(all(suite), null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("order.json");
    }

    @Test
    void check_ignoresARequestThePlanDoesNotRun() {
        // given - the refunds part is still being written, its body file with it
        var suite = suite(
                List.of(
                        requestWithBody("finished", HttpBody.raw("{}")),
                        requestWithBody("unfinished", HttpBody.file("file:" + dir.resolve("not-yet.json")))),
                null);
        var plan = RunPlanner.plan(Selector.ALL.selecting("suite/finished"), suite);

        // when / then
        assertThatCode(() -> BodyFileChecks.check(plan, null)).doesNotThrowAnyException();
    }

    @Test
    void check_coversEveryRequestThePlanRuns() {
        // given - a setup request runs with the selected one, without being named
        var definition = new HttpRequestDefinition(
                "http://url", "GET", HttpBody.file("file:" + dir.resolve("login.json")), null);
        var login = new Request(
                "login", null, null, null, null, null, null, null, Phase.SETUP, null, definition, null, null);
        var suite = suite(
                List.of(
                        login,
                        requestWithBody("one", HttpBody.file("file:" + dir.resolve("one.json"))),
                        requestWithBody("two", HttpBody.file("file:" + dir.resolve("two.json")))),
                null);
        var plan = RunPlanner.plan(Selector.ALL.selecting("suite/one"), suite);

        // when / then
        assertThatThrownBy(() -> BodyFileChecks.check(plan, null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("login.json")
                .hasMessageContaining("one.json")
                .hasMessageNotContaining("two.json");
    }

    @Test
    void check_throwsWhenThePlanIsNull() {
        assertThatThrownBy(() -> BodyFileChecks.check(null, null)).isInstanceOf(BratException.class);
    }
}
