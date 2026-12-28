/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.configdata;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.Auth;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class InterpolatorUtilsTest {

    Interpolation interpolation =
            (input, runtimeData) -> new InterpolationOutcome(input + "-resolved", input + " -> " + input + "-resolved");
    RuntimeData runtimeData = mock(RuntimeData.class);

    @Test
    void checkNotInterpolated_doesNotThrowIfNotInterpolated() {
        // given
        var auth = new Auth("none", null);

        // when / then
        InterpolatorUtils.checkNotInterpolated(auth);
    }

    @Test
    void checkNotInterpolated_throwsIfNull() {
        // when / then - a backstop, so that a null never leaves an interpolator as an NPE
        assertThatThrownBy(() -> InterpolatorUtils.checkNotInterpolated(null)).isInstanceOf(BratException.class);
    }

    @Test
    void checkNotInterpolated_throwsIfAlreadyInterpolated() {
        // given
        var auth = new Auth("none", null, Map.of());

        // when / then
        assertThatThrownBy(() -> InterpolatorUtils.checkNotInterpolated(auth)).isInstanceOf(BratException.class);
    }

    @Test
    void interpolateMapWithOutcomes_isCorrect() {
        // given
        var map = Map.of("key", "value");

        // when
        var result = InterpolatorUtils.interpolateMapWithOutcomes(interpolation, runtimeData, map);

        // then
        assertThat(result.get("key").value()).isEqualTo("value-resolved");
    }

    @Test
    void interpolateMapWithOutcomes_returnsEmptyMapIfMapIsNull() {
        // when
        var result = InterpolatorUtils.interpolateMapWithOutcomes(interpolation, runtimeData, null);

        // then
        assertThat(result).isEmpty();
    }

    @Test
    void interpolateIfPresent_interpolatesAndRecordsIfValuePresent() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var outcome = InterpolatorUtils.interpolateIfPresent(interpolation, runtimeData, outcomes, "field", "value");

        // then
        assertThat(outcome.value()).isEqualTo("value-resolved");
        assertThat(outcomes).containsKey("field");
    }

    @Test
    void interpolateIfPresent_returnsNullAndSkipsRecordingIfValueIsNull() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var outcome = InterpolatorUtils.interpolateIfPresent(interpolation, runtimeData, outcomes, "field", null);

        // then
        assertThat(outcome).isNull();
        assertThat(outcomes).isEmpty();
    }

    @Test
    void asStringOrNull_returnsStringValueIfOutcomePresent() {
        // given
        var outcome = new InterpolationOutcome("value", "value");

        // when / then
        assertThat(InterpolatorUtils.asStringOrNull(outcome)).isEqualTo("value");
    }

    @Test
    void asStringOrNull_returnsNullIfOutcomeIsNull() {
        // when / then
        assertThat(InterpolatorUtils.asStringOrNull(null)).isNull();
    }

    @Test
    void interpolateArgs_interpolatesEveryValue() {
        // given
        var args = new LinkedHashMap<String, String>();
        args.put("offset", "0.01");
        args.put("unit", "seconds");
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var result = InterpolatorUtils.interpolateArgs(args, interpolation, runtimeData, outcomes);

        // then
        assertThat(result).containsExactly(Map.entry("offset", "0.01-resolved"), Map.entry("unit", "seconds-resolved"));
    }

    @Test
    void interpolateArgs_recordsOutcomesUnderTheArgsPrefix() {
        // given
        var args = Map.of("offset", "0.01");
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        InterpolatorUtils.interpolateArgs(args, interpolation, runtimeData, outcomes);

        // then — the prefix is what keeps an argument from colliding with a field of the same name
        assertThat(outcomes).containsOnlyKeys("args.offset");
    }

    @Test
    void interpolateArgs_addsToOutcomesRatherThanReplacingThem() {
        // given — the caller has already recorded its own fields
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        outcomes.put("a", new InterpolationOutcome("already", "already"));

        // when
        InterpolatorUtils.interpolateArgs(Map.of("offset", "0.01"), interpolation, runtimeData, outcomes);

        // then
        assertThat(outcomes).containsOnlyKeys("a", "args.offset");
    }

    @Test
    void interpolateArgs_preservesIterationOrder() {
        // given
        var args = new LinkedHashMap<String, String>();
        args.put("z", "1");
        args.put("a", "2");
        args.put("m", "3");
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var result = InterpolatorUtils.interpolateArgs(args, interpolation, runtimeData, outcomes);

        // then
        assertThat(result.keySet()).containsExactly("z", "a", "m");
        assertThat(outcomes.keySet()).containsExactly("args.z", "args.a", "args.m");
    }

    @Test
    void interpolateArgs_returnsAnEmptyMapForAnEmptyBag() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var result = InterpolatorUtils.interpolateArgs(Map.of(), interpolation, runtimeData, outcomes);

        // then
        assertThat(result).isEmpty();
        assertThat(outcomes).isEmpty();
    }

    @Test
    void interpolateArgs_throwsNamingTheArgumentWithNoValue() {
        // given
        var args = new LinkedHashMap<String, String>();
        args.put("offset", null);
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when / then
        assertThatThrownBy(() -> InterpolatorUtils.interpolateArgs(args, interpolation, runtimeData, outcomes))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("offset");
    }

    @Test
    void interpolateArgs_returnsAFreshMutableMap() {
        // given
        var args = Map.of("offset", "0.01");
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var result = InterpolatorUtils.interpolateArgs(args, interpolation, runtimeData, outcomes);
        result.put("added", "later");

        // then — the caller owns the result; the bag it was given is untouched
        assertThat(result).containsKey("added");
        assertThat(args).containsOnlyKeys("offset");
    }

    @Test
    void asStringOrNull_throwsWhenThePresentOutcomeHoldsANullValue() {
        // given - the null it absorbs is the outcome's, meaning an unauthored field; not the value's
        var outcome = new InterpolationOutcome(null, "${response.json.$.timeout} → null");

        // then
        assertThatThrownBy(() -> InterpolatorUtils.asStringOrNull(outcome)).isInstanceOf(BratException.class);
    }

    // --- interpolatedBodyFile ---

    @TempDir
    Path bodyDir;

    /** Runtime data whose only interesting property is where the suite came from. */
    private static RuntimeData withSuiteAt(String suiteLocation) {
        return new RuntimeData(Map.of(), Map.of(), new LinkedHashMap<>(), Map.of(), suiteLocation);
    }

    @Test
    void interpolatedBodyFile_readsAndInterpolatesTheContent() throws IOException {
        // given - the token inside the file is the whole point: it must reach the wire resolved
        var file = bodyDir.resolve("order.json");
        Files.writeString(file, "{\"id\": \"${vars.orderId}\"}");

        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile("file:" + file, interpolation, withSuiteAt(null));

        // then
        assertThat(outcome.value()).isEqualTo("{\"id\": \"${vars.orderId}\"}-resolved");
    }

    @Test
    void interpolatedBodyFile_reportsThePathAndSizeNeverTheContent() throws IOException {
        // given - a body file is exactly the kind that holds a credential
        var file = bodyDir.resolve("secret.json");
        Files.writeString(file, "{\"password\": \"hunter2\"}");

        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile("file:" + file, interpolation, withSuiteAt(null));

        // then
        assertThat(outcome.reportingString()).contains("secret.json").doesNotContain("hunter2");
    }

    @Test
    void interpolatedBodyFile_resolvesABarePathAgainstTheSuite() throws IOException {
        // given - the suite sits beside the body file, and names it without a prefix
        var file = bodyDir.resolve("order.json");
        Files.writeString(file, "{}");
        var suite = "file:" + bodyDir.resolve("orders.yaml");

        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile("order.json", interpolation, withSuiteAt(suite));

        // then
        assertThat(outcome.value()).isEqualTo("{}-resolved");
    }

    @Test
    void interpolatedBodyFile_mayLeaveTheSuitesDirectoryOnTheClasspath() {
        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile(
                "../resource-reader/greeting-latin1.txt", interpolation, withSuiteAt("classpath:suites/orders.yaml"));

        // then
        assertThat(outcome.reportingString()).startsWith("classpath:resource-reader/greeting-latin1.txt");
    }

    @Test
    void interpolatedBodyFile_yieldsEmptyContentForAnEmptyFile() throws IOException {
        // given
        var file = bodyDir.resolve("empty.json");
        Files.writeString(file, "");

        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile("file:" + file, interpolation, withSuiteAt(null));

        // then - an empty body is a body, not an absent one
        assertThat(outcome.value()).isNotNull();
    }

    @Test
    void interpolatedBodyFile_reportsASizeInKilobytesOnceThePayloadPassesOne() throws IOException {
        // given - 1500 bytes, which the stub interpolation grows to 1509
        var file = bodyDir.resolve("large.json");
        Files.writeString(file, "x".repeat(1500));

        // when
        var outcome = InterpolatorUtils.interpolatedBodyFile("file:" + file, interpolation, withSuiteAt(null));

        // then - the size is the interpolated content's, and kB is the form above a kilobyte
        assertThat(outcome.reportingString()).endsWith("1.5 kB");
    }

    @Test
    void interpolatedBodyFile_throwsNamingTheFileWhenItIsMissing() {
        // given
        var absent = bodyDir.resolve("absent.json");

        // then
        assertThatThrownBy(() ->
                        InterpolatorUtils.interpolatedBodyFile("file:" + absent, interpolation, withSuiteAt(null)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("absent.json");
    }

    @Test
    void interpolatedBodyFile_throwsWhenABarePathHasNoSuiteLocation() {
        // then - the message says there is nothing to resolve against rather than guessing
        assertThatThrownBy(() -> InterpolatorUtils.interpolatedBodyFile("order.json", interpolation, withSuiteAt(null)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("order.json");
    }

    @Test
    void interpolatedBodyFile_throwsWhenTheLocationIsBlank() {
        assertThatThrownBy(() -> InterpolatorUtils.interpolatedBodyFile(" ", interpolation, withSuiteAt(null)))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> InterpolatorUtils.interpolatedBodyFile(null, interpolation, withSuiteAt(null)))
                .isInstanceOf(BratException.class);
    }

    @Test
    void interpolateDisplayText_returnsTheResolvedTextWhenNoSecretIsInvolved() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var text = InterpolatorUtils.interpolateDisplayText(interpolation, runtimeData, outcomes, "message", "hi");

        // then
        assertThat(text).isEqualTo("hi-resolved");
    }

    @Test
    void interpolateDisplayText_returnsTheAuthoredTextWhenATokenResolvedToASecret() {
        // given
        Interpolation secretInterpolation =
                (input, data) -> new InterpolationOutcome("token s3cr3t for bob", input + " → token *** for bob", true);
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var text = InterpolatorUtils.interpolateDisplayText(
                secretInterpolation, runtimeData, outcomes, "message", "token ${secrets.token} for ${vars.user}");

        // then - the other token stays unresolved too
        assertThat(text).isEqualTo("token ${secrets.token} for ${vars.user}");
    }

    @Test
    void interpolateDisplayText_recordsTheInterpolationsOwnOutcomeEvenForASecret() {
        // given
        var secretOutcome = new InterpolationOutcome("s3cr3t", "${secrets.token} → ***", true);
        Interpolation secretInterpolation = (input, data) -> secretOutcome;
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        InterpolatorUtils.interpolateDisplayText(
                secretInterpolation, runtimeData, outcomes, "message", "${secrets.token}");

        // then
        assertThat(outcomes).containsExactly(Map.entry("message", secretOutcome));
    }

    @Test
    void interpolateDisplayText_returnsNullAndRecordsNothingForANullValue() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();

        // when
        var text = InterpolatorUtils.interpolateDisplayText(interpolation, runtimeData, outcomes, "message", null);

        // then
        assertThat(text).isNull();
        assertThat(outcomes).isEmpty();
    }

    @Test
    void interpolateDisplayText_throwsIfTheTextResolvedToNull() {
        // given
        Interpolation nullInterpolation = (input, data) -> new InterpolationOutcome(null, input + " → null");

        // when / then
        assertThatThrownBy(() -> InterpolatorUtils.interpolateDisplayText(
                        nullInterpolation, runtimeData, new LinkedHashMap<>(), "message", "${vars.none}"))
                .isInstanceOf(BratException.class);
    }

    // --- interpolateStructure ---

    /** Resolves a token to "resolved", a secret to "s3cr3t", and plain text to itself. */
    private static final Interpolation TOKENS = (input, runtimeData) -> {
        if (input.contains("${secrets.")) {
            return new InterpolationOutcome("s3cr3t", input + " → ***", true);
        }
        return input.contains("${")
                ? new InterpolationOutcome("resolved", input + " → resolved")
                : new InterpolationOutcome(input, input);
    };

    private final Map<String, InterpolationOutcome> structureOutcomes = new LinkedHashMap<>();

    private Object interpolateB(Object value) {
        return InterpolatorUtils.interpolateStructure(TOKENS, runtimeData, structureOutcomes, "b", value);
    }

    static Stream<Object> literals() {
        return Stream.of(42, 1.5, new BigDecimal("1.50"), true);
    }

    @ParameterizedTest
    @MethodSource("literals")
    void interpolateStructure_keepsALiteralOperandAndRecordsItsText(Object literal) {
        // when
        var result = interpolateB(literal);

        // then
        assertThat(result).isSameAs(literal);
        assertThat(structureOutcomes)
                .containsExactly(Map.entry("b", new InterpolationOutcome(literal, String.valueOf(literal))));
    }

    @Test
    void interpolateStructure_recordsATextOperandWithOrWithoutAToken() {
        // when
        InterpolatorUtils.interpolateStructure(TOKENS, runtimeData, structureOutcomes, "a", "${vars.x}");
        InterpolatorUtils.interpolateStructure(TOKENS, runtimeData, structureOutcomes, "b", "plain");

        // then
        assertThat(structureOutcomes)
                .containsExactly(
                        Map.entry("a", new InterpolationOutcome("resolved", "${vars.x} → resolved")),
                        Map.entry("b", new InterpolationOutcome("plain", "plain")));
    }

    @Test
    void interpolateStructure_returnsNullAndRecordsNothingForNull() {
        // when / then
        assertThat(interpolateB(null)).isNull();
        assertThat(structureOutcomes).isEmpty();
    }

    @Test
    void interpolateStructure_keepsTheTypesAndKeysInsideAStructure() {
        // given
        var value = new LinkedHashMap<Object, Object>();
        value.put(1, "one");
        value.put("price", 1.5);
        value.put("tags", List.of(true, 2, "x"));
        value.put("nickname", null);

        // when
        var result = interpolateB(value);

        // then
        assertThat(result).isEqualTo(value).isNotSameAs(value);
    }

    @Test
    void interpolateStructure_recordsInsideAStructureOnlyWhatInterpolationChanged() {
        // given
        var value = new LinkedHashMap<String, Object>();
        value.put("name", "John");
        value.put("age", 30);
        value.put("city", "${vars.city}");
        value.put("tags", List.of("plain", "${secrets.tag}"));

        // when
        var result = interpolateB(value);

        // then
        assertThat(result)
                .isEqualTo(Map.of("name", "John", "age", 30, "city", "resolved", "tags", List.of("plain", "s3cr3t")));
        assertThat(structureOutcomes)
                .containsExactly(
                        Map.entry("b.city", new InterpolationOutcome("resolved", "${vars.city} → resolved")),
                        Map.entry("b.tags[1]", new InterpolationOutcome("s3cr3t", "${secrets.tag} → ***", true)));
    }

    @Test
    void interpolateStructure_recordsASecretThatEqualsTheTextAsWritten() {
        // given - nothing changed to look at, but the text involved a secret
        Interpolation secretive = (input, runtimeData) -> new InterpolationOutcome(input, input, true);

        // when
        InterpolatorUtils.interpolateStructure(
                secretive, runtimeData, structureOutcomes, "b", Map.of("token", "s3cr3t"));

        // then
        assertThat(structureOutcomes).containsOnlyKeys("b.token");
    }

    @Test
    void interpolateStructure_recordsAStringWhoseReportingStringAloneDiffers() {
        // given - resolved to the very text that was written
        var outcome = new InterpolationOutcome("John", "John → John");
        Interpolation reporting = (input, runtimeData) -> outcome;

        // when
        InterpolatorUtils.interpolateStructure(reporting, runtimeData, structureOutcomes, "b", Map.of("name", "John"));

        // then
        assertThat(structureOutcomes).containsExactly(Map.entry("b.name", outcome));
    }

    @Test
    void interpolateStructure_throwsIfATextCannotBeInterpolated() {
        // given
        Interpolation failing = (input, runtimeData) -> {
            throw new BratException("no such variable");
        };

        // when / then
        assertThatThrownBy(() -> InterpolatorUtils.interpolateStructure(
                        failing, runtimeData, structureOutcomes, "b", List.of("${vars.x}")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("no such variable");
    }

    // --- patterns ---

    @Test
    void interpolateStructure_interpolatesInsideAPatternUnderThePatternsPath() {
        // given
        var value = Map.of(
                "items",
                new ShapePattern(
                        ShapePattern.Kind.EACH, List.of(Map.of("owner", "${vars.owner}", "kind", "plain", "n", 1))));

        // when
        var result = interpolateB(value);

        // then
        assertThat(result)
                .isEqualTo(Map.of(
                        "items",
                        new ShapePattern(
                                ShapePattern.Kind.EACH,
                                List.of(Map.of("owner", "resolved", "kind", "plain", "n", 1)))));
        assertThat(structureOutcomes)
                .containsExactly(Map.entry(
                        "b.items[0].owner", new InterpolationOutcome("resolved", "${vars.owner} → resolved")));
    }

    @Test
    void interpolateStructure_recordsNothingForAPatternWithoutATokenEvenAsTheOperandItself() {
        // given
        var isEmail = new ShapePattern(ShapePattern.Kind.IS, "email");
        var any = new ShapePattern(ShapePattern.Kind.ANY, null);

        // when / then
        assertThat(interpolateB(isEmail)).isEqualTo(isEmail);
        assertThat(interpolateB(any)).isEqualTo(any);
        assertThat(structureOutcomes).isEmpty();
    }
}
