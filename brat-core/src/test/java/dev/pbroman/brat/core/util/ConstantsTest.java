/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConstantsTest {

    @Test
    void yamlExtensions_areYamlThenYml() {
        // then
        assertThat(Constants.YAML_EXTENSIONS).containsExactly(".yaml", ".yml");
    }

    @Test
    void suiteExtensions_areBratBeforeEachYamlExtensionInItsOrder() {
        // then
        assertThat(Constants.SUITE_EXTENSIONS).containsExactly(".brat.yaml", ".brat.yml");
    }

    @Test
    void templateExtensions_areBratTemplateBeforeEachYamlExtensionInItsOrder() {
        // then
        assertThat(Constants.TEMPLATE_EXTENSIONS).containsExactly(".brat-template.yaml", ".brat-template.yml");
    }

    @Test
    void templateExtensions_endNoTemplateFileAsASuiteFile() {
        // given - a template beside a suite must never count as a second suite
        var template = "temp-user" + Constants.TEMPLATE_EXTENSIONS.getFirst();

        // then
        assertThat(Constants.SUITE_EXTENSIONS).noneMatch(template::endsWith);
    }
}
