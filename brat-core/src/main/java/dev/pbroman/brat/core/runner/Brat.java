/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.pbroman.brat.core.api.auth.AuthHandler;
import dev.pbroman.brat.core.api.handler.RequestHandler;
import dev.pbroman.brat.core.api.interpolation.BratFunction;
import dev.pbroman.brat.core.api.interpolation.InterpolationRule;
import dev.pbroman.brat.core.api.interpolation.RequestDefinitionInterpolator;
import dev.pbroman.brat.core.api.listener.RunControl;
import dev.pbroman.brat.core.api.listener.RunListener;
import dev.pbroman.brat.core.api.rendering.OutcomeRenderer;
import dev.pbroman.brat.core.api.rendering.OutcomeRendererRule;
import dev.pbroman.brat.core.api.reporting.ReporterContext;
import dev.pbroman.brat.core.api.reporting.RunReporter;
import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.api.resolver.ConditionResolverRule;
import dev.pbroman.brat.core.api.secrets.SecretsProviderFactory;
import dev.pbroman.brat.core.auth.ApiKeyAuthHandler;
import dev.pbroman.brat.core.auth.AuthHandlerRegistry;
import dev.pbroman.brat.core.auth.BasicAuthHandler;
import dev.pbroman.brat.core.auth.BearerAuthHandler;
import dev.pbroman.brat.core.auth.NoneAuthHandler;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.data.result.RequestResult;
import dev.pbroman.brat.core.data.result.RunResult;
import dev.pbroman.brat.core.data.result.SuiteError;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.handler.ApacheHttpRequestHandler;
import dev.pbroman.brat.core.interpolation.FunctionEvaluator;
import dev.pbroman.brat.core.interpolation.FunctionRegistry;
import dev.pbroman.brat.core.interpolation.configdata.AssertionInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.ChainedConditionInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.ConditionInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.FlowControlInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.HttpRequestDefinitionInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.RepeatUntilInterpolator;
import dev.pbroman.brat.core.interpolation.configdata.RequestDefinitionInterpolators;
import dev.pbroman.brat.core.interpolation.functions.StandardFunctions;
import dev.pbroman.brat.core.interpolation.rules.ConstantsInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.EnvInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.ParamsInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.ResponseBodyInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.ResponseHeaderInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.ResponseJsonInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.ResponseStatusCodeInterpolationRule;
import dev.pbroman.brat.core.interpolation.rules.VarsInterpolationRule;
import dev.pbroman.brat.core.launch.Environment;
import dev.pbroman.brat.core.launch.EnvironmentReader;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.core.launch.PreparedRun;
import dev.pbroman.brat.core.loader.SuiteLoader;
import dev.pbroman.brat.core.rendering.OutcomeRendererRuleDispatcher;
import dev.pbroman.brat.core.rendering.rules.ConsoleOutcomeRendererRule;
import dev.pbroman.brat.core.rendering.rules.LogOutcomeRendererRule;
import dev.pbroman.brat.core.rendering.rules.UnittestOutcomeRendererRule;
import dev.pbroman.brat.core.rendering.rules.VerboseCliOutcomeRendererRule;
import dev.pbroman.brat.core.reporting.ConsoleRunReporter;
import dev.pbroman.brat.core.reporting.RunReporterRegistry;
import dev.pbroman.brat.core.reporting.SensitiveValues;
import dev.pbroman.brat.core.resolver.condition.ConditionResolverRuleDispatcher;
import dev.pbroman.brat.core.resolver.condition.rules.BooleanConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.DateConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.FormatConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonSchemaConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.NumberConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.ShapeConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.StringConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.TypeConditionResolverRule;
import dev.pbroman.brat.core.secrets.FileSecretsProviderFactory;
import dev.pbroman.brat.core.secrets.SecretsBootstrap;
import dev.pbroman.brat.core.util.Require;
import lombok.extern.slf4j.Slf4j;

