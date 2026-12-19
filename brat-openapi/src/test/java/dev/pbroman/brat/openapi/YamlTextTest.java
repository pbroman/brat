/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static org.assertj.core.api.Assertions.assertThat;

class YamlTextTest {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "OPEN",
                "http://localhost:8080",
                "health check",
                "X-Request-Id",
                "orders.read orders.write",
                "4711",
                "1e3",
                "0x1F",
                ".inf",
                "yes",
                "No",
                "ON",
                "y",
                "null",
                "~",
                "",
                " leading",
                "trailing ",
                "a: b",
                "a #b",
                "#comment",
                "- item",
                "*alias",
                "&anchor",
                "!tag",
                "|",
                ">",
                "@at",
                "`tick",
                "%percent",
                "'single'",
                "\"double\"",
                "back\\slash",
                "${env.baseUrl}/orders",
                "{flow}",
                "[flow]",
                "line\nbreak",
                "tab\there",
                "carriage\rreturn",
                "bell\u0007",
                "delete\u007f",
                "next\u0085line",
                "line\u2028separator",
                "paragraph\u2029separator",
                "ends with colon:",
                "über",
                "GET orders {orderId}"
            })
    void scalar_readsBackAsTheSameText(String value) {
        // when
        var scalar = YamlText.scalar(value);

        // then
        assertThat(scalar).doesNotContain("\n");
        var asValue = YAML.readTree("key: " + scalar + "\n").get("key");
        assertThat(asValue.isString()).as(scalar).isTrue();
        assertThat(asValue.asString()).isEqualTo(value);
        var asKey = YAML.readTree(scalar + ": x\n");
        assertThat(asKey.propertyNames()).containsExactly(value);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"OPEN", "http://localhost:8080", "health check", "X-Request-Id", "orders.read orders.write"})
    void scalar_writesSafeTextPlain(String value) {
        // when
        var scalar = YamlText.scalar(value);

        // then
        assertThat(scalar).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"4711", "yes", "a: b", "${env.x}", "", "true", "Null"})
    void scalar_quotesTextYamlWouldReadOtherwise(String value) {
        // when
        var scalar = YamlText.scalar(value);

        // then
        assertThat(scalar).startsWith("\"").endsWith("\"");
    }

    @Test
    void commentText_putsEverythingOnOneLine() {
        // when
        var text = YamlText.commentText("orders\nopenapi.yaml\r\tv2\u2028x");

        // then
        assertThat(text).isEqualTo("orders openapi.yaml  v2 x");
    }

    @Test
    void block_writesAScalarOnTheKeysLine() {
        // when
        var lines = YamlText.block("json", JSON.readTree("\"book\""), "    ");

        // then
        assertThat(lines).containsExactly("    json: book");
    }

    @Test
    void block_writesEachScalarKindAsYamlReadsItBack() {
        // given
        var value = JSON.readTree("""
                {"text": "yes", "empty": "", "int": 2, "decimal": 9.9, "on": true, "off": false, "nothing": null}""");

        // when
        var lines = YamlText.block("json", value, "");

        // then
        assertThat(lines)
                .containsExactly(
                        "json:",
                        "  text: \"yes\"",
                        "  empty: \"\"",
                        "  int: 2",
                        "  decimal: 9.9",
                        "  \"on\": true",
                        "  \"off\": false",
                        "  nothing: null");
    }

    @Test
    void block_writesAnEmptyObjectAndListOnTheKeysLine() {
        // when
        var lines = YamlText.block("json", JSON.readTree("{\"tags\": [], \"meta\": {}}"), "");

        // then
        assertThat(lines).containsExactly("json:", "  tags: []", "  meta: {}");
    }

    @Test
    void block_writesAnObjectsMembersInOrderTwoSpacesIn() {
        // when
        var lines = YamlText.block("json", JSON.readTree("{\"z\": 1, \"a\": {\"m\": \"x\"}}"), "  ");

        // then
        assertThat(lines).containsExactly("  json:", "    z: 1", "    a:", "      m: x");
    }

    @Test
    void block_writesAListsElementsAfterADash() {
        // when
        var lines = YamlText.block("ids", JSON.readTree("[1, \"two\", {}, []]"), "");

        // then
        assertThat(lines).containsExactly("ids:", "  - 1", "  - two", "  - {}", "  - []");
    }

    @Test
    void block_writesAnObjectInAListWithItsFirstMemberAfterTheDash() {
        // when
        var lines = YamlText.block("lines", JSON.readTree("[{\"a\": 1, \"b\": {\"c\": 2}}]"), "");

        // then
        assertThat(lines).containsExactly("lines:", "  - a: 1", "    b:", "      c: 2");
    }

    @Test
    void block_writesAListInAListWithItsFirstElementAfterTheDash() {
        // when
        var lines = YamlText.block("grid", JSON.readTree("[[1, 2], [3]]"), "");

        // then
        assertThat(lines).containsExactly("grid:", "  - - 1", "    - 2", "  - - 3");
    }

    @Test
    void block_writesKeysAsScalars() {
        // when
        var lines = YamlText.block("a: b", JSON.readTree("{\"4711\": 1, \"x y\": 2}"), "");

        // then
        assertThat(lines).containsExactly("\"a: b\":", "  \"4711\": 1", "  x y: 2");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"item\": \"book\", \"quantity\": 2, \"tags\": [\"a\", {\"k\": [[], {}]}], \"n\": null}",
                "[[[1]], {\"a\": [{\"b\": \"- not a list\"}]}]",
                "\"line\\nbreak # not a comment\"",
                "{\"\": \"empty key\", \"true\": \"yes\", \"1.0\": 1.0, \"big\": 12345678901234567890}"
            })
    void block_readsBackAsTheSameJson(String json) {
        // given
        var value = JSON.readTree(json);

        // when
        var lines = YamlText.block("json", value, "");

        // then
        assertThat(YAML.readTree(String.join("\n", lines) + "\n").get("json")).isEqualTo(value);
    }
}
