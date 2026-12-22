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

import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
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

    private static TestSuite loaded() {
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
}
