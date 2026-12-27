/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Map;

import dev.pbroman.brat.core.loader.Placeholders.Placeholder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceholdersTest {

    // ---------- scan ----------

    @Test
    void scan_findsEachPlaceholderInOrderWithWhereItStandsAndEnds() {
        // when
        var result = Placeholders.scan("create {{user}} as {{ role }}");

        // then
        assertThat(result)
                .containsExactly(new Placeholder("user", 7, 15, false), new Placeholder("role", 19, 29, false));
    }

    @Test
    void scan_findsPlaceholdersNamingNothingTooWithTheirContentTrimmed() {
        // when
        var result = Placeholders.scan("{{}} {{ a b }} {{1x}}");

        // then
        assertThat(result).extracting(Placeholder::content).containsExactly("", "a b", "1x");
        assertThat(result).noneMatch(Placeholder::named);
    }

    @Test
    void scan_findsThePlaceholderInsideTripleBraces() {
        // when
        var result = Placeholders.scan("{{{x}}}");

        // then
        assertThat(result).containsExactly(new Placeholder("x", 1, 6, false));
    }

    @Test
    void scan_findsNoPlaceholderWhereTheBracesDoNotClose() {
        // then
        assertThat(Placeholders.scan("{{user")).isEmpty();
        assertThat(Placeholders.scan("{{user} }")).isEmpty();
        assertThat(Placeholders.scan("{user}")).isEmpty();
    }

    @Test
    void scan_findsNothingInTextWithoutBraces() {
        // then
        assertThat(Placeholders.scan("plain text")).isEmpty();
        assertThat(Placeholders.scan("")).isEmpty();
    }

    @Test
    void scan_tellsAPlaceholderInsideATokenFromOneOutside() {
        // when
        var result = Placeholders.scan("${vars.{{user}}Id} and {{user}}");

        // then
        assertThat(result).extracting(Placeholder::inToken).containsExactly(true, false);
    }

    @Test
    void scan_countsNestedTokensSoAPlaceholderAfterTheInnerOneClosesIsStillInside() {
        // when
        var result = Placeholders.scan("${__upper(${vars.a}, '{{user}}')}");

        // then
        assertThat(result).singleElement().extracting(Placeholder::inToken).isEqualTo(true);
    }

    @Test
    void scan_findsNoTokenAroundAPlaceholderWhereNothingClosesTheOpener() {
        // when - the engine sends "${unclosed" as written, so nothing here is inside a token
        var result = Placeholders.scan("${unclosed {{user}}");

        // then
        assertThat(result).singleElement().extracting(Placeholder::inToken).isEqualTo(false);
    }

    @Test
    void scan_countsALiteralBraceInsideATokenAsTheEngineDoes() {
        // when - the '{' in the argument keeps the token open past the first '}'
        var result = Placeholders.scan("${__f('{', '}', {{user}})} {{user}}");

        // then
        assertThat(result).extracting(Placeholder::inToken).containsExactly(true, false);
    }

    // ---------- Placeholder ----------

    @ParameterizedTest
    @ValueSource(strings = {"user", "_user", "user-name", "user_2", "U"})
    void named_isTrueForANameMatchingThePattern(String content) {
        // then
        assertThat(new Placeholder(content, 0, 0, false).named()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "1x", "-x", "x.y", "x:y"})
    void named_isFalseForAnyOtherContent(String content) {
        // then
        assertThat(new Placeholder(content, 0, 0, false).named()).isFalse();
    }

    @Test
    void written_rendersTheContentInBracesWithoutTheSpacingItWasWrittenWith() {
        // when
        var placeholder = Placeholders.scan("{{  user }}").getFirst();

        // then
        assertThat(placeholder.written()).isEqualTo("{{user}}");
    }

    // ---------- whole ----------

    @Test
    void whole_givesTheNameOfAStringThatIsOnePlaceholder() {
        // then
        assertThat(Placeholders.whole("{{status}}")).contains("status");
        assertThat(Placeholders.whole("{{ status }}")).contains("status");
    }

    @ParameterizedTest
    @ValueSource(strings = {" {{status}}", "{{status}} ", "x{{status}}", "{{a}}{{b}}", "status", ""})
    void whole_isEmptyForAStringThatIsNotExactlyOnePlaceholder(String text) {
        // then
        assertThat(Placeholders.whole(text)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{}}", "{{ a b }}", "{{1x}}"})
    void whole_isEmptyForASinglePlaceholderNamingNothing(String text) {
        // then
        assertThat(Placeholders.whole(text)).isEmpty();
    }

    // ---------- replace ----------

    @Test
    void replace_replacesEachNamedPlaceholderWhoseNameItHolds() {
        // when
        var result = Placeholders.replace("${vars.{{user}}Id} for {{ user }}", Map.of("user", "alice"));

        // then
        assertThat(result).isEqualTo("${vars.aliceId} for alice");
    }

    @Test
    void replace_leavesAPlaceholderNamingNothingOrAnUnknownNameAsWritten() {
        // when
        var result = Placeholders.replace("{{}} {{other}} {{user}}", Map.of("user", "alice"));

        // then
        assertThat(result).isEqualTo("{{}} {{other}} alice");
    }

    @Test
    void replace_leavesAPlaceholderNamingNothingAsWrittenEvenWhenValuesHoldItsContent() {
        // when
        var result = Placeholders.replace("{{ a b }} {{1x}}", Map.of("a b", "no", "1x", "no"));

        // then
        assertThat(result).isEqualTo("{{ a b }} {{1x}}");
    }

    @Test
    void replace_doesNotScanWhatItInserted() {
        // when
        var result = Placeholders.replace("{{a}}", Map.of("a", "{{b}}", "b", "no"));

        // then
        assertThat(result).isEqualTo("{{b}}");
    }

    @Test
    void replace_returnsTheTextUnchangedWhenNothingIsReplaced() {
        // when
        var result = Placeholders.replace("no placeholder {{other}}", Map.of("user", "alice"));

        // then
        assertThat(result).isEqualTo("no placeholder {{other}}");
    }

    @ParameterizedTest
    @CsvSource({
        "{{a}}${vars.p}, $, $$${vars.p}",
        "{{a}}${vars.p}, US$, US$$${vars.p}",
        "{{a}}${vars.p}, $$, $$$$${vars.p}",
        "{{a}}{{a}}${vars.p}, $, $$$$${vars.p}",
        "{{a}}$${name}, $, $$$${name}",
        "{{a}}${vars.p} {{a}}${vars.q}, $, $$${vars.p} $$${vars.q}",
        "{{a}}5, $, $5",
        "{{a}} ${vars.p}, $, $ ${vars.p}",
        "{{a}}${vars.p}, $5, $5${vars.p}"
    })
    void replace_keepsADollarAValueEndsInLiteral(String text, String value, String expected) {
        // when / then
        assertThat(Placeholders.replace(text, Map.of("a", value))).isEqualTo(expected);
    }

    @Test
    void replace_keepsADollarLiteralBeforeATokenAnotherValueHolds() {
        // when
        var result = Placeholders.replace("{{currency}}{{price}}", Map.of("currency", "$", "price", "${vars.price}"));

        // then
        assertThat(result).isEqualTo("$$${vars.price}");
    }
}
