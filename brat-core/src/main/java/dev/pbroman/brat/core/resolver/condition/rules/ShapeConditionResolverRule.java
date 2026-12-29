/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.Map;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResolver;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.BooleanText;
import dev.pbroman.brat.core.util.Constants;

import static dev.pbroman.brat.core.util.Constants.ARG_IGNORE_UNKNOWN;
import static dev.pbroman.brat.core.util.Constants.SHAPE_CONDITION;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Core resolver for {@code matchesShape}: whether {@code a}, of any kind and possibly {@code null}, has the shape
 * {@code b} describes, and where it does not.
 * <p>
 * {@code b} itself must not be {@code null}; {@code !is null} is the shape that matches {@code null}.
 * <p>
 * <strong>A shape is read from the top down</strong>, each value of it against the value at the same place in
 * {@code a}:
 * <ul>
 *   <li><strong>text, a number or a boolean</strong> matches an equal value of the same kind: {@code 30} matches
 *       neither {@code "30"} nor {@code true}. Numbers are equal by value, so {@code 30} matches {@code 30.0}. One too
 *       large for a {@code double}, which a response's {@code 1e400} is read as, matches no number;</li>
 *   <li><strong>{@code null}</strong> matches {@code null} only;</li>
 *   <li><strong>a mapping</strong> matches an object whose fields match its own, in any order. A field the object
 *       lacks is missing, unless its key ends with {@value ShapePattern#OPTIONAL_SUFFIX}: {@code nickname?} is
 *       the field {@code nickname}, which may be missing but has to match when it is there, {@code null}
 *       included. A field the mapping does not have is unexpected, unless
 *       {@value Constants#ARG_IGNORE_UNKNOWN} is {@code true}, which applies at every
 *       depth;</li>
 *   <li><strong>a sequence</strong> matches an array of as many elements, each matching the entry at its place.
 *       An element beyond the shorter one's end is missing or unexpected, whatever
 *       {@value Constants#ARG_IGNORE_UNKNOWN} says;</li>
 *   <li><strong>a {@link ShapePattern}</strong> matches as below.</li>
 * </ul>
 * <strong>The patterns:</strong>
 * <ul>
 *   <li>{@code !any} matches every value, {@code null} included;</li>
 *   <li>{@code !each} matches an array whose every element matches its one entry, so an empty one too;</li>
 *   <li>{@code !oneOf} matches a value that at least one of its entries matches. They are tried in their order, up
 *       to the first that matches;</li>
 *   <li>{@code !is} names one or more <strong>value funcs</strong>: condition funcs such as {@code isUuid}, each
 *       asked about the one value at that place, not about the whole of {@code a}. It matches a value they all hold
 *       for. They are asked in their order and only until one does not hold, so {@code [number, …]} keeps text from
 *       those after it. A value func is one the resolver given to the constructor knows, in any spelling and negated
 *       or not. It is asked with the value as its own {@code a}, what it is given to compare with as its {@code b}, and
 *       its {@code args} as text, as they are outside a shape. {@code !is {greaterThan: 18}} gives {@code 18} to
 *       {@code greaterThan}, as the long form {@code !is {func: greaterThan, b: 18}} does. So a value func compares
 *       as it does outside a shape too, and {@code greaterThan: 18} holds for the text {@code "19"}.</li>
 * </ul>
 * <strong>{@code null} never reaches a value func.</strong> {@code !is null} matches {@code null} alone, and not the
 * text {@code "null"}; {@code !is notNull} matches everything else; any other value func, negated or not, does not
 * match {@code null}. So for {@code null}, a mistake in an {@code !is}, such as a func that does not exist, is a
 * difference and not an error. The exception is {@code args} for {@code null} or {@code notNull}, which take none:
 * any is an error like that of a value func that throws, whatever the value.
 * <p>
 * <strong>Every difference is reported</strong>, each with its path. {@code $} stands for {@code a}, so
 * {@code $.address.zip} is the field {@code zip} of its {@code address}. The differences come in the order of the
 * shape. Unexpected fields, which the shape does not have, come last within their object, in the order the object has
 * them. What is reported:
 * <ul>
 *   <li>a text, number, boolean or {@code null} of the shape that is not matched is a
 *       {@link Difference.NotEqual};</li>
 *   <li>a field or element that is missing is a {@link Difference.Missing}, one that is not expected a
 *       {@link Difference.Unexpected};</li>
 *   <li>the rest are {@link Difference.NotMet}, expecting {@code an object}, {@code an array}, the value func
 *       of an {@code !is} with what it compares with and its args if it has any ({@code !is uuid},
 *       {@code !is greaterThan 18}, {@code !is isCloseTo 9.99 {offset=0.01}}), or for {@code !oneOf} its entries in
 *       short ({@code one of null, !is email, "active", an object}). What a func compares with is written in full:
 *       text in quotes and otherwise as it is, a list as {@code ["a", 1]} and a mapping as
 *       {@code {sku="a", n=1}};</li>
 *   <li>a value func that says itself what differed is reported in its own words, its paths put under the value it was
 *       given.</li>
 * </ul>
 * <strong>A value func that throws is an error, not a difference</strong>: it ends the comparison with a message
 * starting with the path of the value, so {@code !matchesShape} does not hold either. That is so for a value func
 * that does not exist, one that does not take such a value, one that needs a {@code b} and is given none, one
 * whose {@code b} is {@code null}, and one with wrong {@code args}, a {@code null} among them included. It is so
 * inside a {@code !oneOf} too: the entries after the one that threw are not tried.
 */
public final class ShapeConditionResolverRule extends AbstractConditionResolverRule {

    /**
     * Constructs the rule.
     *
     * @param valueFuncs what answers the value funcs; must not be {@code null}. It need not know
     *        {@code matchesShape} itself: a shape inside a shape is written in its place, not in an {@code !is}
     * @throws BratException if {@code valueFuncs} is {@code null}
     */
    public ShapeConditionResolverRule(ConditionResolver valueFuncs) {
        super(coreFuncs(valueFuncs));
    }

    private static Map<String, ConditionFunc> coreFuncs(ConditionResolver valueFuncs) {
        nonNull(valueFuncs, "What answers the value funcs of a shape must not be null");
        return Map.of(
                ShapePattern.MATCHES_SHAPE,
                ConditionFunc.explaining(
                        (a, b, args) -> {
                            var differences = new ShapeMatcher(valueFuncs, ignoresUnknown(args)).differences(b, a);
                            return new ConditionResult(differences.isEmpty(), differences);
                        },
                        ARG_IGNORE_UNKNOWN));
    }

    /**
     * Reads the {@value Constants#ARG_IGNORE_UNKNOWN} argument.
     *
     * @param args the arguments of {@code matchesShape}
     * @return whether it is {@code true}, in any case and whatever whitespace is around it; {@code false}
     *         when it is not given
     * @throws BratException if it is given and neither {@code true} nor {@code false}, naming the argument and
     *         {@code matchesShape}, never the value
     */
    private static boolean ignoresUnknown(Map<String, String> args) {
        var ignores = args.get(ARG_IGNORE_UNKNOWN);
        if (ignores == null) {
            return false;
        }
        return BooleanText.parse(ignores.trim())
                .orElseThrow(() -> new BratException(String.format(
                        "The '%s' argument of '%s' must be either true or false",
                        ARG_IGNORE_UNKNOWN, ShapePattern.MATCHES_SHAPE)));
    }

    @Override
    protected String category() {
        return SHAPE_CONDITION;
    }

    @Override
    protected boolean acceptsNull(String function) {
        return true;
    }
}
