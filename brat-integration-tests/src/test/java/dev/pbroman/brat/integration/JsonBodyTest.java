/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.util.Map;

import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonBodyTest extends EndToEndTestBase {

    @Test
    void run_sendsAJsonBodyTheServerReadsWithItsTypes() {
        // when
        var suite = suite("suites/json-body.brat.yaml");
        var result = run(suite, Map.of("username", "carol \"the\" grün"));

        // then
        assertPassed(result, suite);
    }

    @Test
    void run_reportsTheContentTypeItAddedAndTheBodyAsSent() {
        // when
        var result = run("suites/json-body.brat.yaml", Map.of("username", "carol"));

        // then - the header no one wrote says where it came from, and the body is shown whole
        var sent = (HttpRequestDefinition) result.requestResults().getFirst().requestDefinition();
        assertThat(sent.getHeaders()).containsEntry("Content-Type", "application/json");
        assertThat(sent.getOutcomes().get("header.Content-Type").reportingString())
                .isEqualTo("body json → application/json");
        assertThat(sent.getOutcomes().get("body.json").reportingString()).contains("\"carol\"");
        assertThat(sent.getOutcomes().get("body.json/username").reportingString())
                .isEqualTo("${env.username} → carol");
    }

    @Test
    void run_sendsAnEscapedTokenAsText() {
        // when
        var suite = suite("suites/literal-token.brat.yaml");
        var result = run(suite, Map.of("username", "dora", "price", "5"));

        // then
        assertPassed(result, suite);
        var sent = (HttpRequestDefinition) result.requestResults().getFirst().requestDefinition();
        assertThat(sent.getOutcomes().get("body.json/roles/0").reportingString())
                .isEqualTo("Dear $${firstName} → Dear ${firstName}");
    }
}
