/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.api.resolver.Difference.Missing;
import dev.pbroman.brat.core.api.resolver.Difference.NotEqual;
import dev.pbroman.brat.core.api.resolver.Difference.NotMet;
import dev.pbroman.brat.core.api.resolver.Difference.Unexpected;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.ShapePattern.Kind;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.ConditionResolverRuleDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShapeConditionResolverRuleTest {

    private static final ShapePattern ANY = new ShapePattern(Kind.ANY, null);

    /** What a plugin adds: a func that explains itself, and one that records what it was given. */
    private static final class PluginRule extends AbstractConditionResolverRule {

        private final List<Condition> seen;

        PluginRule(List<Condition> seen) {
            super(Map.of(
                    "isIban",
                    ConditionFunc.explaining((a, b, args) -> ConditionResult.differs(
                            new NotMet("$", "a valid checksum", a),
                            new Missing("$.country"),
                            new Unexpected("$[0]"),
                            new NotEqual("$.bank", 1, 2))),
                    "isRecorded",
                    ConditionFunc.of((a, b, args) -> seen.add(new Condition("isRecorded", a, b, args)), "x", "y")));
            this.seen = seen;
        }

        @Override
        protected String category() {
            return "Plugin";
        }

        @Override
        protected List<String> ignoreBNullCheck() {
            return List.of("isIban", "isRecorded");
        }
    }

    private final List<Condition> seen = new ArrayList<>();
    private final ShapeConditionResolverRule rule =
            new ShapeConditionResolverRule(new ConditionResolverRuleDispatcher(List.of(
                    new StringConditionResolverRule(),
                    new NumberConditionResolverRule(),
                    new FormatConditionResolverRule(),
                    new JsonConditionResolverRule(),
                    new TypeConditionResolverRule(),
                    new PluginRule(seen))));

    private static ShapePattern is(Object content) {
        return new ShapePattern(Kind.IS, content);
    }

    private static ShapePattern each(Object entry) {
        return new ShapePattern(Kind.EACH, Arrays.asList(entry));
    }

    private static ShapePattern oneOf(Object... entries) {
        return new ShapePattern(Kind.ONE_OF, Arrays.asList(entries));
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        var map = new LinkedHashMap<String, Object>();
        for (var i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private ConditionResult result(Object shape, Object value) {
        return rule.resolve(new Condition("matchesShape", value, shape)).orElseThrow();
    }

    private List<Difference> differences(Object shape, Object value) {
        return result(shape, value).differences();
    }

    private ConditionResult ignoring(String ignoreUnknown, Object shape, Object value) {
        return rule.resolve(new Condition("matchesShape", value, shape, Map.of("ignoreUnknown", ignoreUnknown)))
                .orElseThrow();
    }

    // ---------- plain values ----------

    static Stream<Arguments> equalValues() {
        return Stream.of(
                Arguments.of("x", "x"),
                Arguments.of("01", "01"),
                Arguments.of(30, 30),
                Arguments.of(new BigDecimal("30"), 30.0),
                Arguments.of(new BigDecimal("1.00"), new BigDecimal("1")),
                Arguments.of(true, true));
    }

    @ParameterizedTest
    @MethodSource("equalValues")
    void resolve_matchesAnEqualValueOfTheSameKind(Object shape, Object value) {
        // when / then
        assertThat(result(shape, value)).isEqualTo(ConditionResult.holds());
    }

    static Stream<Arguments> unequalValues() {
        return Stream.of(
                Arguments.of("x", "X"),
                Arguments.of("30", 30),
                Arguments.of(30, "30"),
                Arguments.of(30, 31),
                Arguments.of(true, "true"),
                Arguments.of("true", true),
                Arguments.of(true, false),
                Arguments.of("null", null),
                Arguments.of(5, null),
                Arguments.of("x", List.of("x")),
                Arguments.of("x", Map.of()));
    }

    @ParameterizedTest
    @MethodSource("unequalValues")
    void resolve_differsForAnotherValueOrKind(Object shape, Object value) {
        // when / then
        assertThat(result(shape, value)).isEqualTo(ConditionResult.differs(new NotEqual("$", shape, value)));
    }

    @Test
    void resolve_matchesNullWithNullOnly() {
        // when / then
        assertThat(differences(map("a", null), map("a", null))).isEmpty();
        assertThat(differences(map("a", null), map("a", "null"))).containsExactly(new NotEqual("$.a", null, "null"));
        assertThat(differences(map("a", null), map())).containsExactly(new Missing("$.a"));
    }

    // ---------- objects ----------

    @Test
    void resolve_matchesAnObjectInAnyKeyOrder() {
        // when / then
        assertThat(result(map("a", 1, "b", map("c", 2)), map("b", map("c", 2), "a", 1))
                        .passed())
                .isTrue();
    }

    @Test
    void resolve_reportsEveryDifferenceInTheShapesOrderThenTheUnexpectedFields() {
        // given
        var shape = map("age", 30, "address", map("zip", "01", "city", "Berlin"), "name", "x");
        var value = map("hash", "h", "name", "y", "age", "30", "address", map("city", "Berlin", "geo", 1), "id", 7);

        // when / then
        assertThat(differences(shape, value))
                .containsExactly(
                        new NotEqual("$.age", 30, "30"),
                        new Missing("$.address.zip"),
                        new Unexpected("$.address.geo"),
                        new NotEqual("$.name", "x", "y"),
                        new Unexpected("$.hash"),
                        new Unexpected("$.id"));
    }

    @Test
    void resolve_expectsAnObjectForAMapping() {
        // when / then
        assertThat(differences(map("a", map("b", 1)), map("a", List.of())))
                .containsExactly(new NotMet("$.a", "an object", List.of()));
        assertThat(differences(map(), null)).containsExactly(new NotMet("$", "an object", null));
    }

    @Test
    void resolve_letsAnOptionalFieldBeMissingButNotDiffer() {
        // given
        var shape = map("nickname?", is("string"));

        // when / then
        assertThat(differences(shape, map())).isEmpty();
        assertThat(differences(shape, map("nickname", "al"))).isEmpty();
        assertThat(differences(shape, map("nickname", null)))
                .containsExactly(new NotMet("$.nickname", "!is string", null));
        assertThat(differences(shape, map("nickname", 5))).containsExactly(new NotMet("$.nickname", "!is string", 5));
    }

    // ---------- ignoreUnknown ----------

    @Test
    void resolve_letsUnmentionedFieldsThroughAtEveryDepthWhenToldTo() {
        // given
        var shape = map("a", map("b", 1), "items", each(map("sku", "x")));
        var value = map("a", map("b", 1, "c", 2), "d", 3, "items", List.of(map("sku", "x", "n", 1)));

        // when / then
        assertThat(ignoring("true", shape, value).passed()).isTrue();
        assertThat(ignoring(" TRUE ", shape, value).passed()).isTrue();
        assertThat(ignoring("false", shape, value).differences()).hasSize(3);
    }

    @Test
    void resolve_stillWantsTheMentionedFieldsAndTheArraysLength() {
        // when / then
        assertThat(ignoring("true", map("a", 1, "l", List.of(1)), map("x", 1, "l", List.of(1, 2)))
                        .differences())
                .containsExactly(new Missing("$.a"), new Unexpected("$.l[1]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "", "1"})
    void resolve_rejectsAnIgnoreUnknownThatIsNoBoolean(String value) {
        // when / then
        assertThatThrownBy(() -> ignoring(value, "x", "x"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'ignoreUnknown'")
                .hasMessageContaining("'matchesShape'")
                .hasMessageNotContaining("yes");
    }

    @Test
    void resolve_rejectsAnyOtherArg() {
        // when / then
        assertThatThrownBy(() -> rule.resolve(new Condition("matchesShape", "x", "x", Map.of("ignore", "id"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("[ignore]")
                .hasMessageContaining("[ignoreUnknown]");
    }

    // ---------- arrays ----------

    @Test
    void resolve_matchesASequenceElementByElement() {
        // given
        var shape = List.of(1, is("string"), 3);

        // when / then
        assertThat(differences(shape, List.of(1, "b", 3))).isEmpty();
        assertThat(differences(shape, List.of(3, 5)))
                .containsExactly(new NotEqual("$[0]", 1, 3), new NotMet("$[1]", "!is string", 5), new Missing("$[2]"));
        assertThat(differences(List.of(), List.of(1))).containsExactly(new Unexpected("$[0]"));
        assertThat(differences(shape, "x")).containsExactly(new NotMet("$", "an array", "x"));
    }

    @Test
    void resolve_matchesEveryElementWithEach() {
        // given
        var shape = map("items", each(map("sku", is("string"))));

        // when / then
        assertThat(differences(shape, map("items", List.of()))).isEmpty();
        assertThat(differences(shape, map("items", List.of(map("sku", "a"), map("sku", 1), map()))))
                .containsExactly(new NotMet("$.items[1].sku", "!is string", 1), new Missing("$.items[2].sku"));
        assertThat(differences(shape, map("items", map()))).containsExactly(new NotMet("$.items", "an array", map()));
        assertThat(differences(shape, map("items", null))).containsExactly(new NotMet("$.items", "an array", null));
    }

    // ---------- !any ----------

    @Test
    void resolve_matchesAnythingThatIsThereWithAny() {
        // when / then
        assertThat(differences(map("a", ANY, "b", ANY, "c", ANY), map("a", null, "b", 1, "c", List.of())))
                .isEmpty();
        assertThat(differences(map("a", ANY), map())).containsExactly(new Missing("$.a"));
    }

    // ---------- !is ----------

    @Test
    void resolve_asksAFuncInAnySpellingAndNegated() {
        // when / then
        assertThat(differences(is("isString"), "x")).isEmpty();
        assertThat(differences(is("NOTBLANK"), "x")).isEmpty();
        assertThat(differences(is("notBlank"), " ")).containsExactly(new NotMet("$", "!is notBlank", " "));
        assertThat(differences(is("!number"), 5)).containsExactly(new NotMet("$", "!is !number", 5));
    }

    @Test
    void resolve_asksAFuncWithTheValueItsArgsAsTextAndNoB() {
        // when
        result(
                map("n", is(map("func", "isRecorded", "args", map("x", new BigDecimal("1E+1"), "y", true)))),
                map("n", 7));

        // then
        assertThat(seen).singleElement().satisfies(condition -> {
            assertThat(condition.getA()).isEqualTo(7);
            assertThat(condition.getB()).isNull();
            assertThat(condition.getArgs()).isEqualTo(Map.of("x", "1E+1", "y", "true"));
        });
    }

    @Test
    void resolve_namesAFuncsArgsInWhatItExpected() {
        // given
        var between = is(map("func", "isBetween", "args", map("min", 0, "max", "9")));

        // when / then
        assertThat(differences(between, 5)).isEmpty();
        assertThat(differences(between, 12)).containsExactly(new NotMet("$", "!is isBetween {min=0, max=9}", 12));
        assertThat(differences(is(map("func", "uuid")), "x")).containsExactly(new NotMet("$", "!is uuid", "x"));
    }

    @Test
    void resolve_asksAListOfFuncsInOrderUntilOneDoesNotHold() {
        // given - isBetween cannot take this text, and is never asked about it
        var shape = is(List.of("integer", map("func", "isBetween", "args", map("min", 0, "max", 9))));

        // when / then
        assertThat(differences(shape, 5)).isEmpty();
        assertThat(differences(shape, 50)).containsExactly(new NotMet("$", "!is isBetween {min=0, max=9}", 50));
        assertThat(differences(shape, "abc")).containsExactly(new NotMet("$", "!is integer", "abc"));
    }

    @Test
    void resolve_putsAFuncsOwnDifferencesUnderTheValue() {
        // when / then
        assertThat(differences(map("iban", is("iban")), map("iban", "DE00")))
                .containsExactly(
                        new NotMet("$.iban", "a valid checksum", "DE00"),
                        new Missing("$.iban.country"),
                        new Unexpected("$.iban[0]"),
                        new NotEqual("$.iban.bank", 1, 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "isNull", "NULL"})
    void resolve_answersIsNullItself(String func) {
        // when / then - the func isNull holds for the text "null"
        assertThat(differences(is(func), null)).isEmpty();
        assertThat(differences(is(func), "null")).containsExactly(new NotMet("$", "!is " + func, "null"));
        assertThat(differences(is(func), List.of())).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"notNull", "isNotNull", "!isNull"})
    void resolve_answersIsNotNullItself(String func) {
        // when / then
        assertThat(differences(is(func), null)).containsExactly(new NotMet("$", "!is " + func, null));
        assertThat(differences(is(func), "null")).isEmpty();
        assertThat(differences(is(func), Map.of())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"isNull", "notNull"})
    void resolve_rejectsArgsForIsNull(String func) {
        // given
        var shape = map("a", is(map("func", func, "args", map("x", "s3cr3t"))));

        // when / then - whatever the value
        for (var value : Arrays.asList(null, "text")) {
            assertThatThrownBy(() -> differences(shape, map("a", value)))
                    .isInstanceOf(BratException.class)
                    .hasMessageStartingWith("$.a: ")
                    .hasMessageContaining("[x]")
                    .hasMessageContaining("isNull")
                    .hasMessageNotContaining("s3cr3t");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"string", "notEmpty", "notUuid", "isRecorded"})
    void resolve_neverAsksAnotherFuncAboutNull(String func) {
        // when / then
        assertThat(differences(is(func), null)).containsExactly(new NotMet("$", "!is " + func, null));
        assertThat(seen).isEmpty();
    }

    @Test
    void resolve_doesNotNoticeAMistakeInAnIsForNull() {
        // when / then
        assertThat(differences(is("nubmer"), null)).containsExactly(new NotMet("$", "!is nubmer", null));
    }

    // ---------- what a func compares with ----------

    static Stream<Arguments> comparisons() {
        return Stream.of(
                Arguments.of(map("greaterThan", 18), 19, 18, "!is greaterThan 18"),
                Arguments.of(map("greaterThan", 18), "19", "18", "!is greaterThan 18"),
                Arguments.of(map("notEqualTo", "x"), "y", "x", "!is notEqualTo \"x\""),
                Arguments.of(map("startsWith", "ORD-"), "ORD-1", "X", "!is startsWith \"ORD-\""),
                Arguments.of(
                        map("contains", "admin"), List.of("admin", "dev"), List.of("dev"), "!is contains \"admin\""),
                Arguments.of(map("oneOf", Arrays.asList("a", 1)), "a", "b", "!is oneOf [\"a\", 1]"),
                Arguments.of(
                        map("contains", map("sku", "a", "n", 1)),
                        List.of(map("sku", "a", "n", 1)),
                        List.of(),
                        "!is contains {sku=\"a\", n=1}"),
                Arguments.of(map("func", "isGreaterThan", "b", 18), 19, 5, "!is isGreaterThan 18"),
                Arguments.of(
                        map("func", "isCloseTo", "b", new BigDecimal("1E+1"), "args", map("offset", "0.5")),
                        10.25,
                        11,
                        "!is isCloseTo 10 {offset=0.5}"));
    }

    @ParameterizedTest
    @MethodSource("comparisons")
    void resolve_asksAFuncWithWhatItComparesWith(Object func, Object matching, Object other, String expectation) {
        // when / then
        assertThat(differences(map("v", is(func)), map("v", matching))).isEmpty();
        assertThat(differences(map("v", is(func)), map("v", other)))
                .containsExactly(new NotMet("$.v", expectation, other));
    }

    @Test
    void resolve_handsOverWhatAFuncComparesWithAsItIs() {
        // given
        var structure = map("sku", List.of(1, "a"));

        // when
        result(is(map("isRecorded", structure)), 7);
        result(is(map("func", "isRecorded", "b", 5, "args", map("x", 1))), 7);

        // then
        assertThat(seen).extracting(Condition::getB).containsExactly(structure, 5);
        assertThat(seen).extracting(Condition::getArgs).containsExactly(Map.of(), Map.of("x", "1"));
    }

    @Test
    void resolve_asksComparingFuncsOfAListInOrderToo() {
        // given - greaterThan cannot take text, and is never asked about it
        var shape = is(List.of("number", map("greaterThan", 18), map("lessThan", 65)));

        // when / then
        assertThat(differences(shape, 30)).isEmpty();
        assertThat(differences(shape, 5)).containsExactly(new NotMet("$", "!is greaterThan 18", 5));
        assertThat(differences(shape, 70)).containsExactly(new NotMet("$", "!is lessThan 65", 70));
        assertThat(differences(shape, "abc")).containsExactly(new NotMet("$", "!is number", "abc"));
    }

    @Test
    void resolve_putsTheDifferencesOfAStructuralComparisonUnderTheValue() {
        // when / then - isEqualTo says itself what differed
        assertThat(differences(map("v", is(map("equalTo", map("n", 1)))), map("v", map("n", 2))))
                .extracting(Difference::path)
                .containsExactly("$.v.n");
    }

    @Test
    void resolve_doesNotEscapeTheTextAFuncComparesWith() {
        // when / then - a secret holding a quote or a line break must still be found in it
        assertThat(differences(is(map("equalTo", "a\"b\nc")), "x"))
                .containsExactly(new NotMet("$", "!is equalTo \"a\"b\nc\"", "x"));
    }

    @Test
    void resolve_neverAsksAComparingFuncAboutNull() {
        // when / then - negated or not, and though a b that resolved to null is an error for any other value
        assertThat(differences(is(map("notEqualTo", "x")), null))
                .containsExactly(new NotMet("$", "!is notEqualTo \"x\"", null));
        assertThat(differences(is(map("equalTo", null)), null)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"matchesShape", "!matchesShape"})
    void resolve_failsWhenWhatAFuncComparesWithIsNull(String func) {
        // given - a token in it may resolve to null
        for (var written : List.of(map("equalTo", null), map("func", "equalTo", "b", null))) {
            var condition = new Condition(func, map("n", 5), map("n", is(written)));

            // when / then
            assertThatThrownBy(() -> rule.resolve(condition))
                    .isInstanceOf(BratException.class)
                    .hasMessageStartingWith("$.n: ")
                    .hasMessageContaining("'equalTo'")
                    .hasMessageContaining("null");
        }
    }

    @Test
    void resolve_failsForAValueAComparingFuncCannotTake() {
        // when / then
        assertThatThrownBy(() -> differences(map("n", is(map("greaterThan", 18))), map("n", "abc")))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.n: ")
                .hasMessageContaining("greaterThan");
    }

    @Test
    void resolve_namesWhatAFuncComparesWithInAOneOf() {
        // when / then
        assertThat(differences(oneOf(null, is(map("greaterThan", 18))), 5))
                .containsExactly(new NotMet("$", "one of null, !is greaterThan 18", 5));
    }

    // ---------- !oneOf ----------

    @Test
    void resolve_matchesWhatAtLeastOneEntryMatches() {
        // given
        var shape = oneOf(null, is("email"), "active", map("a", 1), List.of(), each(ANY));

        // when / then
        assertThat(differences(shape, null)).isEmpty();
        assertThat(differences(shape, "a@b.com")).isEmpty();
        assertThat(differences(shape, "active")).isEmpty();
        assertThat(differences(oneOf(null, is("email"), "active", 5, map("a", 1), List.of()), "x"))
                .containsExactly(new NotMet("$", "one of null, !is email, \"active\", 5, an object, an array", "x"));
        assertThat(differences(oneOf(is(map("func", "uuid")), each(ANY)), 5))
                .containsExactly(new NotMet("$", "one of !is uuid, an array", 5));
    }

    @Test
    void resolve_failsWhenAFuncOfAnEntryCannotAnswer() {
        // given - isUuid is an error on an object
        var shape = map("ref", oneOf(is("uuid"), map("id", is("uuid"))));
        var value = map("ref", map("id", "7f3f5b0e-1111-2222-3333-444455556666"));

        // when / then - though the next entry would match
        assertThatThrownBy(() -> differences(shape, value))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.ref: ")
                .hasMessageContaining("isUuid");
    }

    @Test
    void resolve_triesNoEntryAfterTheOneThatMatches() {
        // given
        var shape = oneOf(map("id", is("uuid")), is("uuid"));

        // when / then - isUuid, an error on an object, is not reached
        assertThat(differences(shape, map("id", "7f3f5b0e-1111-2222-3333-444455556666")))
                .isEmpty();
        assertThat(differences(shape, "7f3f5b0e-1111-2222-3333-444455556666")).isEmpty();
    }

    // ---------- errors and negation ----------

    @ParameterizedTest
    @ValueSource(strings = {"matchesShape", "!matchesShape"})
    void resolve_failsForAFuncThatCannotAnswerNegatedOrNot(String func) {
        // given
        var unknown = map("items", each(is("nubmer")));
        var wrongArgs = map("id", is(map("func", "isUuid", "args", map("x", 1))));

        // when / then
        assertThatThrownBy(() -> rule.resolve(new Condition(func, map("items", List.of(5)), unknown)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.items[0]: ")
                .hasMessageContaining("There is no func named 'nubmer'");
        assertThatThrownBy(() -> rule.resolve(new Condition(func, map("id", "x"), wrongArgs)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.id: ")
                .hasMessageContaining("[x]");
    }

    @Test
    void resolve_failsForAFuncWithANullArgOrInNeedOfAB() {
        // given - a token in args may resolve to null
        var nullArg = is(map("func", "isBetween", "args", map("min", 0, "max", null)));

        // when / then
        assertThatThrownBy(() -> differences(map("n", nullArg), map("n", 5)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.n: ")
                .hasMessageContaining("'max'");
        assertThatThrownBy(() -> differences(map("n", is("isEqualTo")), map("n", 5)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.n: ")
                .hasMessageContaining("b may not be null");
    }

    @Test
    void resolve_failsWithThePathWhenAFuncBreaks() {
        // given
        var broken = new ShapeConditionResolverRule(condition -> {
            throw new IllegalStateException("a bug");
        });

        // when / then
        assertThatThrownBy(() -> broken.resolve(new Condition("matchesShape", map("n", 5), map("n", is("uuid")))))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("$.n: ")
                .hasMessageContaining("'uuid'")
                .hasMessageContaining("IllegalStateException");
    }

    @Test
    void resolve_describesNestedEntriesOfAOneOfInShort() {
        // given
        var shape = oneOf(is(List.of("string", "notBlank")), oneOf(true, new BigDecimal("1E+1")));

        // when / then
        assertThat(differences(shape, 5))
                .containsExactly(new NotMet("$", "one of !is string and !is notBlank, one of true, 10", 5));
    }

    @Test
    void resolve_negatesWithoutDifferences() {
        // when / then
        assertThat(rule.resolve(new Condition("!matchesShape", "y", "x"))).contains(ConditionResult.holds());
        assertThat(rule.resolve(new Condition("notMatchesShape", "x", "x"))).contains(ConditionResult.of(false));
    }

    @Test
    void resolve_needsAShape() {
        // when / then
        assertThatThrownBy(() -> result(null, "x"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("b may not be null");
    }

    @Test
    void constructor_rejectsANullResolver() {
        // when / then
        assertThatThrownBy(() -> new ShapeConditionResolverRule(null)).isInstanceOf(BratException.class);
    }

    @Test
    void resolve_reportsANumberTooLargeForADoubleAsADifference() {
        // given - what a response's 1e400 is read as
        var value = map("id", Double.POSITIVE_INFINITY, "age", 31);

        // when / then - the other differences are reported beside it
        assertThat(differences(map("id", 5, "age", 30), value))
                .containsExactly(new NotEqual("$.id", 5, Double.POSITIVE_INFINITY), new NotEqual("$.age", 30, 31));
        assertThat(differences(map("id", new BigDecimal("1e400"), "age", 31), value))
                .extracting(Difference::path)
                .containsExactly("$.id");
    }
}
