/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.core.runner.Brat;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * The {@code brat expand} command: prints a suite with its templates, cases and defaults applied.
 * <p>
 * <strong>Usage.</strong> {@code brat expand <suite> [--templates <dir>]...}. The suite is found as
 * {@code brat run} finds it — a file, or a directory holding one suite file — and so are its templates:
 * {@code templates/} beside the suite, each {@code --templates} directory in the order given, then the
 * classpath. No environment and no params: expanding a suite reads neither.
 * <p>
 * <strong>Output.</strong> On stdout, the expanded suite as YAML, as core's {@code LaunchReader.expand} prints
 * it: a header naming the suite file, the tree, and a comment above each value that came from a template, a
 * case or a {@code defaults:} block, saying where it was written. The suite is not bound, so one that expands
 * but would not load is printed; {@code brat run} reports why it does not load. Warnings — a placeholder sent
 * as written, an arg a template never uses — are logged on stderr at WARN, as for {@code brat run}.
 * <p>
 * <strong>Exit codes.</strong> {@code 0} when the suite was printed. {@code 2} for bad arguments, a suite or a
 * templates directory that is not there, or a suite that does not expand, with {@code brat: <message>} on
 * stderr and nothing on stdout.
 */
@Command(
        name = "expand",
        description = "Prints a suite with its templates, cases and defaults applied, and where each part came from.",
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
            "0:the expanded suite was printed",
            "2:it could not be expanded: bad arguments, no suite, a missing templates directory, a template"
                    + " that is not found or does not fit, a plugin that does not load"
        },
        footer = {"", "Save it with: brat expand orders.brat.yaml > orders.expanded.brat.yaml"})
final class ExpandCommand implements Callable<Integer> {

    private static final int PRINTED = 0;
    private static final int NOT_EXPANDED = 2;

    @Spec
    private CommandSpec spec;

    @Parameters(
            index = "0",
            paramLabel = "<suite>",
            description = "The suite file, or a directory holding one suite file.")
    private String suite;

    @Option(
            names = "--templates",
            paramLabel = "<dir>",
            description = "A directory of templates, searched after templates/ beside the suite and before the"
                    + " classpath, as for brat run. Repeatable, searched in the order given.")
    private List<String> templates = new ArrayList<>();

    @Option(
            names = "--plugins-dir",
            paramLabel = "<dir>",
            description = "A directory of plugin jars, loaded with their dependencies. Their code runs with your"
                    + " permissions: use only jars you trust.")
    private Path pluginsDir;

    @Option(
            names = {"-h", "--help"},
            usageHelp = true,
            description = "Show this help message and exit.")
    private boolean help;

    @Override
    public Integer call() {
        CliLogging.configure(false);
        String yaml;
        try (var plugins = PluginsDirectory.open(pluginsDir);
                var brat = Brat.builder().classLoader(plugins.classLoader()).build()) {
            yaml = new LaunchReader(brat.loader(), brat.environmentReader())
                    .expand(Launch.of(suite).withTemplates(templates));
        } catch (BratException e) {
            return notExpanded(e.getMessage());
        } catch (RuntimeException | Error e) {
            // An Error stops the expansion as surely as an exception, and is reported the same way.
            return notExpanded(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        var out = spec.commandLine().getOut();
        out.print(yaml);
        out.flush();
        return PRINTED;
    }

    /**
     * Reports that the suite could not be expanded.
     *
     * @param message what went wrong
     * @return the exit code
     */
    private int notExpanded(String message) {
        var err = spec.commandLine().getErr();
        err.println(BratCli.STDERR_PREFIX + message);
        err.flush();
        return NOT_EXPANDED;
    }
}
