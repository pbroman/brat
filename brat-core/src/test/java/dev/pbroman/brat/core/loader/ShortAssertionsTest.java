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

class ShortAssertionsTest {

    private static final String ORIGIN = "file:/work/users.brat.yaml";
    private static final String FIRST = "/requests/0/responseActions/assertions/0";

    private static YamlDocument compose(String yaml) {
        return YamlComposer.compose(yaml, YamlLimits.SUITE);
    }

    private static YamlDocument rewrite(String yaml) {
        return ShortAssertions.rewrite(compose(yaml), ORIGIN);
    }

    /** A suite with one assertion, whose first line is line 6, its keys from column 9. */
    private static String withAssertion(String assertion) {
        return """
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                      - %s
                """.formatted(assertion.strip().replace("\n", "\n        "));
    }

    private static String short201() {
        return "${response.statusCode}: 201";
    }

    private static String long201() {
        return "a: ${response.statusCode}\nfunc: matchesShape\nb: 201";
    }

    // ---------- what it becomes ----------

    @Test
    void rewrite_givesWhatTheLongFormGives() {
        // when / then
        assertThat(rewrite(withAssertion(short201())).root())
                .isEqualTo(compose(withAssertion(long201())).root());
    }

    @Test
    void rewrite_keepsTheValueAsItIs() {
        // when
        var result = rewrite(withAssertion("""
                ${response.json.$}:
                  id: !is uuid
                  n: [1, null]
                """));

        // then
        assertThat(YamlTreeUtils.first(result.root(), value -> value instanceof Map<?, ?> map && map.containsKey("b")))
                .map(YamlTreeUtils.Match::value)
                .contains(Map.of(
                        "a",
                        "${response.json.$}",
                        "func",
                        "matchesShape",
                        "b",
                        Map.of(
                                "id",
                                new ShapePattern(Kind.IS, "uuid"),
                                "n",
                                Arrays.asList(new BigDecimal("1"), null))));
    }

