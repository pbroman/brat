/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DifferenceRendererTest {

    private final ValueMask mask = new ValueMask();

    private List<String> lines(Difference... differences) {
        return DifferenceRenderer.lines(List.of(differences), mask, false);
    }

    @Test
    void lines_wordsEachKindInTheOrderGiven() {
        // when / then
        assertThat(lines(
                        new Difference.NotEqual("$.age", 30, 31),
                        new Difference.NotMet("$.iban", "a valid checksum", "DE00"),
                        new Difference.Missing("$.address.zip"),
                        new Difference.Unexpected("$.passwordHash")))
                .containsExactly(
                        "$.age: expected 30, was 31",
                        "$.iban: expected a valid checksum, was \"DE00\"",
                        "$.address.zip: missing",
                        "$.passwordHash: not expected");
    }

    @Test
    void lines_isEmptyForNoDifferences() {
        // when / then
        assertThat(lines()).isEmpty();
    }

    @Test
    void lines_writesValuesAsCompactJson() {
        // given
        var address = new LinkedHashMap<String, Object>();
        address.put("city", "Berlin");
        address.put("zip", null);

        // when / then
        assertThat(lines(
                        new Difference.NotEqual("$.a", 30, "30"),
                        new Difference.NotEqual("$.b", null, address),
                        new Difference.NotEqual("$.c", true, List.of(1, "x")),
                        new Difference.NotEqual("$.d", "one", "two\nlines")))
                .containsExactly(
                        "$.a: expected 30, was \"30\"",
                        "$.b: expected null, was {\"city\":\"Berlin\",\"zip\":null}",
                        "$.c: expected true, was [1,\"x\"]",
                        "$.d: expected \"one\", was \"two\\nlines\"");
    }

    @Test
    void lines_showsAValueJsonCannotWriteAsItsText() {
        // given
        var id = UUID.fromString("00000000-0000-0000-0000-000000000001");

        // when / then
        assertThat(lines(new Difference.NotMet("$", "an id", id)))
                .containsExactly("$: expected an id, was 00000000-0000-0000-0000-000000000001");
    }

    @Test
    void lines_countsTheDifferencesBeyondTheTwentieth() {
        // given
        var differences = new ArrayList<Difference>();
        for (var i = 0; i < 332; i++) {
            differences.add(new Difference.Missing("$[" + i + "]"));
        }

        // when
        var lines = DifferenceRenderer.lines(differences, mask, false);

        // then
        assertThat(lines).hasSize(21).endsWith("$[19]: missing", "… and 312 more");
        assertThat(DifferenceRenderer.lines(differences.subList(0, 20), mask, false))
                .hasSize(20)
                .endsWith("$[19]: missing");
    }

    @Test
    void lines_cutsALongValue() {
        // when
        var lines = lines(new Difference.NotEqual("$.a", "x".repeat(198), "x".repeat(199)));

        // then - the quotes count, so 198 characters just fit
        assertThat(lines).containsExactly("$.a: expected \"" + "x".repeat(198) + "\", was \"" + "x".repeat(199) + "…");
    }

    @Test
    void lines_neverCutsACharacterInHalf() {
        // given - the emoji is two chars, the first of them the 200th of the value
        var value = "x".repeat(198) + "😀" + "tail";

        // when / then
        assertThat(lines(new Difference.NotEqual("$.a", 1, value)))
                .containsExactly("$.a: expected 1, was \"" + "x".repeat(198) + "…");
    }

    @Test
    void lines_masksASecretInValuesPathsAndExpectations() {
        // given
        mask.addSecret("s3cr3t");

        // when / then
        assertThat(lines(
                        new Difference.NotEqual("$.token", "s3cr3t", List.of("my s3cr3t")),
                        new Difference.NotMet("$.token", "the text s3cr3t", 1),
                        new Difference.Unexpected("$.s3cr3t")))
                .containsExactly(
                        "$.token: expected \"***\", was [\"my ***\"]",
                        "$.token: expected the text ***, was 1",
                        "$.***: not expected");
    }

    @Test
    void lines_masksASecretThatJsonWouldEscape() {
        // given
        mask.addSecret("first\nsecond \"line\"");

        // when / then
        assertThat(lines(new Difference.NotEqual("$.key", "x", "first\nsecond \"line\"")))
                .containsExactly("$.key: expected \"x\", was \"***\"");
    }

    @Test
    void lines_masksANumberThatIsASecret() {
        // given
        mask.addSecret("12345678");

        // when / then
        assertThat(lines(new Difference.NotEqual("$.pin", 1, 12345678))).containsExactly("$.pin: expected 1, was ***");
    }

    @Test
    void lines_masksBeforeItCuts() {
        // given - the cut would fall inside the secret
        mask.addSecret("s3cr3t-value");

        // when / then
        assertThat(lines(new Difference.NotEqual("$.a", 1, "x".repeat(195) + "s3cr3t-value"))
                        .getFirst())
                .doesNotContain("s3c");
    }

    @Test
    void lines_leavesAGuessedValueInWhenAskedToShowSecrets() {
        // given
        mask.addGuessed("guessed-value");
        var differences = List.<Difference>of(new Difference.NotEqual("$.a", 1, "guessed-value"));

        // when / then
        assertThat(DifferenceRenderer.lines(differences, mask, false)).containsExactly("$.a: expected 1, was \"***\"");
        assertThat(DifferenceRenderer.lines(differences, mask, true))
                .containsExactly("$.a: expected 1, was \"guessed-value\"");
    }

    @Test
    void lines_throwsForNull() {
        // when / then
        assertThatThrownBy(() -> DifferenceRenderer.lines(null, mask, false)).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> DifferenceRenderer.lines(List.of(), null, false))
                .isInstanceOf(BratException.class);
    }
}
