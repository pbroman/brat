/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.util.ArgsUtils;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.resolver.condition.FuncName;
import org.apache.commons.lang3.StringUtils;

import static dev.pbroman.brat.core.util.Constants.IS_NULL;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Abstract implementation of the {@link ConditionResolverRule} providing basic functionality: func names
 * matched in every spelling, negation, the checks that {@code b} is given and that every argument is one the
 * func declares, and the answer for a null {@code a}.
 */
public abstract class AbstractConditionResolverRule implements ConditionResolverRule {

    private final Map<String, ConditionFunc> funcMap;

    /** The canonical name of each func, keyed by its normalised form. */
    private final Map<String, String> canonicalNames;

    /**
     * Constructor receiving the funcs an extending class registers.
     * <p>
     * Each key is a func's <strong>canonical spelling</strong>, the one a suite author is offered:
     * {@code isEqualTo}, {@code containsKey}, {@code >=}. The rule then answers to every spelling that
     * normalises like it (see {@link ConditionResolverRule#resolve}), and its own code — the
     * predicates, {@link #accepts}, {@link #ignoreBNullCheck()}, its messages — only ever sees the
     * canonical one.
     *
     * @param funcs each func this rule answers to, keyed by its canonical spelling; must not be
     *        {@code null}, nor hold a {@code null} key or func
     * @throws BratException if two keys normalise to the same func ({@code isEqualTo} and
     *         {@code equalTo}), so one of them could never be reached; or if a key normalises to a
     *         negation ({@code notarize}, read as {@code arize} negated), so the func it names could
     *         never be reached un-negated
     */
    protected AbstractConditionResolverRule(Map<String, ConditionFunc> funcs) {
        // Checked while the arguments are evaluated, before any object exists, so a rejected map never
        // leaves a partly constructed rule behind.
        this(funcs, canonicalNames(funcs));
    }

    private AbstractConditionResolverRule(Map<String, ConditionFunc> funcs, Map<String, String> canonicalNames) {
        this.funcMap = Map.copyOf(funcs);
        this.canonicalNames = canonicalNames;
    }

    /** Maps each key's normalised form to the key, rejecting a key no spelling could reach. */
    private static Map<String, String> canonicalNames(Map<String, ConditionFunc> funcs) {
        var names = new HashMap<String, String>();
        for (var func : funcs.keySet()) {
            var prepared = FuncName.parse(func);
            if (prepared.negated()) {
                throw new BratException("The func '" + func + "' reads as a negation of '" + prepared.normalised()
                        + "', so it could never be reached un-negated. Name it without a leading 'not' or '!'");
            }
            var clash = names.put(prepared.normalised(), func);
            if (clash != null) {
                throw new BratException("The funcs '" + clash + "' and '" + func
                        + "' are the same func spelled two ways, so one of them could never be reached");
            }
        }
        return Map.copyOf(names);
    }

    /**
     * Returns the canonical spelling of every func this rule answers to — the keys its constructor was
     * given, which is what an editor offers for completion.
     * <p>
     * The rule may still decline one of these for operands outside its category: being listed means
     * the rule knows the name, not that it answers every condition using it. Negated spellings are not
     * listed, since every func can be negated.
     *
     * @return the canonical func names, unmodifiable, in no particular order; never {@code null}
     */
    @Override
    public Set<String> funcs() {
        return funcMap.keySet();
    }

    /**
     * Resolves {@code condition} if its func is one of this rule's keys, in any spelling, and declines
     * it otherwise.
     * <p>
     * <strong>A null {@code a} is only for {@code isNull}</strong>, and is dealt with here, before
     * {@link #accepts} is asked and without calling a predicate:
     * {@code isNull} is {@code true} and {@code isNotNull} {@code false}; every other func of this
     * rule's, negated or not, throws. A func this rule does not know is declined, null {@code a} or not,
     * so an unknown name is never answered here. A func {@link #acceptsNull} names is the exception: it is
     * asked as for any other {@code a}.
     * <p>
     * <strong>An argument the func does not declare is rejected</strong> before its predicate is called, once
     * the rule has accepted the condition.
     *
     * @param condition the condition to resolve; never {@code null}
     * @return the verdict, or {@link Optional#empty()} if the func is not this rule's, or {@link #accepts}
     *         declines the operands. The differences are those the func's check reported, and none for a
     *         negated func
     * @throws BratException if {@code condition} is {@code null}; if {@code a} is null and the func is
     *         one of this rule's other than {@code isNull} and those {@link #acceptsNull} names — the message
     *         names the func, says {@code a} is null and points at {@code isNull}/{@code isNotNull}; if the
     *         func is asked and needs a {@code b} but none is given; if {@code args} holds a key the func does
     *         not declare — the message names the key, the func and the keys it takes, never a value; or if the
     *         predicate or check fails or returns {@code null}
     */
    @Override
    public Optional<ConditionResult> resolve(Condition condition) {
        nonNull(condition, "The condition may not be null");
        var prepared = FuncName.parse(condition.getFunc());
        var func = canonicalNames.getOrDefault(prepared.normalised(), canonicalNames.get(prepared.unstripped()));
        if (func != null) {
            if (condition.getA() == null && !acceptsNull(func)) {
                var answer = answerForNull(func, prepared.negated());
                rejectUndeclaredArgs(func, condition.getArgs());
                return Optional.of(ConditionResult.of(answer));
            }
            if (!accepts(condition, func)) {
                return Optional.empty();
            }
            rejectUndeclaredArgs(func, condition.getArgs());
            nullCheckB(condition, func);
            try {
                var result = funcMap.get(func).check().check(condition.getA(), condition.getB(), condition.getArgs());
                nonNull(result, StringUtils.capitalize(subject(category(), func)) + " returned no result");
                return Optional.of(prepared.negated() ? result.negated() : result);
            } catch (BratException be) {
                throw be;
            } catch (RuntimeException re) {
                throw new BratException(String.format("Unable to resolve condition %s", condition), re);
            }
        }
        return Optional.empty();
    }

