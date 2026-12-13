/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuiteExpanderTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";
    private static final String TEMPLATE_ORIGIN = "file:/work/api/templates/temp-user.brat-template.yaml";
    private static final Set<String> PROTOCOLS = Set.of("http");

    private static final String TEMP_USER = """
            requests:
              - name: create user
                requestDefinition:
                  url: http://x/users
            """;

    private static final String SUITE = """
            name: users
            defaults:
              http:
                headers:
                  Accept: application/json
            requests:
              - template: temp-user
            """;

    @Test
    void expand_expandsTemplatesThenAppliesDefaultsToWhatTheyGive() {
        // when
        var result = SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", TEMP_USER), PROTOCOLS);

        // then
        assertThat(result.root())
                .isEqualTo(Map.of(
                        "name",
                        "users",
                        "requests",
                        List.of(Map.of(
                                "name",
                                "create user",
                                "requestDefinition",
                                Map.of("headers", Map.of("Accept", "application/json"), "url", "http://x/users")))));
    }

    @Test
    void expand_placesEveryValueWhereItWasWritten() {
        // when
        var result = SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", TEMP_USER), PROTOCOLS);

        // then - the template's url in its file, the inherited header in the suite's defaults
        var call = new SourcePosition(7, 5);
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(4, 7).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
        assertThat(result.positions().at("/requests/0/requestDefinition/headers/Accept"))
                .hasValue(new SourcePosition(5, 7)
                        .via(
                                SuiteDefaults.INHERITED_BY,
                                new SourcePosition(2, 5).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call)));
    }

    @Test
    void expand_leavesWhatBindingAndTheChecksRejectInTheTree() {
        // given - an unknown key, and two requests of one name
        var yaml = """
                name: users
                requests:
                  - name: twin
                    requestDefnition:
                      url: http://x
                  - name: twin
                """;

        // when
        var result = SuiteExpander.expand(yaml, ORIGIN, TemplateSource.NONE, PROTOCOLS);

        // then
        assertThat(result.root())
                .isEqualTo(YamlComposer.compose(yaml, YamlLimits.SUITE).root());
    }

    @Test
    void expand_passesTheExpandersWarningsToTheConsumer() {
        // given
        var warnings = new ArrayList<String>();

        // when
        SuiteExpander.expand("name: \"{{users}}\"\n", ORIGIN, TemplateSource.NONE, PROTOCOLS, warnings::add);

        // then
        assertThat(warnings)
                .singleElement()
                .satisfies(warning ->
                        assertThat(warning).startsWith(ORIGIN + ": ").contains("'{{users}}' is sent as written"));
    }

    @Test
    void expand_rejectsWhatTheComposerRejectsWithinTheSuitesLimits() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand("", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("The suite document is empty");
    }

    @Test
    void expand_rejectsADocumentThatIsNotAMapping() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand("- name: users\n", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("A suite document must be a mapping");
    }

    @Test
    void expand_rejectsWhatTheTemplateExpanderRejects() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\nrequests:\n  - template: temp-user\n", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("without a template source");
    }

    @Test
    void expand_rejectsWhatApplyingDefaultsRejects() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndefaults:\n  ftp: {}\n", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'ftp' under 'defaults' is not a protocol this loader knows");
    }

    @Test
    void expand_rejectsARemoveNoMergeConsumedAtIt() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndescription: !remove\n", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'!remove' found nothing to remove")
                .hasMessageEndingWith("at line 2, column 1");
    }

    @Test
    void expand_rejectsAnUnquotedPlaceholderLeftInTheSuiteAtIt() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndescription: {{text}}\n", ORIGIN, TemplateSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("this file is not a template")
                .hasMessageEndingWith("at line 2, column 1");
    }

    /**
     * A source holding one template, at {@link #TEMPLATE_ORIGIN}.
     *
     * @param name its name
     * @param content its document
     * @return the source
     */
    private static TemplateSource only(String name, String content) {
        return asked ->
                asked.equals(name) ? Optional.of(new TemplateDocument(content, TEMPLATE_ORIGIN)) : Optional.empty();
    }
}
