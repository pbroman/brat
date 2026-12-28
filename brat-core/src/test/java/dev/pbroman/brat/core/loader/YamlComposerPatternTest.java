/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.ShapePattern.Kind;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@code !is}, {@code !any}, {@code !each} and {@code !oneOf} become when a document is composed.
 */
class YamlComposerPatternTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";

    private static YamlDocument compose(String yaml) {
        return YamlComposer.compose(yaml, YamlLimits.SUITE);
    }

    private static Object valueOfB(YamlDocument document) {
        return ((Map<?, ?>) document.root()).get("b");
    }

    @ParameterizedTest
    @CsvSource({"number, number", "null, null", "5, 5", "true, true", "'\"notBlank\"', notBlank"})
    void compose_holdsAScalarAfterATagAsText(String written, String held) {
        // when
        var document = compose("b: !is " + written + "\n");

        // then
        assertThat(valueOfB(document)).isEqualTo(new ShapePattern(Kind.IS, held));
        assertThat(document.writtenNulls()).isEmpty();
    }

    @Test
    void compose_holdsNullForNothingAfterTheTag() {
        // when / then
        assertThat(valueOfB(compose("b: !any\n"))).isEqualTo(new ShapePattern(Kind.ANY, null));
        assertThat(valueOfB(compose("b: !any\nc: 1\n"))).isEqualTo(new ShapePattern(Kind.ANY, null));
    }

    @Test
    void compose_tellsQuotedEmptyTextFromNothing() {
        // when / then
        assertThat(valueOfB(compose("b: !any \"\"\n"))).isEqualTo(new ShapePattern(Kind.ANY, ""));
    }

    @Test
    void compose_convertsAMappingOrAListAfterATagAsItWouldWithout() {
        // when
        var func = valueOfB(compose("b: !is { func: isBetween, args: { min: 0, max: \"9\" } }\n"));
        var oneOf = valueOfB(compose("b: !oneOf [null, 1, active]\n"));

        // then
        assertThat(func)
                .isEqualTo(new ShapePattern(
                        Kind.IS, Map.of("func", "isBetween", "args", Map.of("min", new BigDecimal("0"), "max", "9"))));
        assertThat(oneOf).isEqualTo(new ShapePattern(Kind.ONE_OF, Arrays.asList(null, new BigDecimal("1"), "active")));
    }

    @Test
    void compose_recordsANullWrittenInsideAPattern() {
        // when / then
        assertThat(compose("b: !oneOf [null, !is email]\n").writtenNulls()).containsExactly("/b/0");
    }

    @Test
    void compose_nestsPatternsAndIndexesTheirContentsAsIfUntagged() {
        // when
        var document = compose("""
                b: !each
                  - sku: !is string
                    tags: !each
                      - !oneOf [a, !any ]
                """);

        // then
        var tag = new ShapePattern(Kind.ONE_OF, List.of("a", new ShapePattern(Kind.ANY, null)));
        assertThat(valueOfB(document))
                .isEqualTo(new ShapePattern(
                        Kind.EACH,
                        List.of(Map.of(
                                "sku",
                                new ShapePattern(Kind.IS, "string"),
                                "tags",
                                new ShapePattern(Kind.EACH, List.of(tag))))));
        var positions = document.positions();
        assertThat(positions.at("/b")).contains(new SourcePosition(1, 1));
        assertThat(positions.at("/b/0")).contains(new SourcePosition(2, 5));
        assertThat(positions.at("/b/0/sku")).contains(new SourcePosition(2, 5));
        assertThat(positions.at("/b/0/tags/0")).contains(new SourcePosition(4, 9));
        assertThat(positions.at("/b/0/tags/0/0")).contains(new SourcePosition(4, 17));
    }

    @Test
    void compose_holdsAnUnquotedPlaceholderAfterATag() {
        // when / then
        assertThat(valueOfB(compose("b: !is {{kind}}\n")))
                .isEqualTo(new ShapePattern(Kind.IS, new UnquotedPlaceholder("kind")));
    }

    @Test
    void compose_resolvesAnchorsAndMergeKeysInsideAPattern() {
        // when
        var document = compose("a: &range { func: isBetween }\nb: !is { <<: *range, args: { min: \"0\" } }\n");

        // then
        assertThat(valueOfB(document))
                .isEqualTo(new ShapePattern(Kind.IS, Map.of("func", "isBetween", "args", Map.of("min", "0"))));
    }

    @Test
    void compose_refusesInsideAPatternWhatItRefusesAnywhere() {
        // when / then
        assertThatThrownBy(() -> compose("b: !each\n  - sku: !thing 1\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("Unknown tag '!thing' at line 2");
        assertThatThrownBy(() -> compose("b: !is { func: a, func: b }\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("Duplicate key 'func'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"!is", "!any", "!each", "!oneOf"})
    void compose_refusesAPatternOnAKey(String tag) {
        // when / then
        assertThatThrownBy(() -> compose("a: 1\n" + tag + " b: 1\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'" + tag + "' on a key at line 2, column 1")
                .hasMessageContaining("after the key");
    }

    @Test
    void compose_namesThePatternsAmongTheTagsItTakes() {
        // when / then - the likeliest mistakes are a pattern's name mistyped
        assertThatThrownBy(() -> compose("b: !eahc [1]\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!eahc'")
                .hasMessageContaining("'!is', '!any', '!each', '!oneOf'");
    }

    @Test
    void compose_takesPatternsInAnIncludedFileAndAsItsRoot() {
        // given
        IncludeSource source =
                (path, from) -> new SourceDocument("!each\n- sku: !is string\n", "file:/work/items.yaml");

        // when
        var document = YamlComposer.compose("b: !include items.yaml\n", YamlLimits.SUITE, ORIGIN, source);

        // then
        assertThat(valueOfB(document))
                .isEqualTo(new ShapePattern(Kind.EACH, List.of(Map.of("sku", new ShapePattern(Kind.IS, "string")))));
        assertThat(document.positions().at("/b/0/sku"))
                .contains(new SourcePosition(2, 3)
                        .inFile("file:/work/items.yaml")
                        .via("included", new SourcePosition(1, 4).inFile(ORIGIN)));
    }

    @Test
    void tree_ignoresTheTags() {
        // when / then
        assertThat(YamlComposer.tree("b: !each [!is x]\n", YamlLimits.SUITE)).isEqualTo(Map.of("b", List.of("x")));
    }
}
