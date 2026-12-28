/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShapePatternChecksTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";

    private static void check(String yaml) {
        ShapePatternChecks.check(YamlComposer.compose(yaml, YamlLimits.SUITE), ORIGIN);
    }

    /** A suite with one assertion of {@code matchesShape}, its {@code b} at line 7, column 11. */
    private static String withB(String b) {
        return """
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - func: matchesShape
                          b: %s
                """.formatted(b);
    }

    // ---------- where one may stand ----------

    @Test
    void check_passesADocumentWithoutPatternsWhateverElseIsWrongWithIt() {
        // when / then
        assertThatCode(() -> check("requests: 5\nsubSuites: { a: 1 }\nskipCondition: [x]\n"))
                .doesNotThrowAnyException();
    }

    @Test
    void check_passesAnAssertionThatIsNotAMapping() {
        // when / then - its shape is for binding to report
        assertThatCode(() -> check("requests: [{ responseActions: { assertions: [5, null, [x]] } }]\n"))
                .doesNotThrowAnyException();
    }

    @Test
    void check_passesPatternsInTheBOfEveryCondition() {
        // when / then
        assertThatCode(() -> check("""
                        name: users
                        skipCondition: { func: matchesShape, b: !is number }
                        requests:
                          - name: read
                            skipCondition: { func: matchesShape, b: { id: !any } }
                            flowControl:
                              repeatUntil:
                                condition: { func: matchesShape, b: { status: !is notBlank } }
                            responseActions:
                              assertions:
                                - func: isNotNull
                                  chain:
                                    - { func: matchesShape, b: [1, !is number] }
                        subSuites:
                          - name: inner
                            skipCondition: { func: matchesShape, b: !any }
                            subSuites:
                              - name: innermost
                                requests:
                                  - name: read
                                    skipCondition: { func: matchesShape, b: !any }
                        """)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"matchesShape", "MATCHESSHAPE", "\"!matchesShape\"", "notMatchesShape"})
    void check_readsTheFuncInEverySpelling(String func) {
        // when / then
        assertThatCode(() -> check("skipCondition:\n  func: " + func + "\n  b: !any\n"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "skipCondition: { func: isEqualTo, b: { id: !is uuid } } | !is",
                "skipCondition: { b: !any } | !any",
                "skipCondition: { func: 5, b: !any } | !any",
                "skipCondition: { func: matchesShape, a: !any } | !any",
                "skipCondition: { func: matchesShape, args: { x: !any } } | !any",
                "description: !each [1] | !each",
                "setVars: { x: !oneOf [1] } | !oneOf",
                "requests: [{ requestDefinition: { body: { json: { func: matchesShape, b: !any } } } }] | !any",
                "requests: !each [1] | !each"
            })
    void check_rejectsAPatternAnywhereElse(String yaml, String tag) {
        // when / then
        assertThatThrownBy(() -> check(yaml + "\n"))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'" + tag + "'")
                .hasMessageContaining("'matchesShape'")
                .hasMessageContaining("at line 1, column ");
    }

    @Test
    void check_judgesAChainLinkByItsOwnFunc() {
        // when / then
        assertThatThrownBy(() -> check("""
                        requests:
                          - responseActions:
                              assertions:
                                - func: matchesShape
                                  b: !any
                                  chain:
                                    - func: isEqualTo
                                      b: !is number
                        """))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!is'")
                .hasMessageEndingWith("at line 8, column 15");
    }

    @Test
    void check_reportsTheFirstInDocumentOrder() {
        // when / then - the misplaced one comes before the malformed one
        assertThatThrownBy(() -> check("""
                        description: !any
                        skipCondition:
                          func: matchesShape
                          b: !each []
                        """))
                .isInstanceOf(BratException.class)
                .hasMessageEndingWith("at line 1, column 1");
    }

    // ---------- what each holds ----------

    @ParameterizedTest
    @ValueSource(
            strings = {
                "!is uuid",
                "!is null",
                "!is nubmer",
                "!is { func: isUuid }",
                "!is { func: isBetween, args: { min: 0, max: \"9\", strict: true } }",
                "!is [integer, { func: isBetween, args: { min: \"${vars.min}\" } }]",
                "!any",
                "!each [null]",
                "!each [[1, 2]]",
                "!oneOf [active]",
                "!oneOf [null, !is email, { a: !any }]"
            })
    void check_passesWhatEachKindTakes(String pattern) {
        // when / then
        assertThatCode(() -> check(withB(pattern))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "!is",
                "!is \" \"",
                "!is \"${vars.kind}\"",
                "!is []",
                "!any x",
                "!any null",
                "!any [1]",
                "!each",
                "!each string",
                "!each []",
                "!each [1, 2]",
                "!each { a: 1 }",
                "!oneOf",
                "!oneOf x",
                "!oneOf []",
                "!oneOf { a: 1 }"
            })
    void check_rejectsAPatternHoldingWhatItsKindDoesNotTake(String pattern) {
        // when / then
        assertThatThrownBy(() -> check(withB(pattern)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'" + pattern.split(" ")[0] + "'")
                .hasMessageEndingWith("at line 7, column 11");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "!is { args: { a: 1 } } | func",
                "!is { func: 5 } | func",
                "!is { func: [x] } | func",
                "!is { func: \"${vars.kind}\" } | func",
                "!is { func: isUuid, arg: { a: 1 } } | arg",
                "!is { func: isUuid, args: 5 } | args",
                "!is { func: isUuid, args: { a: [1] } } | a",
                "!is { func: isUuid, args: { a: null } } | a",
                "!is [number, null] | !is",
                "!is [number, 5] | !is",
                "!is [number, !is email] | !is",
                "!is [number, [email]] | !is"
            })
    void check_rejectsAFuncThatIsNotOneNamingWhatIsWrong(String pattern, String named) {
        // when / then
        assertThatThrownBy(() -> check(withB(pattern)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!is'")
                .hasMessageContaining("'" + named + "'")
                .hasMessageContaining("at line 7, column ");
    }

    @Test
    void check_placesAWrongKeyInsideAPatternAtThatKey() {
        // when / then
        assertThatThrownBy(() -> check("""
                        skipCondition:
                          func: matchesShape
                          b:
                            age: !is
                              func: isBetween
                              arsg: { min: 1 }
                        """))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'arsg'")
                .hasMessageEndingWith("at line 6, column 7");
    }

    @Test
    void check_looksInsideAPatternForOthers() {
        // when / then
        assertThatThrownBy(() -> check(withB("!each [{ sku: !oneOf [1, !each []] }]")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!each'")
                .hasMessageContaining("at line 7, column 39");
    }

    @Test
    void check_neverQuotesAValue() {
        // when / then - a shape may hold a literal credential
        assertThatThrownBy(() -> check(withB("!is { func: isUuid, args: { a: [s3cr3t] } }")))
                .isInstanceOf(BratException.class)
                .hasMessageNotContaining("s3cr3t");
    }

    // ---------- a field named once ----------

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{ nickname: x, \"nickname?\": y }",
                "{ \"nickname?\": y, nickname: x }",
                "[{ nickname: x, \"nickname?\": y }]",
                "!each [{ nickname: x, \"nickname?\": !is string }]"
            })
    void check_rejectsAFieldBothRequiredAndOptional(String shape) {
        // when / then - with patterns in the shape or without
        assertThatThrownBy(() -> check(withB(shape)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'nickname'")
                .hasMessageContaining("'nickname?'")
                .hasMessageContaining("at line 7, column ");
    }

    @Test
    void check_placesAFieldNamedTwiceAtItsSecondKey() {
        // when / then
        assertThatThrownBy(() -> check("""
                        skipCondition:
                          func: matchesShape
                          b:
                            nickname?: x
                            age: 5
                            nickname: x
                        """))
                .isInstanceOf(BratException.class)
                .hasMessageEndingWith("at line 6, column 5");
    }

    @Test
    void check_passesBothKeysOutsideAShapeAndAtDifferentPlacesInOne() {
        // when / then
        assertThatCode(() -> check("""
                        setVars: { a: 1, "a?": 2 }
                        skipCondition:
                          func: matchesShape
                          b: { "a?": { a: 1 }, b: { "a?": 1 } }
                        """)).doesNotThrowAnyException();
    }

    @Test
    void check_passesBothKeysInTheArgsOfAnIs() {
        // when / then
        assertThatCode(() -> check(withB("!is { func: isX, args: { a: 1, \"a?\": 2 } }")))
                .doesNotThrowAnyException();
    }
}