import static dev.pbroman.brat.core.util.Constants.HTTP;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * The composition root: assembles a runner once, then runs suites with it.
 * <p>
 * <strong>Wiring is separate from running</strong> because they take different inputs. What a runner
 * is made of — rules, functions, secrets provider factories, the request handler — is fixed for the
 * process; what a run needs is a suite and an environment. So {@code Brat.builder()} is called once
 * and {@link #run(Suite, Environment)} as often as wanted.
 *
 * <pre>{@code
 * try (var brat = Brat.builder().build()) {
 *     RunResult result = brat.run(Launch.of("orders.brat.yaml").withEnvironmentDirectory("dev"));
 * }
 * }</pre>
 *
 * <strong>A runner closes what it created, and nothing else.</strong> Request handlers live as long
 * as the runner, not the run: one runner serves any number of runs, and a handler's connection pool is
 * what they share. So {@link #close()} closes the handlers this runner created itself — those
 * discovered through {@code META-INF/services}, and the HTTP handler it supplies when nothing else
 * serves {@code http} — and never one added on the builder, which belongs to whoever created it.
 * <p>
 * <strong>Secrets are per run, not per runner.</strong> A secrets provider's own parameters are
 * interpolated against the run's namespaces, so the provider chain — and the interpolation the rest
 * of the run resolves through — is built inside {@link #run(Suite, Environment)}. A runner is
 * therefore safe to keep and reuse, and two runs never share a provider.
 * <p>
 * <strong>This is the batteries-included path, not the only one.</strong> The builder accepts
 * <em>additions</em> — rules, functions, factories, handlers, reporters — and no replacements for the
 * collaborators it assembles. A consumer wanting a different {@code Interpolation},
 * {@code ConditionResolver} or {@code ResponseHandler} constructs a {@code RequestProcessor} itself.
 */
@Slf4j
public final class Brat implements AutoCloseable {

    private final RunCollaborators collaborators;
    private final OutcomeRenderer renderer;
    private final RunReporterRegistry reporters;
    private final List<String> defaultReporters;
    private final List<AutoCloseable> owned;
    private final AtomicBoolean closed = new AtomicBoolean();

    private Brat(Builder builder) {
        // Handlers this runner creates are its to close, so a build that fails part-way closes them
        // rather than leaking a connection pool nobody can reach.
        var created = new ArrayList<AutoCloseable>();
        try {
            var loader = builder.classLoader;
            var functions =
                    PluginDiscovery.collect(StandardFunctions.all(), builder.functions, BratFunction.class, loader);
            // SuiteSchemaTest.coreRules() lists these too, to offer their funcs in the suite schema:
            // a rule added here belongs there as well.
            var conditionRules = PluginDiscovery.collect(
                    List.of(
                            new StringConditionResolverRule(),
                            new NumberConditionResolverRule(),
                            new BooleanConditionResolverRule(),
                            new DateConditionResolverRule(),
                            new FormatConditionResolverRule(),
                            new JsonConditionResolverRule(),
                            new TypeConditionResolverRule(),
                            new JsonSchemaConditionResolverRule()),
                    builder.conditionResolverRules,
                    ConditionResolverRule.class,
                    loader);
            // A shape asks every other rule, plugins included. Its own rule comes first, so that a plugin needs a
            // higher priority to override it, as for core's other rules.
            var allConditionRules = new ArrayList<ConditionResolverRule>();
            allConditionRules.add(new ShapeConditionResolverRule(new ConditionResolverRuleDispatcher(conditionRules)));
            allConditionRules.addAll(conditionRules);
            var factories = PluginDiscovery.collect(
                    List.of(new FileSecretsProviderFactory()),
                    builder.secretsProviderFactories,
                    SecretsProviderFactory.class,
                    loader);
            // Core's interpolation rules are not collected with the rest: the run's secrets rule goes
            // between core's and everyone else's, so the two halves are kept apart.
            var extraInterpolationRules =
                    PluginDiscovery.collect(List.of(), builder.interpolationRules, InterpolationRule.class, loader);

            // Only the three launch namespaces resolve a secrets provider's own parameters. Everything
            // here runs before any secret exists, so a rule needing one could never work.
            var constants = new ConstantsInterpolationRule();
            var env = new EnvInterpolationRule();
            var params = new ParamsInterpolationRule();
            var launchRules = List.<InterpolationRule>of(constants, env, params);
            var coreInterpolationRules = List.of(
                    constants,
                    env,
                    params,
                    new VarsInterpolationRule(),
                    new ResponseBodyInterpolationRule(),
                    new ResponseStatusCodeInterpolationRule(),
                    new ResponseHeaderInterpolationRule(),
                    new ResponseJsonInterpolationRule());
            this.collaborators = new RunCollaborators(
                    coreInterpolationRules,
                    extraInterpolationRules,
                    new FunctionEvaluator(new FunctionRegistry(functions)),
                    new ConditionResolverRuleDispatcher(allConditionRules),
                    new SecretsBootstrap(factories, launchRules),
                    protocolRegistryOf(builder, created),
                    authRegistryOf(builder, created),
                    new ConditionInterpolator(),
                    new AssertionInterpolator(new ChainedConditionInterpolator()),
                    new FlowControlInterpolator(new RepeatUntilInterpolator()));

            this.renderer = new OutcomeRendererRuleDispatcher(PluginDiscovery.collect(
                    List.of(
                            new ConsoleOutcomeRendererRule(),
                            new VerboseCliOutcomeRendererRule(),
                            new LogOutcomeRendererRule(),
                            new UnittestOutcomeRendererRule()),
                    builder.outcomeRendererRules,
                    OutcomeRendererRule.class,
                    loader));
            this.reporters = new RunReporterRegistry(PluginDiscovery.collect(
                    List.of(new ConsoleRunReporter(System.out)), builder.runReporters, RunReporter.class, loader));
            this.defaultReporters = List.copyOf(builder.defaultReporters);
            checkDefaultReporters();
        } catch (RuntimeException | Error e) {
            closeAll(created);
            throw e;
        }
        this.owned = List.copyOf(created);
    }

    /**
     * Rejects a default reporter this runner cannot create a listener for, so that the mistake fails
     * the build rather than every {@link #run(Suite, Environment)}.
     * <p>
     * Each default is looked up and created once with empty arguments — the arguments a default
     * reporter always gets — and the listener is discarded. That is safe because creating a listener
     * acquires nothing.
     *
     * @throws BratException if a default names no registered reporter, or if its reporter rejects
     *         empty arguments
     */
    private void checkDefaultReporters() {
        for (String name : defaultReporters) {
            try {
                reporter(name, Map.of());
            } catch (BratException e) {
                throw new BratException("The default reporter '" + name + "' cannot be used: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Assembles what a runner knows about protocols: every registered handler, every request
     * definition interpolator, and which handler a protocol falls back to.
     * <p>
     * <strong>Three sources, in one order</strong> — core's own, then what the builder was given,
     * then what the classloader declares. Later wins where two carry the same key, because that is
     * the order of increasing specificity: core ships defaults, an application wires its baseline,
     * and an end user who can do neither drops in a jar. Core contributes an interpolator (for
     * {@code HttpRequestDefinition}) and, <strong>only when neither the builder nor the classloader
     * supplies a handler for {@code http}</strong>, an {@code ApacheHttpRequestHandler} this runner
     * creates and therefore closes. Supplying one only as a fallback is what keeps a wired HTTP client
     * from sitting beside an idle second pool, and from being shadowed by it.
     * <p>
     * <strong>The built-in default is seeded here, and only when it can be honoured.</strong> If
     * nothing was configured as the default for {@code http} and a handler named
     * {@link ApacheHttpRequestHandler#NAME} is registered for it, that
     * one becomes the default — so adding a second HTTP handler, by wiring or by a plugin jar
     * appearing on the classpath, never silently changes which client an existing suite uses. Where
     * that handler is not registered, nothing is seeded and the registry's own ladder decides.
     *
     * @param builder the builder holding what was registered
     * @param created receives every handler this creates — each one discovered, and the default HTTP
     *        handler if one is supplied; <strong>modified</strong>, and filled before anything can
     *        throw, so a caller can close them whatever happens
     * @return the registry, with every inconsistency it can see already rejected
     * @throws BratException for anything {@link ProtocolRegistry} rejects at construction — a
     *         protocol whose definition type has no interpolator, two handlers for one protocol
     *         disagreeing about that type, a configured default naming a handler nobody registered
     */
    private static ProtocolRegistry protocolRegistryOf(Builder builder, List<AutoCloseable> created) {
        var interpolators = new ArrayList<RequestDefinitionInterpolator<?>>();
        interpolators.add(new HttpRequestDefinitionInterpolator());
        interpolators.addAll(builder.requestDefinitionInterpolators);
        for (RequestDefinitionInterpolator<?> discovered :
                PluginDiscovery.discover(RequestDefinitionInterpolator.class, builder.classLoader)) {
            interpolators.add(discovered);
        }

        var handlers = new ArrayList<>(builder.requestHandlers);
        for (RequestHandler<?, ?> discovered : PluginDiscovery.discover(RequestHandler.class, builder.classLoader)) {
            if (discovered instanceof AutoCloseable closeable) {
                created.add(closeable);
            }
            handlers.add(discovered);
        }
        if (handlers.stream().noneMatch(handler -> HTTP.equals(handler.protocol()))) {
            var fallback = new ApacheHttpRequestHandler();
            created.add(fallback);
            handlers.add(fallback);
        }

        var defaults = new LinkedHashMap<>(builder.defaultRequestHandlers);
        if (!defaults.containsKey(HTTP) && registers(handlers, HTTP, ApacheHttpRequestHandler.NAME)) {
            defaults.put(HTTP, ApacheHttpRequestHandler.NAME);
        }
        return new ProtocolRegistry(handlers, defaults, new RequestDefinitionInterpolators(interpolators));
    }

    /**
     * Assembles the auth handlers a runner can select, by type.
     * <p>
     * <strong>Three sources, in one order</strong> — core's built-ins, then what the builder was
     * given, then what the classloader declares — and a later handler replaces an earlier one of the
     * same type, so a builder registration overrides a built-in and a plugin jar overrides both.
     *
     * @param builder the builder holding what was registered
     * @param created receives every discovered handler that implements {@link AutoCloseable};
     *        <strong>modified</strong>, and filled before anything can throw, so a caller can close
     *        them whatever happens. Core's built-ins hold nothing to close, and a handler from the
     *        builder belongs to whoever created it, so neither is added
     * @return the registry
     * @throws BratException if a handler's {@code type()} is {@code null} or blank
     */
    private static AuthHandlerRegistry authRegistryOf(Builder builder, List<AutoCloseable> created) {
        var authHandlers = new ArrayList<>(List.of(
                new NoneAuthHandler(), new BasicAuthHandler(), new BearerAuthHandler(), new ApiKeyAuthHandler()));
        authHandlers.addAll(builder.authHandlers);
        for (AuthHandler discovered : PluginDiscovery.discover(AuthHandler.class, builder.classLoader)) {
            if (discovered instanceof AutoCloseable c) {
                created.add(c);
            }
            authHandlers.add(discovered);
        }
        return new AuthHandlerRegistry(authHandlers);
    }

    /**
     * Whether one of {@code handlers} answers to a {@code (protocol, name)} pair.
     *
     * @param handlers the handlers about to be registered
     * @param protocol the protocol to look for
     * @param name the handler name to look for
     * @return {@code true} if one of them declares both
     */
    private static boolean registers(List<RequestHandler<?, ?>> handlers, String protocol, String name) {
        return handlers.stream()
                .anyMatch(handler -> protocol.equals(handler.protocol()) && name.equals(handler.name()));
    }

    /**
     * Returns a builder for a runner.
     *
     * @return a new builder, carrying the core defaults and no plugins yet
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * A loader for suites this runner can execute.
     * <p>
     * <strong>The blessed path.</strong> The loader binds each {@code requestDefinition:} block to the
     * class the protocol's handler declares, so the two cannot drift: a document naming a protocol
     * this runner has no handler for fails at load, with a message, rather than at execution with a
     * cast. Auth types agree the same way: a document naming, without a token, an auth type this
     * runner has no handler for fails at load. Building a {@code SuiteLoader} by hand stays possible
     * for a consumer with its own protocol set, and that consumer owns the agreement.
     *
     * @return a loader over this runner's registered protocols and auth types; never {@code null}
     */
    public SuiteLoader loader() {
        return new SuiteLoader(
                collaborators.protocolRegistry().protocolBindings(),
                collaborators.authHandlerRegistry().types());
    }

    /**
     * A reader for environment directories this runner can run against.
     * <p>
     * The reader asks this runner's secrets provider factories whether they recognise a secrets
     * file's content — core's, the builder's and the discovered ones, one per type: a factory
     * replaced by a later one of the same {@code type()} is not asked, exactly as it is not used.
     * That is what lets a format brought by a plugin be recognised without its files declaring a
     * {@code type}.
     *
     * @return a reader over this runner's secrets provider factories; never {@code null}
     */
    public EnvironmentReader environmentReader() {
        return new EnvironmentReader(collaborators.secretsBootstrap().factories());
    }

    /**
     * Runs {@code suite} and every subSuite beneath it, and returns what happened.
     * <p>
     * <strong>What happens, in order:</strong> the run's {@code RuntimeData} is assembled from the
     * suite's {@code constants} and the environment's {@code env} and {@code params}; the secrets
     * chain is built from the environment's configuration against those namespaces; the interpolation
     * layer is composed around it; then the tree is walked, each request running through a
     * {@code RequestProcessor}. The order of the walk — setup, main and teardown at every level — is
     * {@code SuiteRunner}'s, and is what the suite-author documentation describes.
     * <p>
     * Nothing about a request escapes as an exception: a definition that cannot be interpolated, a
     * failed assertion and a failed capture all become data on that request's result. What throws is
     * structural — a suite that cannot be walked, a handler that is missing.
     * <p>
     * <strong>The run is reported by this runner's default reporters</strong> (see
     * {@link Builder#defaultReporters(List)}), each with a listener created for this run and empty
     * arguments. With none, the run is silent.
     *
     * @param suite the suite to run; must not be {@code null}
     * @param environment the launch namespaces and secrets configuration for this run; never
     *        {@code null}
     * @return the run's record, holding one {@link RequestResult}
     *         per request that ran, in execution order, and one {@link SuiteError} per suite that was
     *         aborted
     * @throws BratException if either argument is {@code null}, if this runner has been
     *         {@linkplain #close() closed}, if a body file the suite names with a token-free path does
     *         not exist, or if the run cannot be assembled — a secrets source naming an unregistered
     *         provider type, say
     */
    public RunResult run(Suite suite, Environment environment) {
        nonNull(suite, "The suite to run must not be null");
        nonNull(environment, "The environment to run against must not be null");
        var listeners =
                defaultReporters.stream().map(name -> reporter(name, Map.of())).toList();
        return run(RunPlanner.plan(Selector.ALL, suite), environment, listeners, RunControl.create());
    }

    /**
     * Creates the listener the named reporter reports one run with, for passing to
     * {@link #run(RunPlan, Environment, List, RunControl)}.
     *
     * <pre>{@code
     * brat.run(plan, environment, List.of(brat.reporter("console", Map.of("response", "all"))), control);
     * }</pre>
     *
     * Every call creates a fresh listener. It belongs to one run: handing the same listener to a
     * second run is undefined. Every reporter receives the same renderer, which knows the core render
     * kinds plus every {@code OutcomeRendererRule} this runner was given or discovered.
     *
     * @param name the reporter's {@code name()}, matched exactly; must not be {@code null}
     * @param args the reporter's arguments for this run, empty for none; must not be {@code null}
     * @return a new listener; never {@code null}
     * @throws BratException if either argument is {@code null}, if no reporter is registered under
     *         {@code name} — the message names the registered ones — if the reporter rejects
     *         {@code args}, or if it creates no listener
     */
    public RunListener reporter(String name, Map<String, String> args) {
        Require.nonNull(name, "The reporter name must not be null");
        Require.nonNull(args, "The reporter args must not be null");

        var listener = reporters.get(name).create(new ReporterContext(args, renderer));
        Require.nonNull(
                listener, String.format("The reporter must create a listener, the '%s' reporter did not", name));
        return listener;
    }

    /**
     * Runs the requests {@code plan} selects, reporting events as they happen and stopping when asked.
     *
     * <pre>{@code
     * var plan = RunPlanner.plan(Selector.ALL.tagged("smoke"), suite);
     * var result = brat.run(plan, environment, listeners, control);
     * }</pre>
     *
     * Each {@linkplain PlannedRequest#selected() selected} request runs as in a full run, in the same order.
     * A request that is not selected is not sent and appears in no event and no result, and neither does a
     * suite with no selected request in it or beneath it. Such a suite's {@code setVars} are still computed,
     * so a selected request can read them; a failure computing them fails only a request that reads the var,
     * not the run. As in a full run, nothing beneath a suite that is skipped or aborted on entry is
     * computed. A var declared beneath a skipped one stays unset, and reads as empty; one beneath a suite
     * outside the selection that is aborted fails the request that reads it, naming that suite and why.
     * <p>
     * A var that only unselected requests would have captured fails the request that reads it, naming a
     * request that was not selected.
     * <p>
     * {@code RunStarted} is delivered before any other event and, once it has been, {@code RunFinished}
     * <strong>exactly once</strong> — on success, on cancellation and on a fatal error alike — so a
     * listener holding a file handle always has a point at which to flush and close; when a structural
     * failure ended the run, its {@link RunResult#error()} says what it was. A run that fails
     * at launch, before {@code RunStarted}, delivers no event at all. A listener that throws is logged
     * at WARN and the run continues, and so does a failure to add a request's sensitive values to the
     * mask; a reporting bug must not turn a green suite red.
     * <p>
     * Exactly {@code listeners} are called: the default reporters are not added.
     * <p>
     * {@code RunStarted} and the result both carry {@code plan} itself, so a listener knows from the start,
     * and a reader of the result afterwards, whether this was the whole suite.
     * <p>
     * <strong>{@code RunStarted} carries the run's {@link ValueMask mask}</strong>, filled as the run
     * goes: every value a secrets provider returns is added as a secret when it is returned, and before
     * a {@code RequestFinished} is delivered, what looks sensitive in that request and its response is
     * added as described by {@link SensitiveValues}. So a listener rendering a request on
     * {@code RequestFinished} masks with everything that request revealed.
     * <p>
     * Stopping is checked <strong>before every suite and every request</strong>, so an in-flight request
     * finishes. After a {@link RunControl#stop() stop} no setup or main request starts and no suite is
     * entered, while every suite still open runs its teardown; after a {@link RunControl#cancel()
     * cancel} nothing starts, teardown included. Either way every suite already entered then reports
     * {@code SuiteExited(Cancelled)}, and the result has {@code cancelled} set.
     * <p>
     * Every {@code RequestStarted} is followed by a {@code RequestFinished}: a request whose handler
     * cannot be resolved aborts the run <em>before</em> it is announced, so no listener is left holding
     * a request that never ends.
     *
     * @param plan what to run, from {@link RunPlanner#plan}; must not be {@code null}
     * @param environment the launch namespaces and secrets configuration for this run; must not be
     *        {@code null}
     * @param listeners the listeners to deliver events to, in the order they are called; never
     *        {@code null}, possibly empty
     * @param runControl the channel a listener or the caller stops the run through; never
     *        {@code null}
     * @return the run's record, with {@code cancelled} set if the run was stopped or cancelled
     * @throws BratException under the same conditions as {@link #run(Suite, Environment)}, body files
     *         being checked for the selected requests only, or if {@code plan}, {@code listeners} or
     *         {@code runControl} is {@code null}
     */
    public RunResult run(RunPlan plan, Environment environment, List<RunListener> listeners, RunControl runControl) {
        nonNull(plan, "The plan to run must not be null");
        nonNull(environment, "The environment to run against must not be null");
        nonNull(listeners, "The listeners must not be null");
        nonNull(runControl, "The run control must not be null");
        requireOpen();
        // Before the first event: a body file that is not there is a launch failure, not a run that
        // started and then went wrong.
        BodyFileChecks.check(plan, environment.suiteLocation());

        return new Run(collaborators, listeners, runControl).execute(plan, environment);
    }

    /**
     * Reads {@code launch} and runs it, reported by this runner's default reporters.
     * <p>
     * The launch is read with this runner's own {@link #loader()} and {@link #environmentReader()} —
     * the suite file, then the environment directory if it names one — and the suite's location is
     * handed to the environment, so a bare path in the suite resolves next to the suite file. Then it
     * runs exactly as {@link #run(Suite, Environment)} runs.
     * <p>
     * <strong>Reading happens before the run starts.</strong> A launch that cannot be read throws
     * before any event is delivered, as a body file that is not there does.
     *
     * @param launch the launch to read and run; must not be {@code null}
     * @return the run's record
     * @throws BratException if {@code launch} is {@code null}, for anything reading it rejects — see
     *         {@link LaunchReader#read(Launch)} — or under the same conditions as
     *         {@link #run(Suite, Environment)}
     */
    public RunResult run(Launch launch) {
        var prepared = read(launch);
        return run(prepared.suite(), prepared.environment());
    }

    /**
     * Reads {@code launch} and runs it, reporting to {@code listeners} and stopping when asked.
     * <p>
     * Reads the launch as {@link #run(Launch)} does, before any event, then runs exactly as
     * {@link #run(RunPlan, Environment, List, RunControl)} runs — exactly {@code listeners} are
     * called.
     *
     * @param launch the launch to read and run; must not be {@code null}
     * @param listeners the listeners to deliver events to, in order; must not be {@code null}
     * @param runControl the channel the run is stopped through; must not be {@code null}
     * @return the run's record
     * @throws BratException if any argument is {@code null}, for anything reading the launch rejects,
     *         or under the same conditions as {@link #run(RunPlan, Environment, List, RunControl)}
     */
    public RunResult run(Launch launch, List<RunListener> listeners, RunControl runControl) {
        nonNull(listeners, "The listeners must not be null");
        nonNull(runControl, "The run control must not be null");
        var prepared = read(launch);
        return run(RunPlanner.plan(Selector.ALL, prepared.suite()), prepared.environment(), listeners, runControl);
    }

    /**
     * Reads {@code launch} with this runner's own loader and environment reader.
     *
     * @param launch the launch to read
     * @return the suite and its environment, joined
     * @throws BratException if {@code launch} is {@code null}, or for anything reading it rejects
     */
    private PreparedRun read(Launch launch) {
        nonNull(launch, "The launch to run must not be null");
        requireOpen();
        return new LaunchReader(loader(), environmentReader()).read(launch);
    }

    /**
     * Closes the request handlers and auth handlers this runner created, after which it runs nothing.
     * <p>
     * <strong>Which handlers.</strong> Those this runner created itself and that implement
     * {@link AutoCloseable}: every request handler and auth handler discovered through
     * {@code META-INF/services}, and the HTTP handler it supplied because
     * nothing else served {@code http}. A handler of either kind added on the builder is
     * <strong>never</strong> closed here — whoever created it closes it, which is what lets one handler
     * serve two runners, or a dependency-injection container close the handler it manages.
     * <p>
     * <strong>Failures.</strong> A handler that throws while closing is logged at WARN, and the rest
     * are still closed; nothing is thrown. Closing a closed runner does nothing.
     * <p>
     * <strong>Afterwards</strong> every {@code run} throws. A run still in progress when this is
     * called is undefined: close a runner only once its runs have returned.
     */
    @Override
    public void close() {
        if (!closed.getAndSet(true)) {
            closeAll(owned);
        }
    }

    /**
     * Refuses to go on once this runner has been closed.
     *
     * @throws BratException if {@link #close()} has been called
     */
    private void requireOpen() {
        if (closed.get()) {
            throw new BratException("This runner has been closed, so it runs nothing more; build another");
        }
    }

    /**
     * Closes every handler in {@code handlers}, logging a failure rather than letting it stop the
     * rest.
     *
     * @param handlers the handlers to close
     */
    private static void closeAll(List<AutoCloseable> handlers) {
        for (var handler : handlers) {
            try {
                handler.close();
            } catch (Exception e) {
                log.warn("The handler '{}' failed to close", handler.getClass().getName(), e);
            }
        }
    }

    /**
     * Collects what a runner is made of, then assembles it.
     * <p>
     * Every {@code add} method <strong>appends</strong>, which has opposite effects on the two kinds
     * of collection. A <em>rule</em> is searched in priority order, so an added rule at equal priority
     * is consulted after the core one and must declare a higher {@code priority()} to override it. A
     * <em>function</em> or a <em>provider factory</em> is collapsed into a registry keyed by
     * {@code name()} or {@code type()}, so an added one with a key core already uses replaces it,
     * logged at WARN; so is a <em>run reporter</em>, and so is an <em>auth handler</em>, by
     * {@code type()}. Priorities 0-100 are reserved for core.
     */
    public static final class Builder {

        private final List<InterpolationRule> interpolationRules = new ArrayList<>();
        private final List<ConditionResolverRule> conditionResolverRules = new ArrayList<>();
        private final List<BratFunction> functions = new ArrayList<>();
        private final List<SecretsProviderFactory> secretsProviderFactories = new ArrayList<>();
        private final List<RequestHandler<?, ?>> requestHandlers = new ArrayList<>();
        private final List<RequestDefinitionInterpolator<?>> requestDefinitionInterpolators = new ArrayList<>();
        private final Map<String, String> defaultRequestHandlers = new LinkedHashMap<>();
        private final List<OutcomeRendererRule> outcomeRendererRules = new ArrayList<>();
        private final List<RunReporter> runReporters = new ArrayList<>();
        private final List<AuthHandler> authHandlers = new ArrayList<>();
        private List<String> defaultReporters = List.of(ConsoleRunReporter.NAME);
        private ClassLoader classLoader = Brat.class.getClassLoader();

        /**
         * Adds an interpolation rule, consulted after the core rules at the same priority.
         *
         * @param rule the rule to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code rule} is {@code null}
         */
        public Builder interpolationRule(InterpolationRule rule) {
            nonNull(rule, "The rule to add must not be null");
            interpolationRules.add(rule);
            return this;
        }

        /**
         * Adds a condition resolver rule, consulted after the core rules at the same priority.
         *
         * @param rule the rule to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code rule} is {@code null}
         */
        public Builder conditionResolverRule(ConditionResolverRule rule) {
            nonNull(rule, "The rule to add must not be null");
            conditionResolverRules.add(rule);
            return this;
        }

        /**
         * Adds a function, reachable as {@code ${__name(…)}} for its own {@code name()}.
         *
         * @param function the function to add; must not be {@code null}. One whose name a core function
         *        already uses replaces it, logged at WARN naming both
         * @return this builder
         * @throws BratException if {@code function} is {@code null}
         */
        public Builder function(BratFunction function) {
            nonNull(function, "The function to add must not be null");
            functions.add(function);
            return this;
        }

        /**
         * Adds a secrets provider factory, reachable as a {@code type} in a secrets configuration.
         *
         * @param factory the factory to add; must not be {@code null}. One whose {@code type()} a core
         *        factory already uses replaces it, logged at WARN naming both
         * @return this builder
         * @throws BratException if {@code factory} is {@code null}
         */
        public Builder secretsProviderFactory(SecretsProviderFactory factory) {
            nonNull(factory, "The factory to add must not be null");
            secretsProviderFactories.add(factory);
            return this;
        }

        /**
         * Adds a handler that can perform requests, selectable by its own {@code name()}.
         * <p>
         * <strong>Adds rather than replaces.</strong> Several handlers for one protocol is the
         * ordinary case — a proxied, an mTLS and a plain client differ in configuration, not in
         * implementation — and a suite says which it wants. One whose {@code (protocol, name)} pair
         * another registration already used replaces that one, logged at WARN naming both.
         * <p>
         * <strong>It stays yours.</strong> The runner never closes a handler added here, so one that
         * holds a connection pool is closed by whoever created it.
         *
         * @param handler the handler to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code handler} is {@code null}
         */
        public Builder requestHandler(RequestHandler<?, ?> handler) {
            nonNull(handler, "The request handler must not be null");
            requestHandlers.add(handler);
            return this;
        }

        /**
         * Adds the interpolator for one request definition type, without which a protocol's requests
         * could be authored and never resolved.
         * <p>
         * A protocol needs one: its handler names a {@code definitionType()}, and a runner whose
         * registered protocol has no interpolator for that type fails to build rather than leaving
         * {@code ${...}} tokens in a request that then goes out on the wire. One for a type another
         * registration already covered replaces it, logged at WARN.
         *
         * @param interpolator the interpolator to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code interpolator} is {@code null}
         */
        public Builder requestDefinitionInterpolator(RequestDefinitionInterpolator<?> interpolator) {
            nonNull(interpolator, "The request definition interpolator must not be null");
            requestDefinitionInterpolators.add(interpolator);
            return this;
        }

        /**
         * Sets which handler a protocol uses when a suite names none, replacing any previously set
         * for that protocol.
         * <p>
         * Needed only where several handlers are registered for one protocol: with a single one it is
         * used anyway, and core seeds {@code http} with its own handler when that one is registered.
         * <strong>Never list order</strong> — plugin discovery order is unspecified, so a default has
         * to be named by somebody.
         *
         * @param protocol the protocol this default applies to; must not be {@code null} or blank
         * @param name the {@code name()} of the handler to use; must not be {@code null} or blank, and it
         *        must be registered by the time {@link #build()} runs
         * @return this builder
         * @throws BratException if either argument is {@code null} or blank
         */
        public Builder defaultRequestHandler(String protocol, String name) {
            Require.nonBlank(protocol, "The protocol of a default request handler must not be blank");
            Require.nonBlank(name, "The name of a default request handler must not be blank");
            defaultRequestHandlers.put(protocol, name);
            return this;
        }

        /**
         * Adds a rule for rendering interpolation outcomes, consulted after the core rules at the same
         * priority. A rule for a new kind needs no priority; one replacing a core kind needs one above
         * 100.
         *
         * @param rule the rule to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code rule} is {@code null}
         */
        public Builder outcomeRendererRule(OutcomeRendererRule rule) {
            nonNull(rule, "The rule to add must not be null");
            outcomeRendererRules.add(rule);
            return this;
        }

        /**
         * Adds a run reporter, selectable by its own {@code name()}.
         * <p>
         * Core registers {@code console}, printing to {@code System.out}; adding a
         * {@link ConsoleRunReporter} over another stream redirects it.
         *
         * @param reporter the reporter to add; must not be {@code null}. One whose name another
         *        registration already used replaces it, logged at WARN naming both
         * @return this builder
         * @throws BratException if {@code reporter} is {@code null}
         */
        public Builder runReporter(RunReporter reporter) {
            nonNull(reporter, "The run reporter to add must not be null");
            runReporters.add(reporter);
            return this;
        }

        /**
         * Adds an auth handler, selected by its {@code type()} when a suite declares
         * {@code auth: {type: …}}.
         * <p>
         * One whose type core or an earlier registration already uses replaces it, logged at WARN
         * naming both — the way to override a built-in type. A handler added here is never closed by
         * the runner: whoever created it closes it.
         *
         * @param handler the handler to add; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code handler} is {@code null}
         */
        public Builder authHandler(AuthHandler handler) {
            nonNull(handler, "The auth handler to add must not be null");
            authHandlers.add(handler);
            return this;
        }

        /**
         * Sets which reporters report a run started with {@link Brat#run(Suite, Environment)},
         * replacing the previous setting. Unless this is called, the default is the console reporter
         * alone, {@code ["console"]}. An empty list makes such a run silent.
         * <p>
         * A default reporter always gets empty arguments; to pass arguments, create its listener with
         * {@link Brat#reporter(String, Map)} and pass the listeners explicitly.
         *
         * @param names the reporters' names, in the order their listeners are called; must not be
         *        {@code null}, nor hold a {@code null} or blank name. Each must be registered by the
         *        time {@link #build()} runs, and must accept empty arguments
         * @return this builder
         * @throws BratException if {@code names} is {@code null} or holds a {@code null} or blank name
         */
        public Builder defaultReporters(List<String> names) {
            nonNull(names, "The default reporters must not be null");
            for (var name : names) {
                Require.nonBlank(name, "The name of a default reporter must not be blank");
            }
            this.defaultReporters = List.copyOf(names);
            return this;
        }

        /**
         * Sets the classloader plugins are discovered through, replacing the default.
         * <p>
         * The default is <strong>this class's own classloader</strong>, which finds a plugin jar on the
         * classpath beside {@code brat-core}. Pass a different one where that is not where the plugins
         * are — a servlet container, or an IDE plugin with its own loader.
         *
         * @param classLoader the loader to discover through; must not be {@code null}
         * @return this builder
         * @throws BratException if {@code classLoader} is {@code null}
         */
        public Builder classLoader(ClassLoader classLoader) {
            nonNull(classLoader, "The classloader to discover plugins through must not be null");
            this.classLoader = classLoader;
            return this;
        }

        /**
         * Discovers plugins and assembles everything that does not depend on a run.
         * <p>
         * Discovery happens here and once: every {@link InterpolationRule},
         * {@link ConditionResolverRule}, {@link BratFunction}, {@link SecretsProviderFactory},
         * {@link OutcomeRendererRule}, {@link RunReporter} and {@link AuthHandler} the classloader
         * declares is appended after
         * the core defaults and after anything added on this builder. A plugin that cannot be loaded
         * fails here, while nothing is running.
         * <p>
         * The builder may be reused afterwards; the returned runner is unaffected by later calls.
         *
         * <strong>A runner can always perform HTTP.</strong> Where no handler for {@code http} was
         * added or discovered, the runner creates an {@code ApacheHttpRequestHandler} and owns it — see
         * {@link Brat#close()}. So a builder given nothing at all still builds a working runner, and a
         * runner whose only handlers arrive by discovery builds too. If building then fails, the
         * handlers it created are closed before the failure propagates.
         * <p>
         * <strong>What it refuses to build</strong>, so that a wiring mistake is never discovered by a
         * request: a protocol whose definition type has no interpolator; two handlers for one
         * protocol disagreeing about which class an authored {@code requestDefinition:} binds to; a
         * default naming a handler nobody registered; a default reporter nobody registered, or one
         * that rejects the empty arguments it will get; and an auth handler whose {@code type()} is
         * {@code null} or blank.
         *
         * @return a runner ready to run suites
         * @throws BratException if a declared plugin cannot be loaded or instantiated, or if the
         *         registered protocols or default reporters are inconsistent in any of the ways above —
         *         each naming what is wrong and what was registered
         */
        public Brat build() {
            return new Brat(this);
        }
    }
}
