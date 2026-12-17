/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.result.RequestResult;
import dev.pbroman.brat.core.data.result.RunResult;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A suite of templates, cases and defaults, launched from the classpath as a consumer launches one: its
 * templates are found in {@code templates/} beside it.
 */
class TemplatesTest extends EndToEndTestBase {

    private static final String SUITE = "classpath:suites/users/users.brat.yaml";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Launch launch() {
        return Launch.of(SUITE).withParams(Map.of("env.baseUrl", baseUrl()));
    }

    private static RequestResult named(RunResult result, String name) {
        return result.requestResults().stream()
                .filter(request -> name.equals(request.coordinates().name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no request named " + name));
    }

    private static HttpRequestDefinition sent(RunResult result, String name) {
        return (HttpRequestDefinition) named(result, name).requestDefinition();
    }

    private static JsonNode bodySent(RunResult result, String name) {
        return JSON.readTree(sent(result, name).getBody().getPayload());
    }

    @Test
    void run_passesEveryAssertionTheTemplatesAndCasesMake() {
        // given
        var launch = launch();

        // when
        var result = BRAT.run(launch);

        // then
        assertPassed(
                result,
                new LaunchReader(BRAT.loader(), BRAT.environmentReader())
                        .read(launch)
                        .suite());
    }

    @Test
    void run_runsTheRequestsTheTemplatesAndCasesMakeInTheirPhasesOrder() {
        // when
        var result = BRAT.run(launch());

        // then - setup first, the suite's own in order, each case after the other, teardown last
        assertThat(result.requestResults())
                .extracting(request -> request.coordinates().name())
                .containsExactly(
                        "create temporary user alice",
                        "read alice",
                        "create refuses an invalid body [username missing]",
                        "create refuses an invalid body [age of the wrong type]",
                        "create refuses a bad username [empty]",
                        "create refuses a bad username [blank]",
                        "create refuses a bad username [missing]",
                        "create refuses a bad username [not text]",
                        "delete temporary user alice");
        // and - the teardown removed alice
        assertThat(crud.get("/all").size()).isZero();
    }

    @Test
    void run_sendsEachCasesBody() {
        // when
        var result = BRAT.run(launch());

        // then - a case's override changes one field, a removal drops one, an arg fills a whole value
        assertThat(bodySent(result, "create refuses an invalid body [username missing]"))
                .isEqualTo(JSON.readTree("{\"age\": 30}"));
        assertThat(bodySent(result, "create refuses an invalid body [age of the wrong type]"))
                .isEqualTo(JSON.readTree("{\"username\": \"carol\", \"age\": \"thirty\"}"));
        assertThat(bodySent(result, "create refuses a bad username [blank]"))
                .isEqualTo(JSON.readTree("{\"username\": \"   \"}"));
        assertThat(bodySent(result, "create refuses a bad username [missing]"))
                .isEqualTo(JSON.readTree("{\"username\": null}"));
        assertThat(bodySent(result, "create refuses a bad username [not text]"))
                .isEqualTo(JSON.readTree("{\"username\": {\"first\": \"carol\"}}"));
    }

    @Test
    void run_sendsTheDefaultsHeaderWithEveryRequestTheTemplatesIncluded() {
        // when
        var result = BRAT.run(launch());

        // then
        for (var name : List.of("create temporary user alice", "read alice", "delete temporary user alice")) {
            assertThat(sent(result, name).getHeaders()).as(name).containsEntry("Accept", "application/json");
        }
    }
}
