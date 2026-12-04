/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.secrets;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

import dev.pbroman.brat.core.api.interpolation.InterpolationRule;
import dev.pbroman.brat.core.api.secrets.SecretsProvider;
import dev.pbroman.brat.core.api.secrets.SecretsProviderFactory;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.FunctionEvaluator;
import dev.pbroman.brat.core.interpolation.FunctionRegistry;
import dev.pbroman.brat.core.interpolation.InterpolationRuleDispatcher;
import dev.pbroman.brat.core.interpolation.InterpolationScanner;
import dev.pbroman.brat.core.interpolation.rules.SecretsInterpolationRule;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;

import static dev.pbroman.brat.core.util.JacksonUtils.locationOf;
import static dev.pbroman.brat.core.util.Require.noNullElements;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * Builds the chain of secrets providers described by a {@link SecretsProviderConfig}.
 * <p>
 * Sources are walked in order, each yielding one provider. The arguments a source's provider is
 * built from are interpolated immediately before it is created, against a chain holding only the
 * providers built before it — so a provider's configuration can resolve a secret from an earlier
 * source, but never from itself or from a later one. That restriction is structural rather than
 * checked: the earlier providers are simply the only ones that exist at that point, and a
 * configuration reaching further ahead fails as an unresolvable secret.
 * <p>
 * The environment-variable provider is the exception, and is available for those lookups wherever
 * it sits, because it is the only provider that needs no credentials of its own and so cannot take
 * part in a cycle. For ordinary lookups it stays last in the chain.
 * <p>
 * Resolved argument values may be secrets and do not pass through the masking that interpolated
 * suite configuration gets, so they appear in no log line and no exception message from here.
 */
@Slf4j
public final class SecretsBootstrap {

    /**
     * The provider type of the environment-variable provider.
     */
    public static final String SYSENV_TYPE = "sysenv";

    /**
     * The argument setting the environment-variable provider's prefix.
     */
    public static final String PREFIX_ARG = "prefix";

    private final List<InterpolationRule> bootstrapRules;
    private final UnaryOperator<String> envLookup;
    private final Map<String, SecretsProviderFactory> type2factoryMap = new HashMap<>();

    /**
     * Constructs a bootstrap over the factories and interpolation rules a run has available.
     *
     * @param factories the factories to create providers with; may be empty, which only builds
     *        chains needing no sources. Two factories declaring the same
     *        {@link SecretsProviderFactory#type()} is not an error — the later one wins and the
     *        replacement is logged at WARN, which is how a plugin overrides a built-in provider
     * @param bootstrapRules the interpolation rules provider arguments are resolved with,
     *        typically the {@code constants}, {@code env} and {@code params} rules; the rule
     *        resolving {@code ${secrets.…}} is supplied per step and must not be among them
     * @throws BratException if any argument is {@code null}, if {@code factories} or
     *         {@code bootstrapRules} holds a {@code null} element, or if {@code bootstrapRules}
     *         holds a rule resolving secrets
     */
    public SecretsBootstrap(List<SecretsProviderFactory> factories, List<InterpolationRule> bootstrapRules) {
        this(factories, bootstrapRules, System::getenv);
    }

    SecretsBootstrap(
            List<SecretsProviderFactory> factories,
            List<InterpolationRule> bootstrapRules,
            UnaryOperator<String> envLookup) {
        noNullElements(factories, "factories or any of its values may not be null");
        noNullElements(bootstrapRules, "bootstrapRules or any of its values may not be null");
        if (bootstrapRules.stream().anyMatch(c -> c instanceof SecretsInterpolationRule)) {
            throw new BratException("The bootstrapRules may not contain the SecretsInterpolationRule.");
        }
        for (SecretsProviderFactory factory : factories) {
            var replaced = type2factoryMap.put(factory.type(), factory);
            if (replaced != null) {
                log.warn(
                        "Two factories declare the secrets provider type '{}': {} replaces {}. The later one wins",
                        factory.type(),
                        factory.getClass().getName(),
                        replaced.getClass().getName());
            }
        }
        this.bootstrapRules = bootstrapRules;
        this.envLookup = envLookup;
    }

