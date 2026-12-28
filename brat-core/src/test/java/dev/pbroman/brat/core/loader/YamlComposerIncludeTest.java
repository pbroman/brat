/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.pbroman.brat.core.exception.BratException;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@code !include} becomes when a document is composed.
 */
class YamlComposerIncludeTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";
    private static final String FILE = "file:/work/api/user.json";

    private static YamlDocument compose(String yaml, String included) {
        return YamlComposer.compose(yaml, YamlLimits.SUITE, ORIGIN, (path, from) -> new SourceDocument(included, FILE));
    }

    private static SourcePosition inFile(int line, int column, SourcePosition includedAt) {
        return new SourcePosition(line, column).inFile(FILE).via("included", includedAt.inFile(ORIGIN));
    }

    @Test
    void compose_putsAnIncludedJsonFileWhereItIsWritten() {
        // given
        var json = "{\n\t\"name\": \"Jane\",\n\t\"age\": 30,\n\t\"tags\": [\"a\", null]\n}";

        // when
        var document = compose("a: 1\nb: !include user.json\nc: [x, !include user.json]\n", json);

        // then
        var user = Map.of("name", "Jane", "age", new BigDecimal("30"), "tags", Arrays.asList("a", null));
        assertThat(document.root()).isEqualTo(Map.of("a", new BigDecimal("1"), "b", user, "c", List.of("x", user)));
    }

    @Test
    void compose_readsAnIncludedYamlFileWithItsAnchorsAndPlaceholders() {
        // when
        var document = compose("b: !include user.yaml\n", "x: &x {n: 1}\ny: *x\nz: {{status}}\n");

        // then
        var one = Map.of("n", new BigDecimal("1"));
        assertThat(document.root())
                .isEqualTo(Map.of("b", Map.of("x", one, "y", one, "z", new UnquotedPlaceholder("status"))));
    }

    @ParameterizedTest
    @CsvSource({"'\"text\"', text", "true, true", "null, "})
    void compose_includesASingleValue(String content, String expected) {
        // when
        var document = compose("b: !include value.json\n", content);

        // then
        assertThat(((Map<?, ?>) document.root()).get("b"))
                .satisfies(value ->
                        assertThat(value == null ? null : value.toString()).isEqualTo(expected));
        assertThat(document.writtenNulls()).isEqualTo(expected == null ? Set.of("/b") : Set.of());
    }

    @Test
    void compose_handsTheSourceThePathAsWrittenAndTheDocumentsOrigin() {
        // given
        var asked = new ArrayList<String>();
        IncludeSource source = (path, from) -> {
            asked.add(path + " from " + from);
            return new SourceDocument("1", path);
        };

        // when
        YamlComposer.compose("a: !include ../a.json\nb: !include \"b c.json\"\n", YamlLimits.SUITE, ORIGIN, source);

        // then
        assertThat(asked).containsExactly("../a.json from " + ORIGIN, "b c.json from " + ORIGIN);
    }

    @Test
    void compose_placesIncludedValuesInTheirFileAndWhereTheyWereIncluded() {
        // when
        var document = compose("a: 1\nb: !include user.json\nc:\n  - !include user.json\n", "{\n  \"n\": [\n    5]}");

        // then
        var atB = new SourcePosition(2, 4);
        var positions = document.positions();
        assertThat(positions.at("/b")).contains(inFile(1, 1, atB));
        assertThat(positions.at("/b/n")).contains(inFile(2, 3, atB));
        assertThat(positions.at("/b/n/0")).contains(inFile(3, 5, atB));
        assertThat(positions.at("/c/0/n")).contains(inFile(2, 3, new SourcePosition(4, 5)));
        assertThat(positions.at("/c")).contains(new SourcePosition(3, 1));
    }

    @Test
    void compose_keepsTheWrittenNullsOfAnIncludedFileUnderTheirPointers() {
        // when
        var document = compose("a: ~\nb: !include user.yaml\n", "x: null\ny:\n");

        // then
        assertThat(document.writtenNulls()).containsExactlyInAnyOrder("/a", "/b/x");
    }

    @ParameterizedTest
    @ValueSource(strings = {"b: !include {a: 1}", "b: !include [a.json]", "b: !include", "b: !include \" \""})
    void compose_rejectsAnIncludeWithoutAPath(String yaml) {
        // when / then
        assertThatThrownBy(() -> compose("a: 1\n" + yaml + "\n", "1"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!include' takes the path of a file")
                .hasMessageContaining("at line 2, column 4");
    }

    @Test
    void compose_rejectsATokenInThePath() {
        // when / then
        assertThatThrownBy(() -> compose("b: !include \"${env.stage}/user.json\"\n", "1"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("${")
                .hasMessageContaining("read when the suite loads")
                .hasMessageContaining("at line 1, column 4");
    }

    @Test
    void compose_rejectsAPlaceholderInThePathNamingTheWayRound() {
        // when / then
        assertThatThrownBy(() -> compose("b: !include \"expected/{{user}}.json\"\n", "1"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("{{")
                .hasMessageContaining("'args'")
                .hasMessageContaining("at line 1, column 4");
    }

    @Test
    void compose_rejectsAnIncludeOnAKey() {
        // when / then
        assertThatThrownBy(() -> compose("!include b: 1\n", "1"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!include' on a key at line 1, column 1");
    }

    @Test
    void compose_namesAFileTheSourceCannotReadAndWhy() {
        // given
        IncludeSource source = (path, from) -> {
            throw new BratException("nothing at file:/work/api/usr.json");
        };

        // when / then
        assertThatThrownBy(() -> YamlComposer.compose("b: !include usr.json\n", YamlLimits.SUITE, ORIGIN, source))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'usr.json'")
                .hasMessageContaining("at line 1, column 4")
                .hasMessageContaining("nothing at file:/work/api/usr.json");
    }

    @ParameterizedTest
    @CsvSource({
        "'{\"a\": 1, \"a\": 2}', Duplicate key 'a'",
        "'{\"a\": ', is not valid YAML",
        "'', The included document is empty",
        "'a: !include other.json', An included file takes only the patterns",
        "'a: !remove', An included file takes only the patterns",
        "'!remove a: 1', An included file takes only the patterns",
        "'a: !thing 1', An included file takes only the patterns"
    })
    void compose_namesTheFileItRefusesAndWhereItWasIncluded(String content, String reason) {
        // when / then
        assertThatThrownBy(() -> compose("a: 1\nb: !include user.json\n", content))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("Cannot include 'user.json' at line 2, column 4: " + FILE + ": ")
                .hasMessageContaining(reason);
    }

    @Test
    void compose_readsAnIncludedFileWithinItsLimits() {
        // given
        var tooLarge = "\"" + "x".repeat(3 * 1024 * 1024) + "\"";

        // when / then
        assertThatThrownBy(() -> compose("b: !include user.json\n", tooLarge))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("The included document exceeds the 3 MB limit");
    }

    @Test
    void compose_limitsTheValuesAllIncludedFilesHoldTogether() {
        // given - half a million elements and the list itself
        var half = "[" + "1,".repeat(499_999) + "1]";

        // when / then
        assertThat(((Map<?, ?>) compose("a: !include half.json\n", half).root()).get("a"))
                .asInstanceOf(InstanceOfAssertFactories.LIST)
                .hasSize(500_000);
        assertThatThrownBy(() -> compose("a: !include half.json\nb: !include half.json\n", half))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000")
                .hasMessageContaining("at line 2, column 4");
    }

    @Test
    void compose_includesNothingWithoutASource() {
        // when / then
        assertThatThrownBy(() -> YamlComposer.compose("b: !include user.json\n", YamlLimits.SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'user.json'")
                .hasMessageContaining("loaded without a source of included files");
    }

    @Test
    void compose_throwsForANullSource() {
        // when / then
        assertThatThrownBy(() -> YamlComposer.compose("a: 1\n", YamlLimits.SUITE, ORIGIN, null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void tree_ignoresTheTag() {
        // when / then
        assertThat(YamlComposer.tree("b: !include user.json\n", YamlLimits.SUITE))
                .isEqualTo(Map.of("b", "user.json"));
    }
}