    /**
     * The answer for a null {@code a}, as {@link #resolve} documents it.
     *
     * @param func the func's canonical name
     * @param negate whether the author negated it
     * @return the verdict, for {@code isNull}
     * @throws BratException for any other func
     */
    private boolean answerForNull(String func, boolean negate) {
        if (IS_NULL.equalsIgnoreCase(func)) {
            return !negate;
        }
        throw new BratException(
                String.format("The 'a' value for the func '%s' is null; check it with isNull or isNotNull", func));
    }

    /**
     * The operand category this rule serves, such as {@code Number} or {@code String}, named in its
     * error messages.
     *
     * @return the category's name; never {@code null}
     */
    protected abstract String category();

    /**
     * Override this to return a list of functions that do not require the b argument.
     *
     * @return the canonical names of the funcs skipped by the null check
     */
    protected List<String> ignoreBNullCheck() {
        return List.of();
    }

    /**
     * Override this for a func that has an answer of its own for a null {@code a}, which then reaches
     * {@link #accepts} and the func's check as any other value does. The default is that none has.
     *
     * @param function the func's canonical spelling
     * @return whether the func is asked about a null {@code a}
     */
    protected boolean acceptsNull(String function) {
        return false;
    }

    /**
     * Override this to decline conditions whose operands do not belong to this rule's category, so
     * one func name can serve several categories. The default accepts everything, which is what the
     * fallback rule of a category chain wants.
     *
     * @param condition the condition about to be resolved, its func already matched
     * @param function the func's canonical spelling, as this rule keyed its predicate — whatever
     *         spelling or negation the author wrote — so a rule can accept some of its funcs for
     *         operands it declines for others
     * @return {@code true} if this rule should resolve {@code condition}, {@code false} to decline
     *         it and let the dispatcher try the next rule
     */
    protected boolean accepts(Condition condition, String function) {
        return true;
    }

    private void nullCheckB(Condition condition, String function) {
        if (condition.getB() == null && !ignoreBNullCheck().contains(function)) {
            throw new BratException(String.format("b may not be null for %s function '%s'", category(), function));
        }
    }

    /**
     * Rejects any argument the func does not declare, so a predicate only ever sees keys it knows.
     *
     * @param func the func's canonical name
     * @param args the condition's arguments
     * @throws BratException if {@code args} holds a key the func does not declare
     */
    private void rejectUndeclaredArgs(String func, Map<String, String> args) {
        var legalKeys = funcMap.get(func).argKeys().toArray(String[]::new);
        ArgsUtils.rejectUnknownArgs(args, subject(category(), func), legalKeys);
    }

    /**
     * Returns an argument {@code func} requires, naming the func if it is absent.
     *
     * @param args the func's arguments
     * @param category this rule's category, since a predicate is built statically and cannot ask for
     *        it
     * @param func the func whose arguments these are
     * @param key the argument to read
     * @return the value
     * @throws BratException if {@code args} has no entry for {@code key}
     */
    protected static String requiredArg(Map<String, String> args, String category, String func, String key) {
        return ArgsUtils.requiredArg(args, subject(category, func), key);
    }

    /**
     * Names this rule's func the way a message should read it.
     *
     * @param category the rule's category
     * @param func the func being resolved
     * @return the subject, for example {@code the Number func 'isBetween'}
     */
    protected static String subject(String category, String func) {
        return "the " + category + " func '" + func + "'";
    }
}