    /**
     * The factories this bootstrap creates providers with, one per type: where two declared the same
     * type, the later — the one that is used.
     *
     * @return an unmodifiable collection in no particular order; never {@code null}
     */
    public Collection<SecretsProviderFactory> factories() {
        return List.copyOf(type2factoryMap.values());
    }

    /**
     * Builds the provider chain {@code config} describes.
     * <p>
     * Each source yields its own provider, in list order, so two sources of the same type are two
     * independent providers and the earlier one wins a key both define. The environment-variable
     * provider is appended last, whether or not {@code config} configures {@code sysenv}: with a
     * {@code prefix} argument it uses that prefix, with an explicitly empty one it uses none, and
     * with no arguments at all it uses {@link SecretsUtils#DEFAULT_ENV_PREFIX}. Its own
     * arguments resolve without any secret being available, since nothing precedes it.
     * <p>
     * A type's arguments are interpolated once, when the first source of that type is reached, and
     * the result is reused by every later source of the same type — so they resolve to one value per
     * run regardless of where they are used. Source arguments are used exactly as given and are
     * never interpolated.
     * <p>
     * What a factory receives is the resolved arguments configured for the source's type, overlaid
     * with that source's own arguments, so a source can override what its type sets. A type with no
     * arguments configured leaves the source's own alone.
     *
     * @param config the provider arguments and ordered sources to build from
     * @param runtimeData the namespaces provider arguments are interpolated against
     * @return the chain, in source order and with the environment-variable provider last; a
     *         configuration with no sources yields a chain of that provider alone
     * @throws BratException if either argument is {@code null}, if a source names a type no factory
     *         was registered for, if a provider argument references a secret no
     *         already-built provider has, or if a factory fails to create its provider; whatever
     *         had already been built is closed before the failure propagates, so a chain that fails
     *         halfway leaks nothing
     */
    public CompositeSecretsProvider build(SecretsProviderConfig config, RuntimeData runtimeData) {
        return build(config, runtimeData, List.of());
    }

    /**
     * Builds the provider chain {@code config} describes, with {@code leading} ahead of every source.
     * <p>
     * Exactly {@link #build(SecretsProviderConfig, RuntimeData)}, except that {@code leading} is the
     * chain's first provider <strong>throughout</strong>: while the chain is being built, a provider
     * argument referencing a secret resolves it from {@code leading} first, and in the returned
     * chain {@code leading} wins every key it has. It is closed with the chain, and closed too if
     * building fails.
     *
     * @param config the provider arguments and ordered sources to build from
     * @param runtimeData the namespaces provider arguments are interpolated against
     * @param leading the provider consulted before every source; must not be {@code null}
     * @return the chain: {@code leading}, then the sources in order, then the environment-variable
     *         provider
     * @throws BratException under the same conditions as {@link #build(SecretsProviderConfig, RuntimeData)},
     *         or if {@code leading} is {@code null}
     */
    public CompositeSecretsProvider build(
            SecretsProviderConfig config, RuntimeData runtimeData, SecretsProvider leading) {
        nonNull(leading, "The leading secrets provider may not be null");
        return build(config, runtimeData, List.of(leading));
    }

