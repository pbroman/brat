/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.api.resolver.Difference.Missing;
import dev.pbroman.brat.core.api.resolver.Difference.NotEqual;
import dev.pbroman.brat.core.api.resolver.Difference.Unexpected;
import dev.pbroman.brat.core.data.Condition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code isEqualTo} on structures reports as different.
 */
class EqualityDifferencesTest {

    private final JsonConditionResolverRule rule = new JsonConditionResolverRule();

    private List<Difference> differences(Object a, Object b) {
        return differences("isEqualTo", a, b, Map.of());
    }

    private List<Difference> differences(String func, Object a, Object b, Map<String, String> args) {
        return rule.resolve(new Condition(func, a, b, args)).orElseThrow().differences();
    }

    /** A map in the order written, which may hold a null. */
    private static Map<String, Object> object(Object... keysAndValues) {
        var map = new LinkedHashMap<String, Object>();
        for (var i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @Test
    void isEqualTo_reportsNothingForEqualValues() {
        // when / then - equal by value, so 30 and "30" do not differ
        assertThat(differences(object("age", 30, "tags", List.of("a")), object("tags", List.of("a"), "age", "30")))
                .isEmpty();
    }

    @Test
    void isEqualTo_reportsEachFieldThatDiffersWithTheValuesAsTheyAre() {
        // given
        var a = object("name", "Jane", "age", 31, "address", object("zip", "10117"));
        var b = object("name", "John", "age", "30", "address", object("zip", "10115"));

        // when / then
        assertThat(differences(a, b))
                .containsExactly(
                        new NotEqual("$.name", "John", "Jane"),
                        new NotEqual("$.age", "30", 31),
                        new NotEqual("$.address.zip", "10115", "10117"));
    }

    @Test
    void isEqualTo_reportsMissingAndUnexpectedFieldsInTheOrderOfBThenA() {
        // given
        var a = object("extra2", 1, "name", "Jane", "extra1", 2);
        var b = object("zip", "10115", "name", "John", "city", "Berlin");

        // when / then
        assertThat(differences(a, b))
                .containsExactly(
                        new Missing("$.zip"),
                        new NotEqual("$.name", "John", "Jane"),
                        new Missing("$.city"),
                        new Unexpected("$.extra2"),
                        new Unexpected("$.extra1"));
    }

    @Test
    void isEqualTo_treatsAFieldHoldingNullAsThere() {
        // when / then
        assertThat(differences(object("nick", null), object("nick", "Jo")))
                .containsExactly(new NotEqual("$.nick", "Jo", null));
        assertThat(differences(object("nick", "Jo"), object("nick", null)))
                .containsExactly(new NotEqual("$.nick", null, "Jo"));
        assertThat(differences(object(), object("nick", null))).containsExactly(new Missing("$.nick"));
        assertThat(differences(object("nick", null), object())).containsExactly(new Unexpected("$.nick"));
        assertThat(differences(object("nick", null), object("nick", null))).isEmpty();
    }

    @Test
    void isEqualTo_comparesElementsByPosition() {
        // when / then
        assertThat(differences(List.of("a", "x", "c"), List.of("a", "b")))
                .containsExactly(new NotEqual("$[1]", "b", "x"), new Unexpected("$[2]"));
        assertThat(differences(List.of("a"), Arrays.asList("a", null))).containsExactly(new Missing("$[1]"));
        assertThat(differences(List.of(object("id", 1)), List.of(object("id", 2))))
                .containsExactly(new NotEqual("$[0].id", 2, 1));
    }

    @Test
    void isEqualTo_reportsValuesOfDifferentShapesAsOneDifference() {
        // given
        var expected = object("name", "John");

        // when / then
        assertThat(differences("Service unavailable", expected))
                .containsExactly(new NotEqual("$", expected, "Service unavailable"));
        assertThat(differences(object("user", List.of("John")), object("user", expected)))
                .containsExactly(new NotEqual("$.user", expected, List.of("John")));
    }

    @Test
    void isEqualTo_neverReportsAnIgnoredKey() {
        // given
        var a = object("id", 1, "name", "Jane");
        var b = object("name", "John", "createdAt", "now");

        // when / then
        assertThat(differences("isEqualTo", a, b, Map.of("ignore", "id, createdAt")))
                .containsExactly(new NotEqual("$.name", "John", "Jane"));
    }

    @Test
    void isNotEqualTo_reportsNoDifferences() {
        // given
        var same = object("name", "John");

        // when
        var result = rule.resolve(new Condition("isNotEqualTo", same, same)).orElseThrow();

        // then
        assertThat(result.passed()).isFalse();
        assertThat(result.differences()).isEmpty();
    }
}
