/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import dev.pbroman.brat.core.api.listener.RunControl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class RunCommandTest {

    private static final String FIXTURES = "src/test/resources/cli";
    private static final String ORDERS = FIXTURES + "/orders";
    private static final String ORDERS_FILE = ORDERS + "/orders.brat.yaml";

    private static final String SHOP = FIXTURES + "/selection/shop.brat.yaml";

    private static final String PLUGIN_SUITE = FIXTURES + "/plugin-function.brat.yaml";

    private static final String LEVEL = "org.slf4j.simpleLogger.defaultLogLevel";
    private static final String LOG_FILE = "org.slf4j.simpleLogger.logFile";
    private static final String THREAD_NAME = "org.slf4j.simpleLogger.showThreadName";
    private static final List<String> LOGGING = List.of(LEVEL, LOG_FILE, THREAD_NAME);

    @TempDir
    private Path temp;

    @BeforeEach
    @AfterEach
    void clearLoggingProperties() {
        LOGGING.forEach(System::clearProperty);
    }

    // ---------- exit codes ----------

    @Test
    void run_exitsWith0WhenTheRunPasses() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void run_exitsWith1WhenARequestFails() {
        // when - nothing listens on the environment's port, so the request errors
        var result = brat("run", ORDERS, "-e", "dev");

        // then
        assertThat(result.exitCode()).isEqualTo(1);
    }

    @Test
    void run_exitsWith1WhenTheRunIsStopped() {
        // given - a control stopped before the run starts, as a Ctrl-C at once would leave it
        Supplier<RunControl> stopped = () -> {
            var control = RunControl.create();
            control.stop();
            return control;
        };

        // when
        var result = brat(stopped, "run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.out()).contains("CANCELLED");
    }

    @Test
    void run_exitsWith2WhenTheSuiteIsNotThere() {
        // when
        var result = brat("run", FIXTURES + "/nosuch.brat.yaml");

        // then - nothing ran, so nothing is reported
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).startsWith("brat: ").contains("nosuch.brat.yaml");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void run_exitsWith2WhenTheDirectoryHoldsSeveralSuites() {
        // when
        var result = brat("run", FIXTURES + "/two");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("a.brat.yaml", "b.brat.yaml");
    }

    @Test
    void run_exitsWith2WhenTheEnvironmentIsNotThere() {
        // when
        var result = brat("run", ORDERS, "-e", "prod");

        // then - the message names what is there instead
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("prod", "dev");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void run_exitsWith2WhenTheSuiteDoesNotLoad() {
        // when
        var result = brat("run", FIXTURES + "/broken.brat.yaml");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("responsActions");
    }

    @Test
    void run_exitsWith2WhenBothEnvironmentFormsAreGiven() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "--env-dir", FIXTURES + "/envs/staging");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.out()).isEmpty();
    }

    @Test
    void run_exitsWith2ForAParamWithoutAnEqualsSign() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.out()).isEmpty();
    }

    @Test
    void run_exitsWith2ForAnUnknownScopeBeforePrintingAnything() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "--show-response", "some");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).startsWith("brat: ").contains("some");
    }

    @Test
    void run_exitsWith2ForShowAssertionsNone() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "--show-assertions", "none");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.out()).isEmpty();
    }

    @Test
    void run_passesEveryShowOptionToTheReport() {
        // when - nothing listens on the environment's port, so the request errors and shows what it sent
        var result = brat("run", ORDERS, "-e", "dev", "--show-request", "none", "--show-response", "all");

        // then - the request as sent is hidden although the request errored
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.out()).contains("ERROR").doesNotContain("request:");
    }

    @Test
    void run_acceptsShowSecretsWithoutAValue() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip=yes", "--show-secrets");

        // then
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void help_listsTheShowOptions() {
        // when
        var result = brat("run", "--help");

        // then
        assertThat(result.out())
                .contains("--show-response")
                .contains("--show-request")
                .contains("--show-assertions")
                .contains("--show-secrets");
    }

    @Test
    void run_exitsWith2AndNamesTheTypeOfAnUnexpectedException() {
        // given - a defect rather than a BratException
        Supplier<RunControl> broken = () -> new RunControl() {
            @Override
            public void stop() {
                // never called
            }

            @Override
            public void cancel() {
                // never called
            }

            @Override
            public boolean isStopping() {
                throw new IllegalStateException("boom");
            }

            @Override
            public boolean isCancelled() {
                throw new IllegalStateException("boom");
            }
        };

        // when
        var result = brat(broken, "run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("brat: ", "IllegalStateException", "boom");
    }

    @Test
    void run_exitsWith2AndNamesTheTypeOfAnError() {
        // given - an Error rather than an exception: no more evidence about the API than a defect is
        Supplier<RunControl> broken = () -> new RunControl() {
            @Override
            public void stop() {
                // never called
            }

            @Override
            public void cancel() {
                // never called
            }

            @Override
            public boolean isStopping() {
                throw new AssertionError("broken double");
            }

            @Override
            public boolean isCancelled() {
                throw new AssertionError("broken double");
            }
        };

        // when
        var result = brat(broken, "run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("brat: ", "AssertionError", "broken double");
    }

    // ---------- stderr ----------

    @Test
    void run_printsAnErrorAsOneLineWithoutAStackTrace() {
        // when
        var result = brat("run", FIXTURES + "/nosuch.brat.yaml");

        // then
        assertThat(result.err().lines().filter(line -> !line.isBlank())).hasSize(1);
        assertThat(result.err()).doesNotContain("\tat ");
    }

    @Test
    void run_printsTheStackTraceOfAnErrorWithVerbose() {
        // when
        var result = brat("run", FIXTURES + "/nosuch.brat.yaml", "--verbose");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).startsWith("brat: ").contains("\tat ");
    }

    // ---------- stdout ----------

    @Test
    void run_namesTheSuiteFileFoundInADirectoryAndTheEnvironmentFirst() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(result.out().lines().findFirst())
                .contains("brat run " + Path.of(ORDERS).resolve("orders.brat.yaml") + " · environment dev");
    }

    @Test
    void run_namesTheSuiteFileFoundInAPrefixedOrSlashTerminatedDirectory() {
        // when
        var prefixed = brat("run", "file:" + ORDERS, "-e", "dev", "-p", "skip=yes");
        var slashed = brat("run", ORDERS + "/", "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(prefixed.out().lines().findFirst())
                .contains("brat run file:" + ORDERS + File.separator + "orders.brat.yaml · environment dev");
        assertThat(slashed.out().lines().findFirst())
                .contains("brat run " + ORDERS + File.separator + "orders.brat.yaml · environment dev");
    }

    @Test
    void run_namesASuiteFileAsGivenAndNoEnvironment() {
        // when
        var result = brat("run", ORDERS_FILE, "-p", "skip=yes");

        // then
        assertThat(result.out().lines().findFirst()).contains("brat run " + ORDERS_FILE + " · no environment");
    }

    @Test
    void run_namesAnEnvironmentDirectoryAsGiven() {
        // when
        var result = brat("run", ORDERS_FILE, "--env-dir", FIXTURES + "/envs/staging", "-p", "skip=yes");

        // then
        assertThat(result.out().lines().findFirst())
                .contains("brat run " + ORDERS_FILE + " · environment " + FIXTURES + "/envs/staging");
    }

    @Test
    void run_printsTheReportAfterTheFirstLine() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        var lines = result.out().lines().toList();
        assertThat(lines.getFirst()).startsWith("brat run ");
        assertThat(lines.subList(1, lines.size())).anyMatch(line -> line.contains("SKIP   read an order"));
        assertThat(lines.getLast()).endsWith("PASSED");
    }

    @Test
    void run_passesANamespacedParamAsAnOverride() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "env.baseUrl=http://127.0.0.1:2");

        // then - the request as sent, printed under the error, went to the overriding address
        assertThat(result.out()).contains("http://127.0.0.1:2/orders/1");
    }

    @Test
    void run_keepsTheLastValueOfARepeatedParam() {
        // when
        var result = brat("run", ORDERS, "-e", "dev", "-p", "skip=no", "-p", "skip=yes");

        // then
        assertThat(result.exitCode()).isZero();
    }

    // ---------- templates ----------

    @Test
    void run_findsATemplateInADirectoryGivenWithTemplates() {
        // when
        var result = brat("run", FIXTURES + "/templated", "--templates", FIXTURES + "/shared-templates");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).contains("ping");
    }

    @Test
    void run_searchesRepeatedTemplatesOptionsInTheOrderGiven() {
        // when
        var result = brat(
                "run",
                FIXTURES + "/templated",
                "--templates",
                FIXTURES + "/empty-templates",
                "--templates",
                FIXTURES + "/shared-templates");

        // then
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void run_exitsWith2WhenATemplateIsNotFoundNamingWhereItLooked() {
        // when
        var result = brat("run", FIXTURES + "/templated");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("'acme/skipped-ping'", "classpath:brat/templates/");
    }

    @Test
    void run_exitsWith2WhenATemplatesDirectoryIsNotThere() {
        // when
        var result = brat("run", FIXTURES + "/templated", "--templates", FIXTURES + "/shraed");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("shraed", "does not exist");
    }

    @Test
    void help_explainsThatTemplatesNeverReplaceOneBesideTheSuite() {
        // when
        var result = brat("run", "--help");

        // then - whitespace normalised, since picocli wraps the description
        assertThat(result.out().replaceAll("\\s+", " ")).contains("--templates", "never replaces one beside the suite");
    }

    // ---------- logging ----------

    @Test
    void run_logsAtWarnToStderrByDefault() {
        // when
        brat("run", ORDERS, "-e", "dev", "-p", "skip=yes");

        // then
        assertThat(System.getProperty(LEVEL)).isEqualTo("warn");
        assertThat(System.getProperty(LOG_FILE)).isEqualTo("System.err");
        assertThat(System.getProperty(THREAD_NAME)).isEqualTo("false");
    }

    @Test
    void run_logsAtDebugWithVerbose() {
        // when
        brat("run", ORDERS, "-e", "dev", "-p", "skip=yes", "--verbose");

        // then
        assertThat(System.getProperty(LEVEL)).isEqualTo("debug");
    }

    @Test
    void run_leavesALoggingPropertyThatIsAlreadySet() {
        // given - as -D on the java command line would
        System.setProperty(LEVEL, "error");

        // when
        brat("run", ORDERS, "-e", "dev", "-p", "skip=yes", "--verbose");

        // then
        assertThat(System.getProperty(LEVEL)).isEqualTo("error");
        assertThat(System.getProperty(LOG_FILE)).isEqualTo("System.err");
    }

    // ---------- selection ----------

    @Test
    void run_byTagRunsTheSelectedRequestsAndSaysSo() {
        // when
        var result = brat("run", SHOP, "--tag", "smoke");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.err()).isEmpty();
        assertThat(result.out())
                .contains("log in [setup]", "create an order", "selected       2 of 3 requests   tag smoke")
                .doesNotContain("refund an order");
    }

    @Test
    void run_repeatsEverySelectionOption() {
        // when - paths and tags must both hold, each kind matching any of its values
        var result = brat(
                "run",
                SHOP,
                "--select",
                "shop/log in",
                "--select",
                "shop/orders",
                "--tag",
                "smoke",
                "--tag",
                "wip",
                "--exclude-tag",
                "wip",
                "--exclude-tag",
                "owner:nobody");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.out())
                .contains("select shop/log in, shop/orders · tag smoke, wip · not tag wip, owner:nobody")
                .doesNotContain("refund an order");
    }

    @Test
    void run_exitsWith2ForASelectionThatMatchesNothingBeforePrintingAnything() {
        // when
        var path = brat("run", SHOP, "--select", "shop/ordres");
        var tag = brat("run", SHOP, "--tag", "smok");
        var nothingLeft = brat("run", SHOP, "--tag", "smoke", "--exclude-tag", "smoke");

        // then
        assertThat(List.of(path, tag, nothingLeft)).allSatisfy(result -> {
            assertThat(result.exitCode()).isEqualTo(2);
            assertThat(result.out()).isEmpty();
            assertThat(result.err()).startsWith("brat: ");
        });
        assertThat(path.err()).contains("'ordres'", "It holds: log in, orders");
        assertThat(tag.err()).contains("'smok'");
    }

    @Test
    void run_warnsAboutAnExcludedTagNoRequestCarriesAndGoesOn() {
        // when
        var result = brat("run", SHOP, "--exclude-tag", "flakey", "--exclude-tag", "wip");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.err().lines()).containsExactly("brat: warning: no request carries the excluded tag 'flakey'");
        assertThat(result.out()).contains("selected       2 of 3 requests");
    }

    // ---------- --dry-run ----------

    @Test
    void dryRun_listsWhatWouldRunAndRunsNothing() {
        // given - a control that would fail the test if a run asked for one
        Supplier<RunControl> none = () -> {
            throw new AssertionError("a dry run starts no run");
        };

        // when
        var result = brat(none, "run", SHOP, "--tag", "smoke", "--dry-run");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.err()).isEmpty();
        assertThat(result.out().lines())
                .containsExactly(
                        "brat run " + SHOP + " · dry run",
                        "shop",
                        "  RUN    log in [setup]   (skip if 1 isEqualTo 1)",
                        "  orders",
                        "    RUN    create an order    owner:shop, smoke   (skip if 1 isEqualTo 1)",
                        "-----",
                        "selected       2 of 3 requests   tag smoke",
                        "DRY RUN");
    }

    @Test
    void dryRun_withPathsPrintsThePathsAlone() {
        // when
        var result = brat("run", SHOP, "--dry-run=paths");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.out().lines())
                .containsExactly("shop/log in", "shop/orders/create an order", "shop/orders/refund an order");
    }

    @Test
    void dryRun_beforeTheSuiteDoesNotTakeItAsItsValue() {
        // when
        var tree = brat("run", "--dry-run", SHOP);
        var paths = brat("run", "--dry-run=paths", SHOP);

        // then
        assertThat(tree.exitCode()).isZero();
        assertThat(tree.out()).endsWith("DRY RUN" + System.lineSeparator());
        assertThat(paths.exitCode()).isZero();
        assertThat(paths.out()).startsWith("shop/log in");
    }

    @Test
    void dryRun_exitsWith2ForAValueItDoesNotTake() {
        // when
        var result = brat("run", SHOP, "--dry-run=path");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("--dry-run", "paths");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void dryRun_readsNoEnvironmentAndLooksAtNoOptionOfTheRunItself() {
        // when - an environment that is not there, and a scope the reporter would reject
        var named = brat("run", ORDERS, "-e", "nosuch", "--show-response", "some", "-p", "x=${y}", "--dry-run");
        var directory = brat("run", ORDERS, "--env-dir", "nosuch", "--dry-run");

        // then
        assertThat(named.exitCode()).isZero();
        assertThat(named.out()).startsWith("brat run " + Path.of(ORDERS_FILE) + " · dry run");
        assertThat(directory.exitCode()).isZero();
    }

    @Test
    void dryRun_exitsWith2ForASuiteThatDoesNotLoadAndASelectionThatMatchesNothing() {
        // when
        var broken = brat("run", FIXTURES + "/broken.brat.yaml", "--dry-run");
        var unmatched = brat("run", SHOP, "--tag", "smok", "--dry-run=paths");

        // then
        assertThat(List.of(broken, unmatched)).allSatisfy(result -> {
            assertThat(result.exitCode()).isEqualTo(2);
            assertThat(result.out()).isEmpty();
            assertThat(result.err()).startsWith("brat: ");
        });
    }

    @Test
    void dryRun_warnsAboutAnExcludedTagNoRequestCarriesOnStderrOnly() {
        // when
        var result = brat("run", SHOP, "--exclude-tag", "flakey", "--dry-run=paths");

        // then
        assertThat(result.exitCode()).isZero();
        assertThat(result.err()).contains("brat: warning: ", "'flakey'");
        assertThat(result.out().lines()).hasSize(3);
    }

    @Test
    void help_listsTheSelectionOptions() {
        // when
        var result = brat("run", "--help");

        // then
        assertThat(result.out()).contains("--select", "--tag", "--exclude-tag", "--dry-run[=paths]");
    }

    // ---------- plugins ----------

    @Test
    void pluginsDir_letsASuiteUseAFunctionFromAJar() {
        // given - the suite's one request is skipped only if the function answers 'yes'
        var plugins = pluginsDirectory();
        PluginJar.function(plugins.resolve("answer.jar"), "Answer", "pluginAnswer", "yes");

        // when
        var with = brat("run", PLUGIN_SUITE, "--plugins-dir", plugins.toString());
        var without = brat("run", PLUGIN_SUITE);

        // then
        assertThat(with.exitCode()).as(with.out() + with.err()).isZero();
        assertThat(without.exitCode()).isEqualTo(1);
    }

    @Test
    void pluginsDir_exitsWith2WhenTheDirectoryIsNotThere() {
        // when
        var result = brat(
                "run", ORDERS_FILE, "--plugins-dir", temp.resolve("plugnis").toString());

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).startsWith("brat: ").contains("plugnis");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void pluginsDir_exitsWith2NamingTheJarOfAPluginThatDoesNotLoad() {
        // given
        var plugins = pluginsDirectory();
        PluginJar.broken(plugins.resolve("broken.jar"), "com.acme.NotThere");

        // when
        var result = brat("run", ORDERS_FILE, "--plugins-dir", plugins.toString());

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).startsWith("brat: ").contains("com.acme.NotThere", "broken.jar");
        assertThat(result.err().lines()).hasSize(1);
        assertThat(result.out()).isEmpty();
    }

    @Test
    void pluginsDir_isReadByADryRunToo() {
        // given
        var plugins = pluginsDirectory();
        PluginJar.broken(plugins.resolve("broken.jar"), "com.acme.NotThere");

        // when
        var result = brat("run", ORDERS_FILE, "--dry-run", "--plugins-dir", plugins.toString());

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("broken.jar");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void pluginsDir_isRejectedWhenGivenTwice() {
        // when
        var result = brat("run", ORDERS_FILE, "--plugins-dir", "a", "--plugins-dir", "b");

        // then
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("--plugins-dir", "only once");
    }

    // ---------- helpers ----------

    private Path pluginsDirectory() {
        try {
            return Files.createDirectory(temp.resolve("plugins"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Result brat(String... args) {
        return brat(RunControl::create, args);
    }

    /**
     * Runs the command in-process with stdout and stderr captured, the run's controls drawn from
     * {@code controls}.
     */
    private static Result brat(Supplier<RunControl> controls, String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var originalOut = System.out;
        var originalErr = System.err;
        System.setOut(new PrintStream(out, true, UTF_8));
        System.setErr(new PrintStream(err, true, UTF_8));
        try {
            CommandLine.IFactory factory = new CommandLine.IFactory() {
                @Override
                public <K> K create(Class<K> type) throws Exception {
                    return type == RunCommand.class
                            ? type.cast(new RunCommand(controls))
                            : CommandLine.defaultFactory().create(type);
                }
            };
            var commandLine = new CommandLine(new BratCli(), factory);
            commandLine.setOut(new PrintWriter(System.out, true));
            commandLine.setErr(new PrintWriter(System.err, true));
            var exitCode = commandLine.execute(args);
            System.out.flush();
            System.err.flush();
            return new Result(exitCode, out.toString(UTF_8), err.toString(UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    private record Result(int exitCode, String out, String err) {}
}
