/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation;

import java.util.List;

import dev.pbroman.brat.core.api.interpolation.BratFunction;
import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InterpolationScannerTest extends AbstractInterpolationTest {

    @Override
    protected String ownToken() {
        return "${vars.moo}";
    }

    private Interpolation scanner;

    /** The scanner is an {@link Interpolation}, not a rule, so it answers rather than declining. */
    @Override
    protected Object interpolate(String input, RuntimeData data) {
        return scanner.interpolate(input, data);
    }

    @BeforeEach
    void setUp() {
        // one real function, so routing can be observed rather than mocked: the mock rule stands in
        // for the dispatcher, and anything reaching it that should have gone to the evaluator (or
        // the other way round) shows up as the wrong value
        var registry = new FunctionRegistry(
                List.of(BratFunction.of("upper", args -> args.getFirst().toUpperCase())));
        scanner = new InterpolationScanner(mockRule, new FunctionEvaluator(registry));
    }

    @Test
    void outcome_carriesAWholeTokenNullValueThrough() {
        // given - one token spanning the whole input is returned whole, never spliced into text.
        // Built before the stubbing, not inside it: a throw while evaluating thenReturn's argument
        // leaves the shared mock half-stubbed and fails the next test instead of this one
        var nullOutcome = new InterpolationOutcome(null, "→ null");
        when(mockRule.outcome(eq("${vars.email}"), any())).thenReturn(nullOutcome);

        // when
        var outcome = scanner.outcome("${vars.email}", runtimeData);

        // then
        assertThat(outcome.value()).isNull();
    }

    @Test
    void outcome_throwsWhenANullValuedTokenSitsInsideALargerString() {
        // given
        var nullOutcome = new InterpolationOutcome(null, "→ null");
        when(mockRule.outcome(eq("${vars.email}"), any())).thenReturn(nullOutcome);

        // then - there is no text to splice in, so this is a failure rather than the word "null"
        assertThatThrownBy(() -> scanner.outcome("mailto:${vars.email}", runtimeData))
                .isInstanceOf(BratException.class);
    }

    @Test
    void interpolate_inputWithNoVariables() {
        // given
        var input = "this is a test";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(input);
    }

    @Test
    void interpolate_inputWithOneVariables() {
        // given
        var input = "this is a ${mock}";
        var expected = "this is a " + mockResult;

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void interpolate_inputWithTwoVariables() {
        // given
        var input = "this ${some.var} is a ${mock}";
        var expected = String.format("this %s is a %s", mockResult, mockResult);

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void interpolate_inputWithException() {
        // given
        when(mockRule.outcome(Mockito.anyString(), Mockito.any())).thenThrow(new BratException("mock"));
        var input = "this is a ${mock}";

        // when / then
        assertThatThrownBy(() -> interpolate(input, runtimeData)).isInstanceOf(BratException.class);
    }

    // --- a field that is nothing but one token keeps the resolved value's type ---

    @Test
    void interpolate_keepsTheResolvedTypeWhenTheFieldIsASingleToken() {
        // given — the rule resolves to a structure, not to text
        var items = List.of("a", "b");
        when(mockRule.outcome("${mock}", runtimeData)).thenReturn(new InterpolationOutcome(items, "${mock} → [a, b]"));

        // when
        var result = interpolate("${mock}", runtimeData);

        // then
        assertThat(result).isInstanceOf(List.class).isEqualTo(items);
    }

    @Test
    void interpolate_stringifiesATokenEmbeddedInSurroundingText() {
        // given — the same structured value, but now it has to be spliced into a string
        var items = List.of("a", "b");
        when(mockRule.outcome("${mock}", runtimeData)).thenReturn(new InterpolationOutcome(items, "${mock} → [a, b]"));

        // when
        var result = interpolate("items: ${mock}", runtimeData);

        // then
        assertThat(result).isEqualTo("items: [a, b]");
    }

    @Test
    void interpolate_treatsTwoAdjacentTokensAsTwoTokens() {
        // given — the token pattern is lazy, so a `matches()` check would take "${mock}${mock}"
        // for a single token and pass the first value straight through
        var input = "${mock}${mock}";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(mockResult + mockResult);
    }

    // --- routing: ${__…} goes to the evaluator, everything else to the dispatcher ---

    @Test
    void interpolate_routesACallToTheFunctionEvaluatorWhole() {
        // given — the regex this replaced cut this at the inner closing brace; the mock rule
        // resolves the argument once the evaluator sends it back through the scanner
        var input = "${__upper(${mock})}";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(mockResult.toUpperCase());
    }

    @Test
    void interpolate_routesALookupToTheDispatcher() {
        // when
        var result = interpolate("${mock}", runtimeData);

        // then — never offered to the evaluator, which knows no such function
        assertThat(result).isEqualTo(mockResult);
    }

    @Test
    void interpolate_splicesACallAndALookupInOneField() {
        // when
        var result = interpolate("${mock} then ${__upper(abc)}", runtimeData);

        // then
        assertThat(result).isEqualTo(mockResult + " then ABC");
    }

    @Test
    void interpolate_failsForAnUnknownFunctionRatherThanPassingItThrough() {
        // when / then — unlike an unrecognised namespace, a call is BRAT-specific and a typo is fatal
        assertThatThrownBy(() -> interpolate("${__nosuch(a)}", runtimeData)).isInstanceOf(BratException.class);
    }

    @Test
    void interpolate_leavesAnUnbalancedTokenAlone() {
        // given — no closing brace anywhere after the "${", so there is no token at all
        var input = "cost: ${100 or so";

        // when
        var result = interpolate(input, runtimeData);

        // then
        assertThat(result).isEqualTo(input);
    }

    @Test
    void interpolate_resolvesEachOccurrenceOfARepeatedTokenSeparately() {
        // given — a rule that answers differently each time, as a generator function will
        var counter = new java.util.concurrent.atomic.AtomicInteger();
        when(mockRule.outcome(eq("${mock}"), any())).thenAnswer(call -> {
            var next = "value" + counter.incrementAndGet();
            return new InterpolationOutcome(next, next);
        });

        // when
        var result = interpolate("${mock} and ${mock}", runtimeData);

        // then — not "value1 and value1", which replacing by text would have produced
        assertThat(result).isEqualTo("value1 and value2");
        assertThat(counter).hasValue(2);
    }

    @Test
    void interpolate_splicesEachTokenAtItsOwnPosition() {
        // given
        when(mockRule.outcome(eq("${a}"), any())).thenReturn(new InterpolationOutcome("A", "A"));
        when(mockRule.outcome(eq("${b}"), any())).thenReturn(new InterpolationOutcome("B", "B"));

        // when
        var result = interpolate("<${a}|${b}>", runtimeData);

        // then
        assertThat(result).isEqualTo("<A|B>");
    }

    // --- the escape ---

    @Test
    void outcome_readsAnEscapedTokenAsTextAndShowsBoth() {
        // when
        var outcome = scanner.outcome("Dear $${name}", runtimeData);

        // then
        assertThat(outcome.value()).isEqualTo("Dear ${name}");
        assertThat(outcome.reportingString()).isEqualTo("Dear $${name} → Dear ${name}");
        assertThat(outcome.containsSecret()).isFalse();
    }

    @Test
    void outcome_neverHandsAnEscapedTokenToAResolver() {
        // when
        scanner.outcome("$${vars.a} $${__upper(a)}", runtimeData);

        // then
        verifyNoInteractions(mockRule);
    }

    @Test
    void outcome_putsALiteralDollarBeforeAValueAndYieldsText() {
        // given
        when(mockRule.outcome(eq("${vars.price}"), any())).thenReturn(new InterpolationOutcome(5, "5"));

        // when / then
        assertThat(scanner.outcome("$$${vars.price}", runtimeData).value()).isEqualTo("$5");
    }

    @Test
    void outcome_masksASecretBesideAnEscape() {
        // given
        when(mockRule.outcome(eq("${secrets.pw}"), any())).thenReturn(new InterpolationOutcome("hunter2", "***", true));

        // when
        var outcome = scanner.outcome("$${pw}: $$${secrets.pw}", runtimeData);

        // then
        assertThat(outcome.value()).isEqualTo("${pw}: $hunter2");
        assertThat(outcome.reportingString()).isEqualTo("$${pw}: $$${secrets.pw} → ${pw}: $***");
        assertThat(outcome.containsSecret()).isTrue();
    }

    @Test
    void outcome_leavesDollarsThatEscapeNothing() {
        // when / then
        assertThat(scanner.outcome("US$$ 5 {a} $$", runtimeData))
                .isEqualTo(new InterpolationOutcome("US$$ 5 {a} $$", "US$$ 5 {a} $$"));
    }

    @Test
    void outcome_unescapesInsideAFunctionsArgumentOnce() {
        // when / then
        assertThat(scanner.interpolate("${__upper($${name})}", runtimeData)).isEqualTo("${NAME}");
        assertThat(scanner.interpolate("${__upper('$${a, b}')}", runtimeData)).isEqualTo("${A, B}");
        assertThat(scanner.interpolate("${__upper($$$${a})}", runtimeData)).isEqualTo("$${A}");
    }

    @Test
    void outcome_neverUnescapesAResolvedValue() {
        // given
        when(mockRule.outcome(eq("${vars.a}"), any())).thenReturn(new InterpolationOutcome("$${b}", "$${b}"));

        // when / then
        assertThat(scanner.interpolate("${vars.a}", runtimeData)).isEqualTo("$${b}");
        assertThat(scanner.interpolate("<${vars.a}>", runtimeData)).isEqualTo("<$${b}>");
    }

    @Test
    void outcome_leavesATokenNoRuleClaimsAsWritten() {
        // given
        when(mockRule.outcome(eq("${HOME:-$${x}}"), any()))
                .thenReturn(new InterpolationOutcome("${HOME:-$${x}}", "${HOME:-$${x}}"));

        // when / then
        assertThat(scanner.interpolate("at ${HOME:-$${x}}", runtimeData)).isEqualTo("at ${HOME:-$${x}}");
    }
}
