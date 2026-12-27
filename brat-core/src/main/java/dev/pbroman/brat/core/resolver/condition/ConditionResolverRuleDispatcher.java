/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import dev.pbroman.brat.core.api.resolver.ConditionResolver;
import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Dispatcher of {@link ConditionResolverRule condition resolver rules}.
 * <p>
 * The dispatcher receives a list of {@link ConditionResolverRule condition resolver rules}, sorts them according to
 * priority and returns the result of the first matching resolver. If none is found, a {@link BratException} is thrown.
 */
public final class ConditionResolverRuleDispatcher implements ConditionResolver {

    protected final List<ConditionResolverRule> resolvers;

    /**
     * Constructs a dispatcher over the rules, sorted by descending priority — which also decides
     * which rule gets first refusal on a func several categories answer to.
     *
     * @param resolvers the rules to dispatch over
     */
    public ConditionResolverRuleDispatcher(List<ConditionResolverRule> resolvers) {
        this.resolvers = resolvers.stream()
                .sorted(Comparator.comparingInt(ConditionResolverRule::priority).reversed())
                .toList();
    }

    /**
     * Resolves the condition with the first rule, by descending priority, that does not decline it.
     *
     * @param condition the condition to resolve; must not be {@code null}
     * @return the verdict of that rule, as it gave it
     * @throws BratException if {@code condition} is {@code null}; if a rule throws; or if every rule declined,
     *         in one of two wordings: when no rule's {@link ConditionResolverRule#funcs() funcs} hold the func in
     *         any spelling, that there is no such func, naming it as written and listing every known func in
     *         alphabetical order; otherwise that the func does not take these values, showing the condition as
     *         {@link Condition#toString()} does, secrets masked
     */
    @Override
    public ConditionResult resolve(Condition condition) {
        nonNull(condition, "The condition may not be null");
        return resolvers.stream()
                .map(resolver -> resolver.resolve(condition))
                .flatMap(Optional::stream)
                .findFirst()
                .orElseThrow(() -> unresolved(condition));
    }

    /**
     * The error for a condition every rule declined, worded as {@link #resolve} documents it.
     */
    private BratException unresolved(Condition condition) {
        var func = condition.getFunc();
        var knownFuncs = resolvers.stream()
                .flatMap(rule -> rule.funcs().stream())
                .distinct()
                .sorted()
                .toList();
        if (knownFuncs.stream().noneMatch(FuncName.parse(func)::names)) {
            return new BratException(String.format("There is no func named '%s'. Known funcs: %s", func, knownFuncs));
        }
        return new BratException(String.format("The func '%s' does not take these values: '%s'", func, condition));
    }
}
