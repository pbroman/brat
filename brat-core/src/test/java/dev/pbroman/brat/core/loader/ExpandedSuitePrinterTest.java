/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static dev.pbroman.brat.core.loader.TreeAssertions.assertSameTree;
import static org.assertj.core.api.Assertions.assertThat;

class ExpandedSuitePrinterTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";
    private static final String HEADER =
            "# file:/work/api/users.brat.yaml, expanded: templates, cases and defaults applied\n";
    private static final String TEMPLATE_ORIGIN = "file:/work/api/templates/temp-user.brat-template.yaml";

    private static final String TEMP_USER = """
            requests:
              - name: create user
                requestDefinition:
                  url: http://x/users
            """;

    // ---------- the header ----------

    @Test
    void print_beginsWithAHeaderNamingTheOrigin() {
        // when
        var printed = ExpandedSuitePrinter.print(expanded("name: users\n"), ORIGIN);

        // then
        assertThat(printed).startsWith(HEADER);
    }

    @Test
    void print_beginsWithTheHeaderAloneForNoOrigin() {
        // when
        var printed = ExpandedSuitePrinter.print(expanded("name: users\n"), null);

        // then
        assertThat(printed).startsWith("# expanded: templates, cases and defaults applied\n");
    }

    // ---------- layout ----------

    @Test
    void print_writesMappingsAndListsInBlockStyleKeepingKeyOrder() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x/users
                      headers:
                        Accept: application/json
                    responseActions:
                      assertions:
                        - a: x
                          func: isEqualTo
                          b: y
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(yaml), ORIGIN);

        // then - the suite's own values, so no comment
        assertThat(printed).isEqualTo(HEADER + yaml);
    }

    @Test
    void print_writesAListInAListOnTheItemsLineAndEmptyOnesInFlowStyle() {
        // given
        var yaml = """
                name: users
                constants:
                  grid:
                    - - 1
                      - 2
                    - []
                  none: {}
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(yaml), ORIGIN);

        // then
        assertThat(printed).isEqualTo(HEADER + yaml);
    }

    @Test
    void print_endsWithALineBreak() {
        // when
        var printed = ExpandedSuitePrinter.print(expanded("name: users\n"), ORIGIN);

        // then
        assertThat(printed).endsWith("name: users\n");
    }

    // ---------- values ----------

    @Test
    void print_writesAnOrdinaryStringPlain() {
        // when
        var printed = ExpandedSuitePrinter.print(
                expanded("name: create user\nconstants:\n  url: \"${env.baseUrl}/orders\"\n"), ORIGIN);

        // then
        assertThat(printed).contains("name: create user\n", "url: ${env.baseUrl}/orders\n");
    }

    @Test
    void print_quotesAStringYamlWouldReadAsSomethingElse() {
        // given
        var constants = new LinkedHashMap<String, Object>();
        constants.put("flag", "true");
        constants.put("count", "42");
        constants.put("empty", "");
        constants.put("nothing", "null");

        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("constants", constants)), ORIGIN);

        // then
        assertThat(printed).contains("flag: \"true\"\n", "count: \"42\"\n", "empty: \"\"\n", "nothing: \"null\"\n");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "true",
                "False",
                "42",
                "4.2",
                "1e3",
                "0x1F",
                ".inf",
                "",
                "null",
                "~",
                " leading",
                "trailing ",
                "a: b",
                "#x",
                "x #y",
                "- x",
                "-",
                "*a",
                "&a",
                "!x",
                "{x}",
                "[x]",
                "%x",
                "@x",
                "`x",
                "'x",
                "\"x",
                "x\\y",
                "a\tb",
                "ü",
                "😀",
                "...x",
                "x:",
                "a\rb",
                "bell\u0007",
                "\uFEFFbom",
                "x\u0085y",
                "x\u2028y",
                "back\\slash \"quoted\": x",
                "…",
                "${env.x}",
                "{{x}}",
                "a,b",
                "?x",
                "|x",
                ">x"
            })
    void print_writesAStringThatReadsBackAsItself(String value) {
        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("name", value)), ORIGIN);

        // then
        assertThat(readBack(printed)).isEqualTo(Map.of("name", value));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "line one\nline two\n", "no final break\nx", "two breaks\n\n", "\n leading", "  indented\nx\n",
                "\ttabbed\nx\n", "blank\n  \nline\n", "\n\n", "windows\r\nbreaks\r\n", "bell\u0007\nx\n"
            })
    void print_writesAStringWithALineBreakThatReadsBackAsItself(String value) {
        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("name", value)), ORIGIN);

        // then
        assertThat(readBack(printed)).isEqualTo(Map.of("name", value));
    }

    @Test
    void print_writesAStringWithLineBreaksAsALiteralBlock() {
        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("name", "line one\nline two\n")), ORIGIN);

        // then
        assertThat(printed).endsWith("name: |\n  line one\n  line two\n");
    }

    @Test
    void print_writesAListItemWithLineBreaksAsALiteralBlock() {
        // given
        var root = new LinkedHashMap<String, Object>();
        root.put("lines", List.of("one\ntwo\n", "x"));

        // when
        var printed = ExpandedSuitePrinter.print(document(root), ORIGIN);

        // then
        assertThat(printed).endsWith("lines:\n  - |\n    one\n    two\n  - x\n");
        assertSameTree(readBack(printed), root);
    }

    @Test
    void print_writesAnEmptyRootAsAnEmptyMapping() {
        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of()), ORIGIN);

        // then
        assertThat(printed).isEqualTo(HEADER + "{}\n");
    }

    @Test
    void print_writesANumberOfAnyTypeInPlainNotation() {
        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("count", 42L)), ORIGIN);

        // then
        assertThat(printed).endsWith("count: 42\n");
    }

    @Test
    void print_writesAKeyAsAStringThatReadsBackAsItself() {
        // given
        var headers = new LinkedHashMap<String, Object>();
        headers.put("200", "a");
        headers.put("true", "b");
        headers.put("two\nlines", "c");
        headers.put("X-Plain", "d");

        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("constants", headers)), ORIGIN);

        // then
        assertSameTree(readBack(printed), Map.of("constants", headers));
        assertThat(printed).contains("  X-Plain: d\n", "  \"200\": a\n");
    }

    @Test
    void print_writesANumberInPlainNotationKeepingItsScale() {
        // given
        var constants = new LinkedHashMap<String, Object>();
        constants.put("price", new BigDecimal("9.90"));
        constants.put("thousand", new BigDecimal("1E+3"));
        constants.put("count", new BigDecimal("3"));

        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("constants", constants)), ORIGIN);

        // then
        assertThat(printed).contains("  price: 9.90\n", "  thousand: 1000\n", "  count: 3\n");
    }

    @Test
    void print_writesBooleansAndNullsAsYamlDoes() {
        // given
        var constants = new LinkedHashMap<String, Object>();
        constants.put("enabled", true);
        constants.put("disabled", false);
        constants.put("nothing", null);

        // when
        var printed = ExpandedSuitePrinter.print(document(Map.of("constants", constants)), ORIGIN);

        // then
        assertThat(printed).contains("  enabled: true\n", "  disabled: false\n", "  nothing: null\n");
    }

    // ---------- comments ----------

    @Test
    void print_commentsATemplatesRequestOnceAboveTheLineItBeginsOn() {
        // when
        var printed = ExpandedSuitePrinter.print(
                expanded("name: users\nrequests:\n  - template: temp-user\n", Map.of("temp-user", TEMP_USER)), ORIGIN);

        // then - the item and its name begin on one line; the values inside it share its origin
        assertThat(printed).isEqualTo(HEADER + """
                        name: users
                        requests:
                          # %1$s line 2, column 5, used at line 3, column 5
                          - name: create user
                            requestDefinition:
                              url: http://x/users
                        """.formatted(TEMPLATE_ORIGIN));
    }

    @Test
    void print_commentsACallSiteKeyInsideATemplatesRequestByItsOwnOrigin() {
        // given
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    requestDefinition:
                      method: HEAD
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(suite, Map.of("temp-user", TEMP_USER)), ORIGIN);

        // then - the merged request is the call's; what the template gave inside it is the template's
        assertThat(printed).isEqualTo(HEADER + """
                        name: users
                        requests:
                          # %1$s line 2, column 5, used at line 3, column 5
                          - name: create user
                            requestDefinition:
                              # %1$s line 4, column 7, used at line 3, column 5
                              url: http://x/users
                              method: HEAD
                        """.formatted(TEMPLATE_ORIGIN));
    }

    @Test
    void print_commentsAListItemAndTheFirstKeyItHoldsOutermostFirst() {
        // given
        var suite = """
                name: users
                requests:
                  - name: read
                    cases:
                      - name: a
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(suite), ORIGIN);

        // then - the request is placed in the case; its name where the case wrote it
        assertThat(printed).isEqualTo(HEADER + """
                        name: users
                        requests:
                          # line 3, column 5, in case 'a' at line 5, column 9
                          # line 5, column 9
                          - name: read [a]
                        """);
    }

    @Test
    void print_commentsAnInheritedDefault() {
        // given
        var suite = """
                name: users
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(suite), ORIGIN);

        // then
        assertThat(printed).contains("""
                              # line 4, column 5, inherited by the request at line 7, column 5
                              headers:
                                Accept: application/json
                              url: http://x
                        """);
    }

    @Test
    void print_writesALineBreakInACommentAsASpace() {
        // given
        var suite = """
                name: users
                requests:
                  - name: read
                    cases:
                      - name: "two\\nlines"
                """;
        var document = expanded(suite);

        // when
        var printed = ExpandedSuitePrinter.print(document, ORIGIN);

        // then
        assertThat(printed).contains("  # line 3, column 5, in case 'two lines' at line 5, column 9\n");
        assertSameTree(readBack(printed), document.root());
    }

    @Test
    void print_commentsNoValueWithoutAPosition() {
        // given - nothing in the index, so every value compares as the suite's own
        var request = new LinkedHashMap<String, Object>();
        request.put("name", "read");
        request.put("requestDefinition", Map.of("url", "http://x"));
        var root = new LinkedHashMap<String, Object>();
        root.put("name", "users");
        root.put("requests", List.of(request));

        // when
        var printed = ExpandedSuitePrinter.print(document(root), ORIGIN);

        // then
        assertThat(printed).isEqualTo(HEADER + """
                        name: users
                        requests:
                          - name: read
                            requestDefinition:
                              url: http://x
                        """);
    }

    @Test
    void print_commentsNoValueOfTheSuiteItself() {
        // when
        var printed = ExpandedSuitePrinter.print(
                expanded("name: users\nrequests:\n  - name: read\n    requestDefinition:\n      url: http://x\n"),
                ORIGIN);

        // then
        assertThat(printed.lines().filter(line -> line.strip().startsWith("#"))).containsExactly(HEADER.strip());
    }

    // ---------- reading it back ----------

    @Test
    void print_readsBackAsTheDocumentsTree() {
        // given - templates, cases, defaults, a json body with numbers, a multi-line raw body
        var suite = """
                name: users
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - template: temp-user
                  - name: create
                    requestDefinition:
                      url: http://x/users
                      body:
                        json:
                          price: "{{price}}"
                          tags: []
                          note: null
                    cases:
                      - name: cheap
                        args:
                          price: 9.90
                      - name: dear
                        args:
                          price: 1e3
                  - name: raw
                    requestDefinition:
                      url: http://x/raw
                      body:
                        raw: |
                          {
                            "a": 1
                          }
                """;
        var document = expanded(suite, Map.of("temp-user", TEMP_USER));

        // when
        var printed = ExpandedSuitePrinter.print(document, ORIGIN);

        // then
        assertSameTree(readBack(printed), document.root());
    }

    @Test
    void print_leavesTheDocumentAsItIs() {
        // given
        var document = expanded("name: users\nrequests:\n  - template: temp-user\n", Map.of("temp-user", TEMP_USER));
        var before = expanded("name: users\nrequests:\n  - template: temp-user\n", Map.of("temp-user", TEMP_USER));

        // when
        ExpandedSuitePrinter.print(document, ORIGIN);

        // then
        assertThat(document.root()).isEqualTo(before.root());
    }

    /**
     * {@code yaml}, expanded with no templates.
     *
     * @param yaml a suite document
     * @return the expanded document
     */
    private static YamlDocument expanded(String yaml) {
        return expanded(yaml, Map.of());
    }

    /**
     * {@code yaml}, expanded with {@code templates}, each at an origin under {@code /work/api/templates/}.
     *
     * @param yaml a suite document
     * @param templates content by name
     * @return the expanded document
     */
    private static YamlDocument expanded(String yaml, Map<String, String> templates) {
        TemplateSource source = name -> Optional.ofNullable(templates.get(name))
                .map(content ->
                        new SourceDocument(content, "file:/work/api/templates/" + name + ".brat-template.yaml"));
        return SuiteExpander.expand(yaml, ORIGIN, source, IncludeSource.NONE, Set.of("http"), warning -> {});
    }

    /**
     * A document whose tree is {@code root} and whose index is empty, as for values the suite wrote itself.
     *
     * @param root the tree
     * @return the document
     */
    private static YamlDocument document(Map<String, Object> root) {
        return new YamlDocument(new LinkedHashMap<>(root), new SourceIndex(Map.of()));
    }

    /**
     * {@code printed}, composed again.
     *
     * @param printed printed YAML
     * @return its tree
     */
    private static Object readBack(String printed) {
        return YamlComposer.compose(printed, YamlLimits.SUITE).root();
    }

    // ---------- patterns ----------

    private static final String SHAPED = """
            name: users
            skipCondition:
              func: matchesShape
              b:
                id: !is uuid
                nothing: !is "null"
                extra: !any
                nickname?: !is string
                age: !is
                  func: isBetween
                  args:
                    min: 0
                roles: !each
                  - !is string
                items: !each
                  - sku: !is string
                    tag: !oneOf
                      - null
                      - !is
                        - text
                        - notBlank
                        - startsWith: x
                      - !any
            """;

    @Test
    void print_writesAPatternAsItsTagThenWhatItHolds() {
        // when
        var printed = ExpandedSuitePrinter.print(expanded(SHAPED), ORIGIN);

        // then
        assertThat(printed).isEqualTo(HEADER + SHAPED);
    }

    @Test
    void print_writesPatternsThatReadBackAsThemselves() {
        // given
        var document = expanded(SHAPED);

        // when / then
        assertSameTree(readBack(ExpandedSuitePrinter.print(document, ORIGIN)), document.root());
    }

    @Test
    void print_commentsAPatternFromElsewhereOnce() {
        // given
        var template = """
                args:
                  id:
                requests:
                  - name: read
                    skipCondition:
                      func: matchesShape
                      b:
                        id: "{{id}}"
                """;
        var suite = """
                name: users
                requests:
                  - template: read
                    args:
                      id: !each
                        - !is uuid
                """;

        // when
        var printed = ExpandedSuitePrinter.print(expanded(suite, Map.of("read", template)), ORIGIN);

        // then - the pattern is the suite's own value inside the template's request
        assertThat(printed).containsPattern("# line 5, column 7\\n +id: !each\\n +- !is uuid\\n");
        assertThat(printed.lines().filter(line -> line.contains("# line 5, column 7")))
                .hasSize(1);
    }
}
