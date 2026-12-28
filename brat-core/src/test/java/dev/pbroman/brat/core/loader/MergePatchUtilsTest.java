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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.loader.MergePatchUtils.Origin;
import dev.pbroman.brat.core.loader.MergePatchUtils.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

class MergePatchUtilsTest {

    private static final Object REMOVE = RemoveMarker.INSTANCE;

    /** The positions a merge over a request treats as discriminated. */
    private static final Map<String, String> REQUEST =
            Map.of("/auth", "type", "/skipCondition", "func", "/flowControl/repeatUntil/condition", "func");

    /** A mutable map of the given keys and values, in that order; values may be null. */
    private static Map<String, Object> map(Object... keysAndValues) {
        var map = new LinkedHashMap<String, Object>();
        for (var i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    private static Object merged(Object target, Object patch) {
        return MergePatchUtils.merge(target, patch, Map.of(), Set.of()).value();
    }

    /** The positions a merge over a request treats as unions. */
    private static final Set<String> TAGS = Set.of("/tags");

    private static Object unioned(Object target, Object patch) {
        return MergePatchUtils.merge(target, patch, Map.of(), TAGS).value();
    }

    private static Origin patch(String pointer) {
        return new Origin(Side.PATCH, pointer);
    }

    private static Origin target(String pointer) {
        return new Origin(Side.TARGET, pointer);
    }

    // --- a map over a map ---

    @Test
    void merge_mergesAMapKeyByKeyKeepingTheTargetsOrderThenTheNewKeys() {
        // given
        var target = map("b", 1, "a", 2);
        var patch = map("c", 3, "a", 4);

        // when
        var result = asMap(merged(target, patch));

        // then
        assertThat(result).containsExactly(Map.entry("b", 1), Map.entry("a", 4), Map.entry("c", 3));
    }

    @Test
    void merge_mergesNestedMapsByTheSameRule() {
        // given
        var target = map("headers", map("Accept", "json", "X-Tenant", "acme"));
        var patch = map("headers", map("X-Tenant", "other"));

        // when / then
        assertThat(merged(target, patch)).isEqualTo(map("headers", map("Accept", "json", "X-Tenant", "other")));
    }

    @Test
    void merge_deletesAKeyTheTargetHasWhereThePatchHoldsTheMarker() {
        // when / then
        assertThat(merged(map("a", 1, "b", 2), map("a", REMOVE))).isEqualTo(map("b", 2));
    }

    @Test
    void merge_keepsAMarkerThatFindsNoKeyForALaterMerge() {
        // when / then - not an error here: a later merge may hold the key
        assertThat(merged(map("a", 1), map("b", REMOVE))).isEqualTo(map("a", 1, "b", REMOVE));
    }

    // --- a map over anything else ---

    @Test
    void merge_takesAPatchMapAsItStandsOverAnythingButAMapMarkersKept() {
        // given
        var patch = map("a", 1, "b", REMOVE);

        // when / then
        for (var target : new Object[] {null, "text", new BigDecimal("1"), List.of(1)}) {
            assertThat(merged(target, patch)).as(String.valueOf(target)).isEqualTo(map("a", 1, "b", REMOVE));
        }
        assertThat(merged(map("x", "text"), map("x", patch))).isEqualTo(map("x", map("a", 1, "b", REMOVE)));
    }

    // --- anything but a map ---

    @Test
    void merge_replacesTheTargetWithAScalarAListOrNull() {
        // when / then
        assertThat(merged(map("a", map("b", 1)), map("a", "text"))).isEqualTo(map("a", "text"));
        assertThat(merged(map("a", List.of(1, 2, 3)), map("a", List.of(9)))).isEqualTo(map("a", List.of(9)));
        assertThat(merged(map("a", 1), map("a", null))).isEqualTo(map("a", null));
    }

    @Test
    void merge_neverMergesAListItemByItem() {
        // given
        var target = map("assertions", List.of(map("func", "isEqualTo", "b", 200), map("func", "isNotNull")));
        var patch = map("assertions", List.of(map("b", 404)));

        // when / then - the list is replaced, its first item is not patched
        assertThat(merged(target, patch)).isEqualTo(map("assertions", List.of(map("b", 404))));
    }

    @Test
    void merge_takesNullAsAValueNeverAsADeletion() {
        // when
        var result = asMap(merged(map("manager", "bob"), map("manager", null)));

        // then
        assertThat(result).containsKey("manager");
        assertThat(result.get("manager")).isNull();
    }

    // --- discriminated positions ---

    @Test
    void merge_replacesADiscriminatedObjectWholeWhenThePatchNamesItsDiscriminator() {
        // given
        var target = map("auth", map("type", "basic", "args", map("username", "u", "password", "p")));
        var patch = map("auth", map("type", "bearer", "args", map("token", "t")));

        // when / then - no basic args leak into bearer
        assertThat(MergePatchUtils.merge(target, patch, REQUEST, Set.of()).value())
                .isEqualTo(map("auth", map("type", "bearer", "args", map("token", "t"))));
    }

    @Test
    void merge_mergesADiscriminatedObjectByKeyWhenThePatchDoesNotNameItsDiscriminator() {
        // given
        var target = map("auth", map("type", "basic", "args", map("username", "u", "password", "p")));
        var patch = map("auth", map("args", map("username", "bob")));

        // when / then
        assertThat(MergePatchUtils.merge(target, patch, REQUEST, Set.of()).value())
                .isEqualTo(map("auth", map("type", "basic", "args", map("username", "bob", "password", "p"))));
    }

    @Test
    void merge_doesNotCountAMarkerUnderTheDiscriminatorAsNamingIt() {
        // given - removing the type is a change by key, not a replacement
        var target = map("auth", map("type", "basic", "args", map("username", "u")));
        var patch = map("auth", map("type", REMOVE));

        // when / then
        assertThat(MergePatchUtils.merge(target, patch, REQUEST, Set.of()).value())
                .isEqualTo(map("auth", map("args", map("username", "u"))));
    }

    @Test
    void merge_decidesByThePatchAloneNotByTheTarget() {
        // given - the target's auth has no type of its own
        var target = map("auth", map("args", map("username", "u")));
        var patch = map("auth", map("type", "bearer"));

        // when / then
        assertThat(MergePatchUtils.merge(target, patch, REQUEST, Set.of()).value())
                .isEqualTo(map("auth", map("type", "bearer")));
    }

    @Test
    void merge_treatsTheRootAsDiscriminatedWhenItIsNamed() {
        // given - an assertion call site
        var target = map("a", "${response.statusCode}", "func", "isEqualTo", "b", 200, "args", map("ignore", "x"));

        // when / then
        assertThat(MergePatchUtils.merge(target, map("func", "isNotNull"), Map.of("", "func"), Set.of())
                        .value())
                .isEqualTo(map("func", "isNotNull"));
        assertThat(MergePatchUtils.merge(target, map("severity", "WARN"), Map.of("", "func"), Set.of())
                        .value())
                .isEqualTo(map(
                        "a",
                        "${response.statusCode}",
                        "func",
                        "isEqualTo",
                        "b",
                        200,
                        "args",
                        map("ignore", "x"),
                        "severity",
                        "WARN"));
    }

    @Test
    void merge_mergesByKeyAnywhereElseWhateverTheKeysAreCalled() {
        // given - a capture named type, and a json body with a type field
        var target = map(
                "setVars", map("type", "${response.json.$.type}", "id", "${response.json.$.id}"),
                "requestDefinition", map("body", map("json", map("type", "basic", "username", "alice"))));
        var patch = map(
                "setVars", map("type", "${response.json.$.kind}"),
                "requestDefinition", map("body", map("json", map("type", "premium"))));

        // when / then
        assertThat(MergePatchUtils.merge(target, patch, REQUEST, Set.of()).value())
                .isEqualTo(map(
                        "setVars", map("type", "${response.json.$.kind}", "id", "${response.json.$.id}"),
                        "requestDefinition", map("body", map("json", map("type", "premium", "username", "alice")))));
    }

    // --- origins ---

    @Test
    void merge_recordsWhereEveryValueOfTheResultCameFrom() {
        // given
        var target = map("headers", map("Accept", "json", "X-Tenant", "acme"), "method", "GET");
        var patch = map("headers", map("X-Tenant", "other"), "url", "http://x", "tags", List.of("a"));

        // when
        var origins = MergePatchUtils.merge(target, patch, Map.of(), Set.of()).origins();

        // then - a map built from both is the patch's; a value taken whole keeps its own side
        assertThat(origins)
                .containsEntry("", patch(""))
                .containsEntry("/headers", patch("/headers"))
                .containsEntry("/headers/Accept", target("/headers/Accept"))
                .containsEntry("/headers/X-Tenant", patch("/headers/X-Tenant"))
                .containsEntry("/method", target("/method"))
                .containsEntry("/url", patch("/url"))
                .containsEntry("/tags", patch("/tags"))
                .containsEntry("/tags/0", patch("/tags/0"))
                .hasSize(8);
    }

    @Test
    void merge_recordsTheOriginsOfAValueTakenFromUnderAnotherKey() {
        // given - the whole of the target's nested map is kept, so its keys are the target's
        var target = map("auth", map("type", "basic", "args", map("username", "u")));

        // when
        var origins = MergePatchUtils.merge(target, map("url", "http://x"), REQUEST, Set.of())
                .origins();

        // then
        assertThat(origins)
                .containsEntry("/auth", target("/auth"))
                .containsEntry("/auth/args/username", target("/auth/args/username"));
    }

    @Test
    void merge_escapesKeysInThePointersItRecords() {
        // when
        var origins = MergePatchUtils.merge(map(), map("a/b", 1, "c~d", 2), Map.of(), Set.of())
                .origins();

        // then
        assertThat(origins).containsKeys("/a~1b", "/c~0d");
    }

    // --- a union position ---

    @Test
    void merge_unionsAListAtAUnionPositionTheTargetsElementsThenThePatchsNewOnes() {
        // given
        var target = map("tags", List.of("smoke", "orders"));
        var patch = map("tags", List.of("prod-only", "smoke", "slow"));

        // when / then
        assertThat(unioned(target, patch)).isEqualTo(map("tags", List.of("smoke", "orders", "prod-only", "slow")));
    }

    @Test
    void merge_treatsTwoScalarsWithTheSameTextAsOneElementInAUnion() {
        // given - an unquoted 1 and a quoted "1" bind to the same tag
        var target = map("tags", List.of(1, true));
        var patch = map("tags", List.of("1", "true", "2"));

        // when / then
        assertThat(unioned(target, patch)).isEqualTo(map("tags", List.of(1, true, "2")));
    }

    @Test
    void merge_keepsBothOfTwoEqualElementsThePatchItselfHoldsInAUnion() {
        // given - a duplicate the author wrote must survive for the load check to report
        var target = map("tags", List.of("smoke"));
        var patch = map("tags", List.of("slow", "slow"));

        // when / then
        assertThat(unioned(target, patch)).isEqualTo(map("tags", List.of("smoke", "slow", "slow")));
    }

    @Test
    void merge_takesAPatchListAsItStandsAtAUnionPositionTheTargetHasNoValueFor() {
        // when / then
        assertThat(unioned(map("name", "x"), map("tags", List.of("smoke"))))
                .isEqualTo(map("name", "x", "tags", List.of("smoke")));
    }

    @Test
    void merge_replacesAListAtAUnionPositionWithAPatchValueThatIsNoList() {
        // given - binding rejects the scalar later; the merge only says what it does with it
        var target = map("tags", List.of("smoke"));

        // when / then
        assertThat(unioned(target, map("tags", "smoke"))).isEqualTo(map("tags", "smoke"));
    }

    @Test
    void merge_deletesAListAtAUnionPositionForARemoveMarker() {
        // given
        var target = map("tags", List.of("smoke"), "name", "x");

        // when / then
        assertThat(unioned(target, map("tags", REMOVE))).isEqualTo(map("name", "x"));
    }

    @Test
    void merge_replacesAListThatIsNotAtAUnionPosition() {
        // given - only the named positions union; every other list still replaces
        var target = map("tags", List.of("smoke"), "other", List.of("a"));
        var patch = map("other", List.of("b"));

        // when / then
        assertThat(unioned(target, patch)).isEqualTo(map("tags", List.of("smoke"), "other", List.of("b")));
    }

    @Test
    void merge_recordsWhereEachElementOfAUnionWasWritten() {
        // given
        var target = map("tags", List.of("smoke", "orders"));
        var patch = map("tags", List.of("orders", "slow"));

        // when
        var origins = MergePatchUtils.merge(target, patch, Map.of(), TAGS).origins();

        // then - the list is the patch's; "slow" sits at index 2 in the result and was written at index 1
        assertThat(origins)
                .containsEntry("/tags", patch("/tags"))
                .containsEntry("/tags/0", target("/tags/0"))
                .containsEntry("/tags/1", target("/tags/1"))
                .containsEntry("/tags/2", patch("/tags/1"))
                .doesNotContainKey("/tags/3");
    }

    @Test
    void merge_sharesNoListWithEitherInputInAUnion() {
        // given
        var targetTags = new ArrayList<Object>(List.of("smoke"));
        var patchTags = new ArrayList<Object>(List.of("slow"));

        // when
        var result = asMap(unioned(map("tags", targetTags), map("tags", patchTags)));
        asList(result.get("tags")).add("added");

        // then
        assertThat(targetTags).containsExactly("smoke");
        assertThat(patchTags).containsExactly("slow");
    }

    // --- inputs untouched ---

    @Test
    void merge_modifiesNeitherInputAndSharesNoMapOrListWithThem() {
        // given
        var targetList = new ArrayList<Object>(List.of(1));
        var target = map("keep", map("x", 1), "list", targetList, "both", map("a", 1));
        var patch = map("both", map("b", 2), "added", map("y", 2), "removed", REMOVE);
        var targetCopy = map("keep", map("x", 1), "list", List.of(1), "both", map("a", 1));
        var patchCopy = map("both", map("b", 2), "added", map("y", 2), "removed", REMOVE);

        // when
        var result = (Map<String, Object>)
                MergePatchUtils.merge(target, patch, Map.of(), Set.of()).value();
        ((Map<String, Object>) result.get("keep")).put("x", 99);
        ((Map<String, Object>) result.get("added")).put("y", 99);
        ((List<Object>) result.get("list")).add(99);

        // then
        assertThat(target).isEqualTo(targetCopy);
        assertThat(patch).isEqualTo(patchCopy);
    }

    // --- the algebra a diff relies on ---

    /**
     * The inverse a later {@code diff} must be: the smallest patch that {@link MergePatchUtils#merge}
     * turns {@code base} into {@code wanted} with. Test-only, so that the property below checks that the
     * merge admits one.
     */
    private static Object diff(Object base, Object wanted, Map<String, String> discriminators, String pointer) {
        if (!(wanted instanceof Map<?, ?> wantedMap) || !(base instanceof Map<?, ?> baseMap)) {
            return wanted;
        }
        var discriminator = discriminators.get(pointer);
        if (discriminator != null
                && wantedMap.containsKey(discriminator)
                && !Objects.equals(baseMap.get(discriminator), wantedMap.get(discriminator))) {
            return wanted;
        }
        var patch = new LinkedHashMap<String, Object>();
        for (var key : baseMap.keySet()) {
            if (!wantedMap.containsKey(key)) {
                patch.put((String) key, REMOVE);
            }
        }
        for (var entry : wantedMap.entrySet()) {
            var key = (String) entry.getKey();
            if (!baseMap.containsKey(key) || !Objects.equals(baseMap.get(key), entry.getValue())) {
                patch.put(key, diff(baseMap.get(key), entry.getValue(), discriminators, pointer + "/" + key));
            }
        }
        return patch;
    }

    static Stream<Arguments> basesAndWanted() {
        var base = map(
                "name", "create",
                "auth", map("type", "basic", "args", map("username", "u", "password", "p")),
                "requestDefinition",
                        map(
                                "url", "http://x",
                                "headers", map("Accept", "json", "X-Tenant", "acme"),
                                "body", map("json", map("type", "basic", "username", "alice", "age", 30))),
                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                "skipCondition", map("a", "${env.x}", "func", "isTrue"));
        return Stream.of(
                Arguments.of("identical", base, base),
                Arguments.of(
                        "a header removed and one added",
                        base,
                        map(
                                "name", "create",
                                "auth", map("type", "basic", "args", map("username", "u", "password", "p")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", map("Accept", "json", "X-Trace", "on"),
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "basic", "username", "alice", "age", 30))),
                                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                                "skipCondition", map("a", "${env.x}", "func", "isTrue"))),
                Arguments.of(
                        "an auth of another type",
                        base,
                        map(
                                "name", "create",
                                "auth", map("type", "bearer", "args", map("token", "t")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", map("Accept", "json", "X-Tenant", "acme"),
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "basic", "username", "alice", "age", 30))),
                                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                                "skipCondition", map("a", "${env.x}", "func", "isTrue"))),
                Arguments.of(
                        "one arg of the same auth",
                        base,
                        map(
                                "name", "create",
                                "auth", map("type", "basic", "args", map("username", "bob", "password", "p")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", map("Accept", "json", "X-Tenant", "acme"),
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "basic", "username", "alice", "age", 30))),
                                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                                "skipCondition", map("a", "${env.x}", "func", "isTrue"))),
                Arguments.of(
                        "a body field set to null, a type field changed, a list replaced",
                        base,
                        map(
                                "name", "create",
                                "auth", map("type", "basic", "args", map("username", "u", "password", "p")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", map("Accept", "json", "X-Tenant", "acme"),
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "premium", "username", null, "age", 30))),
                                "responseActions",
                                        map("assertions", List.of(map("func", "isNull"), map("func", "isTrue"))),
                                "skipCondition", map("a", "${env.x}", "func", "isTrue"))),
                Arguments.of(
                        "a condition of another func, and no skipCondition's arg",
                        base,
                        map(
                                "name", "create",
                                "auth", map("type", "basic", "args", map("username", "u", "password", "p")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", "not a map any more",
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "basic", "username", "alice", "age", 30))),
                                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                                "skipCondition", map("a", "${env.y}", "func", "isFalse"))),
                Arguments.of("everything but the name gone", base, map("name", "create")),
                Arguments.of(
                        "an auth that keeps its args but loses its type",
                        base,
                        map(
                                "name", "create",
                                "auth", map("args", map("username", "u", "password", "p")),
                                "requestDefinition",
                                        map(
                                                "url", "http://x",
                                                "headers", map("Accept", "json", "X-Tenant", "acme"),
                                                "body",
                                                        map(
                                                                "json",
                                                                map("type", "basic", "username", "alice", "age", 30))),
                                "responseActions", map("assertions", List.of(map("func", "isNotNull"))),
                                "skipCondition", map("a", "${env.x}", "func", "isTrue"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("basesAndWanted")
    void merge_admitsADiffItTurnsBackIntoWhatWasWanted(String change, Object base, Object wanted) {
        // given
        var patch = diff(base, wanted, REQUEST, "");

        // when
        var result = MergePatchUtils.merge(base, patch, REQUEST, Set.of()).value();

        // then
        assertThat(result).isEqualTo(wanted);
    }

    // --- patterns ---

    @Test
    void merge_replacesWithOrOverAPatternAndNeverMergesIntoOne() {
        // given
        var pattern = new ShapePattern(ShapePattern.Kind.IS, map("func", "isBetween"));

        // then
        assertThat(merged(map("b", pattern), map("b", map("x", 1)))).isEqualTo(map("b", map("x", 1)));
        assertThat(merged(map("b", map("x", 1)), map("b", pattern))).isEqualTo(map("b", pattern));
    }

    @Test
    void merge_copiesAPatternsContentAndRecordsWhereItCameFrom() {
        // given
        var content = new ArrayList<Object>(List.of(map("sku", "x")));
        var target = map("b", new ShapePattern(ShapePattern.Kind.EACH, content));

        // when
        var result = MergePatchUtils.merge(target, map("func", "matchesShape"), Map.of(), Set.of());

        // then
        var copied = (ShapePattern) asMap(result.value()).get("b");
        assertThat(copied).isEqualTo(target.get("b"));
        assertThat(copied.content()).isNotSameAs(content);
        assertThat(result.origins()).containsEntry("/b", target("/b")).containsEntry("/b/0/sku", target("/b/0/sku"));
    }
}
