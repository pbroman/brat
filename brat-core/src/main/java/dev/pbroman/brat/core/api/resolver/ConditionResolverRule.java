/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;

/**
 * One pluggable rule of the condition-resolving chain: it answers the funcs it knows, for the
 * operands it can handle, and declines everything else.
 * <p>
 * It does not extend the capability interface it serves ({@link ConditionResolver}), because the
 * two contracts genuinely differ: a rule may decline, and whatever finally produces a verdict may
 * not.
 */
public interface ConditionResolverRule {

    /**
     * Resolves a {@link Condition} if it is this rule's to resolve.
     * <p>
     * <strong>Func names are normalised before matching</strong>, so one predicate answers to several
     * spellings: matching is case-insensitive, a leading {@code isNot}, {@code not} or {@code !} negates
     * the result, and one leading {@code is} is optional. The negation is read first: {@code isNotEqualTo}
     * and {@code notIsEqualTo} both reach the {@code isEqualTo} predicate negated, and
     * {@code isNotIsoDateTime} reaches {@code isIsoDateTime}. Only one negation is read, so
     * {@code !isNotEqualTo} matches nothing.
     * <p>
     * <strong>An implementation declines by returning an empty {@link Optional}</strong>, in either
     * of two cases: it does not know the func at all, or it knows the func but the operands do not
     * belong to its category — {@code isEqualTo} on two values that are not numbers is not the
     * number rule's to answer. Declining lets the dispatcher try the next rule, which is what makes
     * one AssertJ-style name usable across categories. The type-tagged spellings ({@code =} numeric,
     * {@code equals} string, {@code equal} date) stay available for an author who needs to force one
     * comparison.
     * <p>
     * <strong>{@code a} may be null</strong> — a JSON {@code null} in a response reaches a rule as
     * {@code null}. What a func answers for it is the rule's to decide.
     * <p>
     * Declining is not error handling: throw when the func is one this rule owns and resolving it
     * genuinely failed, or the failure will be silently passed to the next rule.
     *
     * @param condition the condition to resolve; never {@code null}
     * @return the verdict on the condition as written, negation included, or {@link Optional#empty()} if this
     *         rule declined the condition. A negated func that does not hold reports no differences
     * @throws BratException if {@code condition} is {@code null}, or if the func is one this rule
     *         owns and resolving it fails for a reason other than the operands' category
     */
    Optional<ConditionResult> resolve(Condition condition);

    /**
     * Returns the canonical name of every func this rule knows, such as {@code isEqualTo}.
     * <p>
     * It decides nothing about resolving. It is what an error lists when a suite names a func that does not
     * exist, and what tells that apart from a func whose rules all declined. A rule that leaves this empty
     * still resolves its funcs, but a condition it declines is reported as naming an unknown func.
     *
     * @return the canonical func names, un-negated; empty by default; never {@code null}
     */
    default Set<String> funcs() {
        return Set.of();
    }

    /**
     * Returns the priority of the resolver. Resolvers with higher priority are executed before ones with lower.
     * <p>
     * Priorities 0-100 are reserved for the core code.
     * <p>
     * Priority also decides which rule gets first refusal on a func that several categories answer
     * to, such as {@code isEqualTo}. The core order is date, number, string — string last,
     * since every value has a string form and it would otherwise never decline.
     *
     * @return the priority
     */
    default int priority() {
        return 0;
    }
}
