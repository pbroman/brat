/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;

class ExpandCommandTest {

    private static final String FIXTURES = "src/test/resources/cli";
    private static final String TEMPLATED = FIXTURES + "/templated";
    private static final String SHARED = FIXTURES + "/shared-templates";

    private static final String LEVEL = "org.slf4j.simpleLogger.defaultLogLevel";
    private static final String LOG_FILE = "org.slf4j.simpleLogger.logFile";
    private static final String THREAD_NAME = "org.slf4j.simpleLogger.showThreadName";
    private static final List<String> LOGGING = List.of(LEVEL, LOG_FILE, THREAD_NAME);

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();
    private CommandLine underTest;

    @BeforeEach
    @AfterEach
    void clearLoggingProperties() {
        LOGGING.forEach(System::clearProperty);
    }

    @BeforeEach
    void setUp() {
        underTest = new CommandLine(new BratCli());
        underTest.setOut(new PrintWriter(out));
        underTest.setErr(new PrintWriter(err));
    }

    @Test
    void call_printsTheExpandedSuiteAndExitsWith0() {
        // when
        var exitCode = underTest.execute("expand", TEMPLATED, "--templates", SHARED);

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString())
                .startsWith("# file:")
                .contains("templated.brat.yaml, expanded:", "  - name: ping\n", "skipped-ping.brat-template.yaml")
                .doesNotContain("template: acme/skipped-ping");
        assertThat(err.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2NamingWhereItLookedWhenATemplateIsNotFound() {
        // when
        var exitCode = underTest.execute("expand", TEMPLATED);

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("'acme/skipped-ping'", "classpath:brat/templates/");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2NamingTheJarOfAPluginThatDoesNotLoad(@TempDir Path temp) {
        // given
        PluginJar.broken(temp.resolve("broken.jar"), "com.acme.NotThere");

        // when
        var exitCode = underTest.execute("expand", TEMPLATED, "--templates", SHARED, "--plugins-dir", temp.toString());

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("com.acme.NotThere", "broken.jar");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2WhenTheSuiteIsNotThere() {
        // when
        var exitCode = underTest.execute("expand", FIXTURES + "/nothing-here.brat.yaml");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("nothing-here.brat.yaml");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2WhenATemplatesDirectoryIsNotThere() {
        // when
        var exitCode = underTest.execute("expand", TEMPLATED, "--templates", FIXTURES + "/shraed");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("shraed", "does not exist");
    }

    @Test
    void call_exitsWith2WithoutASuite() {
        // when
        var exitCode = underTest.execute("expand");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_takesNoEnvironment() {
        // when
        var exitCode = underTest.execute("expand", TEMPLATED, "-e", "dev");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_logsAtWarnToStderr() {
        // when
        underTest.execute("expand", TEMPLATED, "--templates", SHARED);

        // then
        assertThat(System.getProperty(LEVEL)).isEqualTo("warn");
        assertThat(System.getProperty(LOG_FILE)).isEqualTo("System.err");
        assertThat(System.getProperty(THREAD_NAME)).isEqualTo("false");
    }

    @Test
    void call_leavesALoggingPropertyThatIsAlreadySet() {
        // given - as -D on the java command line would
        System.setProperty(LEVEL, "error");

        // when
        underTest.execute("expand", TEMPLATED, "--templates", SHARED);

        // then
        assertThat(System.getProperty(LEVEL)).isEqualTo("error");
    }

    @Test
    void call_printsItsUsageToStdoutForHelp() {
        // when
        var exitCode = underTest.execute("expand", "--help");

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString()).contains("Usage: brat expand", "--templates", "brat expand orders.brat.yaml >");
    }

    @Test
    void call_isListedInTheUsageOfBrat() {
        // when
        underTest.execute("--help");

        // then
        assertThat(out.toString()).contains("expand", "Prints a suite with its templates, cases and defaults applied");
    }
}
