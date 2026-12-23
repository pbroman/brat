/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.listener.RunControl;
import dev.pbroman.brat.core.api.reporting.ReporterContext;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.data.result.RequestStatus;
import dev.pbroman.brat.core.data.result.RunResult;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.core.rendering.OutcomeRendererRuleDispatcher;
import dev.pbroman.brat.core.rendering.rules.ConsoleOutcomeRendererRule;
import dev.pbroman.brat.core.reporting.ConsoleRunReporter;
import dev.pbroman.brat.core.runner.RunPlanner;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A suite whose suite, requests, template and case carry tags, launched from the classpath as a consumer
 * launches one: its template is found in {@code templates/} beside it.
 */
class SelectionTest extends EndToEndTestBase {

    private static final String SUITE = "classpath:suites/selection/users-by-tag.brat.yaml";

    private static Suite loaded() {
        var launch = Launch.of(SUITE).withParams(Map.of("env.baseUrl", baseUrl()));
        return new LaunchReader(BRAT.loader(), BRAT.environmentReader())
                .read(launch)
                .suite();
    }

    @Test
    void load_bindsTheTagsTheSuiteItsRequestsItsTemplateAndItsCasesGive() {
        // when
        var suite = loaded();

        // then - each request's own; the suite's are inherited when a run selects, not copied down
        assertThat(suite.tags()).containsExactly("users");
        assertThat(suite.requests())
                .extracting(Request::name, Request::tags)
                .containsExactly(
                        tuple("create the user", List.of()),
                        tuple("read the user", List.of("smoke")),
                        tuple("read a user that does not exist", List.of("smoke", "negative")),
                        tuple("create refuses a username [empty]", List.of("negative")),
                        tuple("create refuses a username [blank]", List.of("negative", "slow")),
                        tuple("delete the user", List.of()));
    }

    @Test
    void run_byPathSendsTheRequestWithItsSuitesSetupAndTeardown() {
        // when
        var result = run(Selector.ALL.selecting("users by tag/read the user"));

        // then
        assertThat(result.failed()).isFalse();
        assertThat(namesRun(result)).containsExactly("create the user", "read the user", "delete the user");
    }

    @Test
    void run_byPathRunsEveryCaseWrittenUnderThatName() {
        // when
        var result = run(Selector.ALL.selecting("users by tag/create refuses a username"));

        // then
        assertThat(result.failed()).isFalse();
        assertThat(namesRun(result))
                .containsExactly(
                        "create the user",
                        "create refuses a username [empty]",
                        "create refuses a username [blank]",
                        "delete the user");
    }

    @Test
    void run_byTagLeavesOutWhatIsExcluded() {
        // when
        var result = run(Selector.ALL.tagged("negative").excludingTags("slow"));

        // then
        assertThat(result.failed()).isFalse();
        assertThat(namesRun(result))
                .containsExactly(
                        "create the user",
                        "read a user that does not exist",
                        "create refuses a username [empty]",
                        "delete the user");
    }

    @Test
    void run_ofASetupRequestByItsPathSendsNothingElse() {
        // when
        var result = run(Selector.ALL.selecting("users by tag/create the user"));

        // then - its teardown did not run either, so the user is still there
        assertThat(result.failed()).isFalse();
        assertThat(namesRun(result)).containsExactly("create the user");
        assertThat(crud.get("/all").toString()).contains("dora");
    }

    @Test
    void run_ofATeardownRequestAloneFailsNamingTheSetupThatWasNotSelected() {
        // when - it reads the id its setup would have captured
        var result = run(Selector.ALL.selecting("users by tag/delete the user"));

        // then
        assertThat(result.requestResults())
                .singleElement()
                .satisfies(deleted -> assertThat(deleted.status())
                        .isInstanceOfSatisfying(
                                RequestStatus.Errored.class,
                                errored -> assertThat(errored.message())
                                        .contains("'doraId'")
                                        .contains("users by tag/create the user")
                                        .contains("That request is not selected")));
    }

    @Test
    void run_saysInTheConsoleReportThatItWasPartial() {
        // given
        var buffer = new ByteArrayOutputStream();
        var renderer = new OutcomeRendererRuleDispatcher(List.of(new ConsoleOutcomeRendererRule()));
        var console = new ConsoleRunReporter(new PrintStream(buffer, true, StandardCharsets.UTF_8))
                .create(new ReporterContext(Map.of(), renderer));
        var plan = RunPlanner.plan(Selector.ALL.tagged("smoke"), loaded());

        // when
        var result = BRAT.run(plan, environment(Map.of()), List.of(console), RunControl.create());

        // then - its setup and teardown are counted in both rows
        assertThat(result.plan()).isSameAs(plan);
        assertThat(buffer.toString(StandardCharsets.UTF_8).replaceAll(" +", " "))
                .contains("selected 4 of 6 requests tag smoke")
                .contains("requests 4 passed 4");
    }

    private static RunResult run(Selector selector) {
        return BRAT.run(RunPlanner.plan(selector, loaded()), environment(Map.of()), List.of(), RunControl.create());
    }

    private static List<String> namesRun(RunResult result) {
        return result.requestResults().stream()
                .map(requestResult -> requestResult.coordinates().name())
                .toList();
    }
}
