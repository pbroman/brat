/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.File;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

import dev.pbroman.brat.core.api.listener.RunControl;
import dev.pbroman.brat.core.api.reporting.ReportDetail;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.core.launch.PreparedRun;
import dev.pbroman.brat.core.rendering.ReportMarkers;
import dev.pbroman.brat.core.reporting.ConsoleRunReporter;
import dev.pbroman.brat.core.runner.Brat;
import dev.pbroman.brat.core.runner.RunPlanner;
import org.apache.commons.lang3.StringUtils;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * The {@code brat run} command: runs one suite, reports it on stdout, and answers with an exit code.
 *
 * <pre>
 * brat run &lt;suite-or-directory&gt; [-e &lt;name&gt; | --env-dir &lt;path&gt;] [-p key=value]...
 *          [--select &lt;path&gt;]... [--tag &lt;tag&gt;]... [--exclude-tag &lt;tag&gt;]... [--dry-run[=paths]]
 *          [--templates &lt;dir&gt;]... [--plugins-dir &lt;dir&gt;] [--show-response &lt;scope&gt;]
 *          [--show-request &lt;scope&gt;] [--show-assertions &lt;scope&gt;] [--show-secrets] [--verbose]
 * </pre>
 *
 * <strong>What it runs.</strong> The arguments map onto a {@code Launch} and nothing more — every rule
 * about suites and environments is core's: the argument is the suite file, or a directory holding
 * exactly one; {@code -e}/{@code --environment} names an environment directory beside the suite;
 * {@code --env-dir} names any environment directory, relative to the working directory or absolute;
 * neither means no environment. {@code -e} and {@code --env-dir} are exclusive. Each
 * {@code -p}/{@code --param key=value} is a launch parameter — {@code ${params.key}}, or a namespace
 * override such as {@code env.baseUrl=…}; a key given twice keeps its last value. Each
 * {@code --templates <dir>} is a directory of templates, relative to the working directory or absolute,
 * or {@code classpath:…}; given several times, they are searched in the order given. They are searched
 * after {@code templates/} beside the suite and before the classpath, so they add templates and never
 * replace one beside the suite.
 * <p>
 * <strong>Plugins.</strong> {@code --plugins-dir <dir>} names a directory, relative to the working directory or
 * absolute, whose jars are searched for plugins, as {@link PluginsDirectory} says. It is given at most once;
 * without it, only what the command itself holds is used, and no directory is looked for. A directory that is
 * missing or holds no jar, a damaged jar, and a plugin that cannot be loaded, exit {@code 2} before anything is
 * printed on stdout, with {@code --dry-run} too.
 * <p>
 * <strong>Which requests run.</strong> {@code --select}, {@code --tag} and {@code --exclude-tag} each repeat,
 * and are what a {@link Selector} is given: the paths, the tags, and the excluded tags. With none of them
 * the whole suite runs. A selection that {@link RunPlanner#plan} rejects — a path or a tag that matches
 * nothing, or nothing left to run — exits {@code 2} before anything is printed on stdout. An
 * {@code --exclude-tag} no request carries does not: the run goes on, and stderr has one line for it,
 * {@code brat: warning: no request carries the excluded tag 'flakey'}.
 * <p>
 * <strong>{@code --dry-run}</strong> prints what would run, and runs nothing: the suite is loaded and the
 * selection applied, as for the run, warnings included, and the exit code is {@code 0}. No environment is
 * read and nothing is interpolated, so {@code -e}, {@code --env-dir}, {@code -p} and the {@code --show-*}
 * options are accepted and not looked at. Stdout has a first line ending in {@code dry run} where a run's
 * names the environment, then the listing of {@link DryRunRenderer#tree}. {@code --dry-run=paths} prints the
 * lines of {@link DryRunRenderer#paths} alone. The value must be attached with {@code =}: in
 * {@code --dry-run orders.brat.yaml} the file is the suite.
 * <p>
 * <strong>What the report shows.</strong> {@code --show-response}, {@code --show-request} and
 * {@code --show-assertions} each take {@code failures}, {@code all} or {@code none} ({@code assertions}
 * not {@code none}), and {@code --show-secrets} takes no value. They map onto the console reporter's
 * arguments {@code response}, {@code request}, {@code assertions} and {@code secrets: show}, and only
 * an option that was given is passed on, so a default is core's. A value core rejects exits {@code 2}
 * before anything is printed on stdout.
 * <p>
 * <strong>Stdout</strong> carries the run and nothing else: first one line naming what runs —
 * <pre>
 * brat run orders-api/orders.brat.yaml · environment dev
 * </pre>
 * — where the suite is the argument as given, followed by the suite file's name when the argument named
 * a directory, and the environment is the name given to {@code -e}, the path given to {@code --env-dir},
 * or {@code no environment}; then the console report of the run. The line is printed once the launch
 * has been read and the selection applied, so a launch that cannot be read, and a selection that is
 * rejected, print nothing on stdout.
 * <p>
 * <strong>Stderr</strong> carries everything else: the command's own errors, each one line beginning
 * {@code brat: } with no stack trace; its warnings, each one line beginning {@code brat: warning: }; the
 * lines a Ctrl-C prints; and the log. Without {@code --verbose},
 * nothing written to either stream holds a secret: core's messages never quote one, and the report masks
 * them. With it, a stack trace's causes may quote the suite file — the YAML parser's own message among
 * them — and the DEBUG log carries what the libraries beneath BRAT log.
 * <p>
 * <strong>The exit code:</strong>
 * <ul>
 *   <li>{@code 0} — the run passed, or {@code --dry-run} listed what would run;</li>
 *   <li>{@code 1} — the run failed: a request or assertion failed, a suite was aborted, or the run was
 *       stopped or cancelled;</li>
 *   <li>{@code 2} — it could not run: arguments picocli rejects (an unknown option, {@code -e} with
 *       {@code --env-dir}, a {@code -p} without {@code =}), a {@code --show-*} value the reporter
 *       rejects, a launch that cannot be read (no suite, an
 *       environment that is not there, a suite that does not load), a selection that matches nothing or
 *       leaves nothing to run, or a structural error that ended
 *       the run. Its message is printed to stderr, the stack trace too with {@code --verbose}. Any
 *       other failure — any exception, or an {@link Error} — exits {@code 2} the same way, its message
 *       naming its type.</li>
 * </ul>
 * <strong>{@code -h}/{@code --help}</strong> prints this command's usage — every argument and option,
 * the exit codes and how Ctrl-C stops a run — to stdout and exits with {@code 0}, without running
 * anything; the suite argument is not required with it.
 * <p>
 * <strong>Ctrl-C</strong> stops the run gracefully the first time — open suites run their teardown —
 * immediately the second time, and exits at once the third; see {@link InterruptStopper}.
 * <p>
 * <strong>Logging</strong> goes to stderr through {@code slf4j-simple}, configured by system properties
 * before the run builds anything that logs: {@code org.slf4j.simpleLogger.logFile} is
 * {@code System.err}, {@code org.slf4j.simpleLogger.defaultLogLevel} is {@code warn} — {@code debug}
 * with {@code --verbose} — and {@code org.slf4j.simpleLogger.showThreadName} is {@code false}. A
 * property already set, by {@code -D} on the {@code java} command line, is left as it is.
 */
@Command(
        name = "run",
        description = "Runs a suite and reports it.",
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
            "0:the run passed, or --dry-run listed what would run",
            "1:the run failed: a request or assertion failed, a suite was aborted, or the run was stopped",
            "2:it could not run: bad arguments, no suite, a missing environment, a suite that does not load,"
                    + " a selection that matches nothing, a plugin that does not load"
        },
        footer = {"", "Ctrl-C stops gracefully: open suites still run their teardown. A second Ctrl-C stops at once."})
final class RunCommand implements Callable<Integer> {

    private static final int PASSED = 0;
    private static final int FAILED = 1;
    private static final int NOT_RUN = 2;

    private static final String SEPARATORS = "/\\";

    private final Supplier<RunControl> controls;

    @Spec
    private CommandSpec spec;

    @Parameters(
            index = "0",
            paramLabel = "<suite-or-directory>",
            description = "The suite file, or a directory holding exactly one *.brat.yaml.")
    private String suite;

    @ArgGroup(exclusive = true)
    private EnvironmentChoice environment;

    @Option(
            names = {"-p", "--param"},
            paramLabel = "key=value",
            description = "A launch parameter, read as $${params.key}, or a namespace override such as env.baseUrl=….")
    private Map<String, String> params = new LinkedHashMap<>();

    @Option(
            names = "--select",
            paramLabel = "<path>",
            description = "Run only this request, or this suite's requests: its path as the report shows"
                    + " it, with or without the root suite's name, such as \"refusals/no body\". Repeatable."
                    + " The setup and teardown of the suites around it run too. --dry-run=paths prints the paths.")
    private List<String> selected = new ArrayList<>();

    @Option(
            names = "--tag",
            paramLabel = "<tag>",
            description = "Run only requests carrying this tag, or one of them when repeated.")
    private List<String> tags = new ArrayList<>();

    @Option(
            names = "--exclude-tag",
            paramLabel = "<tag>",
            description = "Do not run requests carrying this tag, whatever else selects them. Repeatable.")
    private List<String> excludedTags = new ArrayList<>();

    @Option(
            names = "--dry-run",
            arity = "0..1",
            paramLabel = "paths",
            preprocessor = DryRun.AttachedValueOnly.class,
            description = "Print what would run, and run nothing. Reads no environment. With =paths, print the"
                    + " selected requests' paths alone, one per line.")
    private DryRun dryRun;

    @Option(
            names = "--templates",
            paramLabel = "<dir>",
            description = "A directory of templates, searched after templates/ beside the suite and before the"
                    + " classpath: it adds templates, and never replaces one beside the suite. Repeatable,"
                    + " searched in the order given.")
    private List<String> templates = new ArrayList<>();

    @Option(
            names = "--plugins-dir",
            paramLabel = "<dir>",
            description = "A directory of plugin jars, loaded with their dependencies. Their code runs with your"
                    + " permissions: use only jars you trust.")
    private Path pluginsDir;

    @Option(
            names = "--show-response",
            paramLabel = "<scope>",
            description = "Show the response under failed requests (failures, the default), all of them, or none.")
    private String showResponse;

    @Option(
            names = "--show-request",
            paramLabel = "<scope>",
            description = "Show the request as sent under failed requests (failures, the default), all, or none.")
    private String showRequest;

    @Option(
            names = "--show-assertions",
            paramLabel = "<scope>",
            description = "Show the failed assertions (failures, the default) or all of them.")
    private String showAssertions;

    @Option(
            names = "--show-secrets",
            description = "Show values that only look sensitive, such as a token in a response."
                    + " A value from a secrets source stays masked.")
    private boolean showSecrets;

    @Option(
            names = "--verbose",
            description =
                    "Log at DEBUG, and print the stack trace of an error; either may quote the suite or its values.")
    private boolean verbose;

    @Option(
            names = {"-h", "--help"},
            usageHelp = true,
            description = "Show this help message and exit.")
    private boolean help;

    /** Constructs the command picocli runs, stopped through a new control per run. */
    RunCommand() {
        this(RunControl::create);
    }

    /**
     * Constructs the command over a source of run controls.
     *
     * @param controls supplies the control each run is stopped through, Ctrl-C included; must not be
     *        {@code null}
     */
    RunCommand(Supplier<RunControl> controls) {
        this.controls = controls;
    }

    @Override
    public Integer call() {
        // Before anything that logs exists: slf4j-simple reads its configuration once, on first use.
        CliLogging.configure(verbose);
        // In this order, so that the runner closes before the jars its handlers came from.
        try (var plugins = PluginsDirectory.open(pluginsDir);
                var brat = Brat.builder().classLoader(plugins.classLoader()).build()) {
            // Before anything is printed: a --show-* value the reporter rejects is a bad argument.
            var reader = new LaunchReader(brat.loader(), brat.environmentReader());
            if (dryRun != null) {
                return dryRun(reader);
            }
            var listeners = List.of(brat.reporter(ConsoleRunReporter.NAME, reporterArgs()));
            var prepared = reader.read(launch());
            var plan = plan(prepared);
            // The stream core's console reporter writes to, so this line and the report stay in order.
            PrintStream report = System.out;
            report.println(firstLine(prepared, shownEnvironment()));
            report.flush();
            var control = controls.get();
            var stopper = InterruptStopper.install(control, spec.commandLine().getErr());
            try {
                var result = brat.run(plan, prepared.environment(), listeners, control);
                return result.failed() ? FAILED : PASSED;
            } finally {
                stopper.close();
            }
        } catch (BratException e) {
            return notRun(e.getMessage(), e);
        } catch (RuntimeException | Error e) {
            // An Error ends the run as surely as an exception, and is no more evidence about the API.
            return notRun(e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * Prints what would run.
     *
     * @param reader reads the suite
     * @return {@code 0}
     */
    private int dryRun(LaunchReader reader) {
        // A launch naming no environment and no params, so neither is read.
        var prepared = reader.read(Launch.of(suite).withTemplates(templates));
        var plan = plan(prepared);
        // Rendered before the first line is printed, so a failure leaves stdout empty.
        var lines = dryRun == DryRun.paths ? DryRunRenderer.paths(plan) : DryRunRenderer.tree(plan);
        if (dryRun == DryRun.tree) {
            System.out.println(firstLine(prepared, "dry run"));
        }
        for (var line : lines) {
            System.out.println(line);
        }
        System.out.flush();
        return PASSED;
    }

    /**
     * What the selection options select, warning on stderr about each excluded tag no request carries.
     *
     * @param prepared the launch, read
     * @return the plan
     */
    private RunPlan plan(PreparedRun prepared) {
        var selector = Selector.ALL
                .selecting(selected.toArray(String[]::new))
                .tagged(tags.toArray(String[]::new))
                .excludingTags(excludedTags.toArray(String[]::new));
        var plan = RunPlanner.plan(selector, prepared.suite());
        var err = spec.commandLine().getErr();
        for (var tag : plan.unmatchedExcludedTags()) {
            err.println(BratCli.STDERR_PREFIX + "warning: no request carries the excluded tag '" + tag + "'");
        }
        err.flush();
        return plan;
    }

    /**
     * The console reporter's arguments: one per {@code --show-*} option given, none for one left out.
     *
     * @return the arguments
     */
    private Map<String, String> reporterArgs() {
        var args = new LinkedHashMap<String, String>();
        if (showResponse != null) {
            args.put(ReportDetail.RESPONSE, showResponse);
        }
        if (showRequest != null) {
            args.put(ReportDetail.REQUEST, showRequest);
        }
        if (showAssertions != null) {
            args.put(ReportDetail.ASSERTIONS, showAssertions);
        }
        if (showSecrets) {
            args.put(ReportDetail.SECRETS, ReportDetail.SECRETS_SHOW);
        }
        return args;
    }

    /**
     * The launch the arguments describe.
     *
     * @return the launch
     */
    private Launch launch() {
        var launch = Launch.of(suite).withParams(params).withTemplates(templates);
        if (environment == null) {
            return launch;
        }
        return environment.name != null
                ? launch.withEnvironment(environment.name)
                : launch.withEnvironmentDirectory(environment.directory);
    }

    /**
     * The line naming what runs: the suite as given, plus the file found when it named a directory,
     * and then {@code against}.
     *
     * @param prepared the launch, read
     * @param against what it runs against, or that it does not run
     * @return the line
     */
    private String firstLine(PreparedRun prepared, String against) {
        // By string rather than Path: an argument core accepts, such as a file:-prefixed one, need not
        // be a valid path on every platform.
        var fileName = lastSegment(prepared.environment().suiteLocation());
        var given = StringUtils.stripEnd(suite, SEPARATORS);
        String shown;
        if (fileName.equals(lastSegment(given))) {
            shown = suite;
        } else {
            shown = given + File.separator + fileName;
        }
        return "brat run " + shown + ReportMarkers.PART_SEPARATOR + against;
    }

    /**
     * The environment as given.
     *
     * @return what the first line says about it
     */
    private String shownEnvironment() {
        if (environment == null) {
            return "no environment";
        }
        return "environment " + (environment.name != null ? environment.name : environment.directory);
    }

    /**
     * The part of {@code path} after its last separator, either {@code /} or {@code \}.
     *
     * @param path a path or location
     * @return its last segment; all of it when it holds no separator
     */
    private static String lastSegment(String path) {
        return path.substring(StringUtils.lastIndexOfAny(path, "/", "\\") + 1);
    }

    /**
     * Reports why the run could not happen, and answers its exit code.
     *
     * @param message what went wrong
     * @param cause what was thrown, whose stack trace is printed with {@code --verbose}
     * @return {@code 2}
     */
    private int notRun(String message, Throwable cause) {
        var err = spec.commandLine().getErr();
        err.println(BratCli.STDERR_PREFIX + message);
        if (verbose) {
            cause.printStackTrace(err);
        }
        err.flush();
        return NOT_RUN;
    }

    /** Where the environment comes from: a name beside the suite, or a directory. Exclusive. */
    private static final class EnvironmentChoice {

        @Option(
                names = {"-e", "--environment"},
                paramLabel = "<name>",
                description = "The environment directory of that name, beside the suite.")
        private String name;

        @Option(
                names = "--env-dir",
                paramLabel = "<path>",
                description = "Any environment directory, relative to here or absolute.")
        private String directory;
    }
}
