/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loading a suite from a real file, and what an author is told when the file is wrong.
 *
 * <p>The loader's rules are pinned by unit tests and are not repeated here. What only this module
 * reaches is the file itself: a resource read off the classpath, its name carried into the error as
 * the origin, and an anchored document surviving composition all the way into a run.
 */
class LoadingTest extends EndToEndTestBase {

    /** The credential-shaped value in the broken suite. Nothing about an error may contain it. */
    private static final String MUST_NOT_LEAK = "do-not-print-me-anywhere";

    @Test
    void load_namesTheResourceAndThePositionAndNeverTheValue() {
        // when
        var thrown = assertThatThrownBy(() -> suite("suites/broken/unknown-key.brat.yaml"));

        // then — the resource, the key and where it sat
        thrown.isInstanceOf(BratException.class)
                .hasMessageContaining("suites/broken/unknown-key.brat.yaml")
                .hasMessageContaining("responsActions")
                .hasMessageMatching("(?s).*line \\d+, column \\d+.*");

        // and — a suite file may hold a credential, and an error travels into CI logs
        thrown.hasMessageNotContaining(MUST_NOT_LEAK).hasMessageNotContaining("Bearer");
    }

    @Test
    void load_namesTheParentOfAMisIndentedKey() {
        // when
        var thrown = assertThatThrownBy(() -> suite("suites/broken/mis-indented-body.brat.yaml"));

        // then — 'body' landed under 'headers', and the message says where rather than what to change
        thrown.isInstanceOf(BratException.class)
                .hasMessageContaining("suites/broken/mis-indented-body.brat.yaml")
                .hasMessageContaining("'body' under 'headers' is not a String")
                .hasMessageContaining("line 12, column 9");
    }

    @Test
    void load_namesTheTemplatesLineAndTheCallForAnErrorInATemplate() {
        // given
        var launch = Launch.of("classpath:suites/broken/templated/undeclared-arg.brat.yaml");

        // when
        var thrown = assertThatThrownBy(() -> new LaunchReader(BRAT.loader(), BRAT.environmentReader()).read(launch));

        // then - where the typo is, in the template, and where the template was used, in the suite
        thrown.isInstanceOf(BratException.class)
                .hasMessageContaining("usernmae")
                .hasMessageContaining("suites/broken/templated/templates/typo.brat-template.yaml")
                .hasMessageContaining("at line 11, column 11")
                .hasMessageContaining(
                        "used at classpath:suites/broken/templated/undeclared-arg.brat.yaml line 6, " + "column 5");
    }

    @Test
    void run_resolvesAnchorsAndMergeKeysInAFileThatThenRuns() {
        // when — the second request inherits the first's definition and overrides its url
        var suite = suite("suites/anchored-requests.brat.yaml");
        var result = run(suite, Map.of());

        // then — every assertion of both requests ran, which is what says the merge key resolved
        assertPassed(result, suite);
        assertThat(result.requestResults()).hasSize(2);
    }
}