    /**
     * Builds the chain with {@code leading} ahead of every source, closing them if building fails.
     *
     * @param config the provider arguments and ordered sources to build from
     * @param runtimeData the namespaces provider arguments are interpolated against
     * @param leading the providers ahead of every source, possibly none
     * @return the chain
     */
    private CompositeSecretsProvider build(
            SecretsProviderConfig config, RuntimeData runtimeData, List<SecretsProvider> leading) {
        nonNull(config, "The config may not be null");
        nonNull(runtimeData, "The runtimeData may not be null");
        var sourceTypesNotAvailable = config.sources().stream()
                .map(SecretsSource::type)
                .filter(type -> !type2factoryMap.containsKey(type))
                .toList();
        var providers = new ArrayList<SecretsProvider>(leading);
        if (!sourceTypesNotAvailable.isEmpty()) {
            closeAndThrow(
                    providers,
                    "The following sources have no factory registered for their provider type: "
                            + sourceTypesNotAvailable);
        }
        var sysenvProvider = createSysenvSecretsProvider(config);
        Map<String, Map<String, String>> type2interpolatedArgs = new HashMap<>();
        buildProviders(config, runtimeData, providers, sysenvProvider, type2interpolatedArgs);
        providers.add(sysenvProvider);
        return new CompositeSecretsProvider(providers);
    }

    private EnvVarSecretsProvider createSysenvSecretsProvider(SecretsProviderConfig config) {
        var prefix = config.argsFor(SYSENV_TYPE).get(PREFIX_ARG);
        return new EnvVarSecretsProvider(
                Objects.requireNonNullElse(prefix, SecretsUtils.DEFAULT_ENV_PREFIX), envLookup);
    }

    private void buildProviders(
            SecretsProviderConfig config,
            RuntimeData runtimeData,
            ArrayList<SecretsProvider> providers,
            SecretsProvider sysenvProvider,
            Map<String, Map<String, String>> type2interpolatedArgs) {
        for (SecretsSource source : config.sources()) {
            if (!type2interpolatedArgs.containsKey(source.type())) {
                var secretsInterpolationRule = createSecretsInterpolationRule(providers, sysenvProvider);
                try {
                    var interpolatedArgs =
                            interpolatedArgsOf(config.argsFor(source.type()), secretsInterpolationRule, runtimeData);
                    type2interpolatedArgs.put(source.type(), interpolatedArgs);
                } catch (BratException e) {
                    closeAndThrow(providers, e.getMessage());
                }
            }
            var factoryArgs = new HashMap<>(type2interpolatedArgs.get(source.type()));
            factoryArgs.putAll(source.args());
            try {
                providers.add(type2factoryMap.get(source.type()).create(factoryArgs));
            } catch (Exception e) {
                var detail =
                        switch (e) {
                            case JacksonException jackson -> locationOf(jackson);
                            case BratException brat -> ": " + brat.getMessage();
                            default -> " with " + e.getClass().getSimpleName();
                        };
                closeAndThrow(providers, "The SecretsProviderFactory for type '" + source.type() + "' failed" + detail);
            }
        }
    }

    private SecretsInterpolationRule createSecretsInterpolationRule(
            ArrayList<SecretsProvider> providers, SecretsProvider sysenvProvider) {
        var currentProviders = new ArrayList<>(providers);
        currentProviders.add(sysenvProvider);
        return new SecretsInterpolationRule(new CompositeSecretsProvider(currentProviders));
    }

    private Map<String, String> interpolatedArgsOf(
            Map<String, String> args, InterpolationRule secretsInterpolationRule, RuntimeData runtimeData) {
        var interpolated = new HashMap<>(args);
        var scanner = createInterpolationScanner(secretsInterpolationRule);
        interpolated.replaceAll(
                (key, value) -> scanner.outcome(value, runtimeData).asString());
        return interpolated;
    }

    private InterpolationScanner createInterpolationScanner(InterpolationRule secretsInterpolationRule) {
        var rules = new ArrayList<>(bootstrapRules);
        rules.add(secretsInterpolationRule);
        // No functions during bootstrap: provider configuration is resolved against a deliberately
        // narrow chain, and an empty registry makes a ${__…} here fail loudly rather than resolve
        // against something this layer never meant to offer.
        return new InterpolationScanner(
                new InterpolationRuleDispatcher(rules), new FunctionEvaluator(new FunctionRegistry(List.of())));
    }

    private void closeAndThrow(ArrayList<SecretsProvider> providers, String message) {
        providers.forEach(SecretsProvider::close);
        throw new BratException(message);
    }
}
