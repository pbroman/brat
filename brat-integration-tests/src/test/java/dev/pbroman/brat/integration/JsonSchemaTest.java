/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration;

import java.util.Map;

import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.integration.support.EndToEndTestBase;
import org.junit.jupiter.api.Test;

/**
 * A response checked against a JSON Schema included from a file.
 */
class JsonSchemaTest extends EndToEndTestBase {

    @Test
    void run_matchesAResponseAgainstAnIncludedSchema() {
        // given
        var suite = new LaunchReader(BRAT.loader(), BRAT.environmentReader())
                .read(Launch.of("classpath:suites/json-schema/json-schema.brat.yaml"))
                .suite();

        // when
        var result = run(suite, Map.of("username", "emma"));

        // then
        assertPassed(result, suite);
    }
}