    @Test
    void rewrite_keepsTheOtherKeysAndTheirOrder() {
        // when
        var result = rewrite(withAssertion("""
                severity: WARN
                ${response.statusCode}: 201
                message: no
                sevrity: x
                """));

        // then - one binding does not know included
        assertThat(YamlTreeUtils.first(result.root(), value -> value instanceof Map<?, ?> map && map.containsKey("b")))
                .hasValueSatisfying(match -> assertThat(((Map<?, ?>) match.value()).keySet())
                        .map(String::valueOf)
                        .containsExactly("severity", "a", "func", "b", "message", "sevrity"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer ${vars.token}", "\"${response.json.$['a/b~c']}\"", "\"$${x}\""})
    void rewrite_takesAnyKeyThatHoldsAToken(String key) {
        // when
        var result = rewrite(withAssertion(key + ": x"));

        // then
        var written = key.replace("\"", "");
        assertThat(YamlTreeUtils.first(result.root(), written::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains(FIRST + "/a");
        assertThat(result.positions().asMap().keySet().stream().filter(pointer -> pointer.startsWith(FIRST + "/")))
                .containsExactlyInAnyOrder(FIRST + "/a", FIRST + "/func", FIRST + "/b");
    }

    // ---------- where one may stand ----------

    @Test
    void rewrite_reachesEveryRequestOfEverySuite() {
        // given
        var yaml = """
                requests:
                  - responseActions:
                      assertions:
                        - func: isNotNull
                        - %1$s
                  - responseActions: { assertions: ["${response.statusCode}": 201] }
                subSuites:
                  - subSuites:
                      - requests:
                          - responseActions:
                              assertions:
                                - %1$s
                """.formatted(short201());

        // when
        var result = rewrite(yaml);

        // then
        assertThat(result.positions().asMap().keySet().stream().filter(pointer -> pointer.endsWith("/b")))
                .containsExactlyInAnyOrder(
                        "/requests/0/responseActions/assertions/1/b",
                        "/requests/1/responseActions/assertions/0/b",
                        "/subSuites/0/subSuites/0/requests/0/responseActions/assertions/0/b");
        assertThat(YamlTreeUtils.first(
                        result.root(),
                        value -> value instanceof Map<?, ?> map && map.containsKey("${response.statusCode}")))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "name: users\n",
                "requests: 5\nsubSuites: [x, { requests: { a: 1 } }]\n",
                "requests: [x, { responseActions: 5 }, { responseActions: { assertions: [5, null, { a: 1 }] } }]\n",
                "skipCondition: { \"${env.stage}\": prod }\n",
                "requests: [{ flowControl: { repeatUntil: { condition: { \"${response.body}\": x } } } }]\n",
                "requests: [{ responseActions: { assertions: [{ func: isNull, chain: [{ \"${vars.x}\": 1 }] }] } }]\n",
                "requests: [{ responseActions: { setVars: { \"${vars.x}\": 1 } } }]\n",
                "requests: [{ requestDefinition: { body: { json: { assertions: [{ \"${vars.x}\": 1 }] } } } }]\n"
            })
    void rewrite_returnsADocumentWithoutOneAsItIs(String yaml) {
        // given
        var document = compose(yaml);

        // when / then
        assertThat(ShortAssertions.rewrite(document, ORIGIN)).isSameAs(document);
    }

    @Test
    void rewrite_doesNotModifyTheDocument() {
        // given
        var yaml = withAssertion(short201());
        var document = compose(yaml);

        // when
        ShortAssertions.rewrite(document, ORIGIN);

        // then
        assertThat(document.root()).isEqualTo(compose(yaml).root());
        assertThat(document.positions().asMap())
                .isEqualTo(compose(yaml).positions().asMap());
    }

    // ---------- positions ----------

    @Test
    void rewrite_placesWhatItWritesWhereTheKeyWasAndTheValuesWhereTheyWere() {
        // given
        var yaml = withAssertion("""
                severity: WARN
                ${response.json.$}:
                  id: !is
                    greaterThan: 5
                """);

        // when
        var positions = rewrite(yaml).positions();

        // then
        var key = new SourcePosition(7, 9);
        assertThat(positions.at(FIRST + "/a")).contains(key);
        assertThat(positions.at(FIRST + "/func")).contains(key);
        assertThat(positions.at(FIRST + "/b")).contains(key);
        assertThat(positions.at(FIRST + "/b/id")).contains(new SourcePosition(8, 11));
        assertThat(positions.at(FIRST + "/b/id/greaterThan")).contains(new SourcePosition(9, 13));
        assertThat(positions.at(FIRST + "/severity")).contains(new SourcePosition(6, 9));
        assertThat(positions.at("/requests/0/name")).contains(new SourcePosition(3, 5));
        assertThat(positions.asMap().keySet()).noneMatch(pointer -> pointer.contains("${"));
    }

    @Test
    void rewrite_keepsOneAssertionsPositionsApartFromTheNext() {
        // given - eleven, so that one pointer is the start of another
        var assertions = "\n        - ${response.statusCode}: { n: 1 }".repeat(11);
        var yaml = "requests:\n  - responseActions:\n      assertions:" + assertions + "\n";

        // when
        var positions = rewrite(yaml).positions();

        // then
        for (var i = 0; i < 11; i++) {
            var pointer = "/requests/0/responseActions/assertions/" + i;
            assertThat(positions.at(pointer + "/b/n")).map(SourcePosition::line).contains(4 + i);
        }
    }

    // ---------- what is refused ----------

    @Test
    void rewrite_rejectsTwoShortKeysAtTheSecond() {
        // when / then
        assertThatThrownBy(() -> rewrite(withAssertion("${response.statusCode}: 201\n${response.body}: x")))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'${response.statusCode}'")
                .hasMessageContaining("'${response.body}'")
                .hasMessageContaining("one assertion per '-'")
                .hasMessageEndingWith("at line 7, column 9");
    }

    @ParameterizedTest
    @CsvSource({"a, x", "func, isEqualTo", "b, 204"})
    void rewrite_rejectsOneBesideAKeyItStandsFor(String key, String value) {
        // when / then
        assertThatThrownBy(() -> rewrite(withAssertion(key + ": " + value + "\n" + short201())))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'${response.statusCode}'")
                .hasMessageContaining("'" + key + "'")
                .hasMessageEndingWith("at line 7, column 9");
    }

    @ParameterizedTest
    @ValueSource(strings = {" null", " ~", ""})
    void rewrite_rejectsNoValueAndPointsAtIsNull(String value) {
        // when / then
        assertThatThrownBy(() -> rewrite(withAssertion("${response.json.$.deletedAt}:" + value)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'${response.json.$.deletedAt}'")
                .hasMessageContaining("'!is null'")
                .hasMessageEndingWith("at line 6, column 9");
    }

    @Test
    void rewrite_neverQuotesAValue() {
        // when / then - an expected value may be a literal credential
        for (var assertion : List.of(
                "${response.body}: s3cr3t\n${response.statusCode}: s3cr3t", "${response.body}: s3cr3t\nb: s3cr3t")) {
            assertThatThrownBy(() -> rewrite(withAssertion(assertion)))
                    .isInstanceOf(BratException.class)
                    .hasMessageNotContaining("s3cr3t");
        }
    }
}
