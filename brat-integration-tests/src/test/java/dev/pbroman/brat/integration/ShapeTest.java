/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.util.Map;

import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.result.AssertionResult;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Responses matched against shapes, written in the suite and included from a file.
 */
class ShapeTest extends EndToEndTestBase {

    private static Suite shapeSuite(String name) {
        return new LaunchReader(BRAT.loader(), BRAT.environmentReader())
                .read(Launch.of("classpath:suites/shape/" + name))
                .suite();
    }

    @Test
    void run_matchesShapesInTheSuiteAndInAnIncludedFile() {
        // given
        var suite = shapeSuite("shape.brat.yaml");

        // when
        var result = run(suite, Map.of("username", "emma"));

        // then
        assertPassed(result, suite);
        assertThat(result.requestResults()).hasSize(2);
    }

    @Test
    void run_saysWhereAResponseDiffers() {
        // when
        var result = run(shapeSuite("shape-fails.brat.yaml"), Map.of("username", "emma"));

        // then
        var assertion = result.requestResults()
                .getFirst()
                .responseActionsResult()
                .assertionResults()
                .getFirst();
        assertThat(assertion.passed()).isFalse();
        assertThat(assertion.differences())
                .extracting(Difference::path)
                .containsExactly("$.email", "$.age", "$.roles[0]", "$.nickname", "$.createdAt");
    }

    @Test
    void run_checksShortAssertionsOnTheStatusCodeAHeaderAndTheBody() {
        // given
        var suite = shapeSuite("short-assertions.brat.yaml");

        // when
        var result = run(suite, Map.of("username", "emma"));

        // then
        assertPassed(result, suite);
        assertThat(result.requestResults()).hasSize(2);
    }

    @Test
    void run_saysWhereAShortAssertionDiffers() {
        // when
        var result = run(shapeSuite("short-assertions-fail.brat.yaml"), Map.of("username", "emma"));

        // then
        var assertions =
                result.requestResults().getFirst().responseActionsResult().assertionResults();
        assertThat(assertions).noneMatch(AssertionResult::passed);
        assertThat(assertions)
                .flatExtracting(AssertionResult::differences)
                .extracting(Difference::path)
                .containsExactly("$", "$", "$.username");
    }
}
