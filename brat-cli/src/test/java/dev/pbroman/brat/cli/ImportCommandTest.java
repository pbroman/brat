/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.runner.Brat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;

class ImportCommandTest {

    /** Two servers, client credentials, a tagged operation and one constant without an example. */
    private static final String SPEC = """
            openapi: 3.0.3
            info:
              title: Orders API
            servers:
              - url: http://localhost:8080
                description: local
              - url: https://orders.staging.example.com
                description: staging
            security:
              - clientCredentials: [orders.read]
            components:
              securitySchemes:
                clientCredentials:
                  type: oauth2
                  flows:
                    clientCredentials:
                      tokenUrl: https://login.example.com/oauth/token
                      scopes: {}
            paths:
              /orders/{orderId}:
                get:
                  tags: [orders]
                  summary: read an order
                  responses:
                    "200": { description: the order }
                post:
                  tags: [orders]
                  summary: replace an order
                  requestBody:
                    content:
                      application/json:
                        example: {"item": "book"}
                  responses:
                    "200": { description: replaced }
            """;

    /** One server, no security, every value given: nothing to fill in. */
    private static final String COMPLETE_SPEC = """
            openapi: 3.1.0
            info:
              title: Health
            servers:
              - url: http://localhost:8080
                description: local
            paths:
              /health:
                get:
                  summary: health check
                  responses:
                    "200": { description: up }
            """;

    private static final Brat BRAT = Brat.builder().build();

    @TempDir
    private Path temp;

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();
    private CommandLine underTest;

    @BeforeEach
    void setUp() throws IOException {
        underTest = new CommandLine(new ImportCommand(temp));
        underTest.setOut(new PrintWriter(out));
        underTest.setErr(new PrintWriter(err));
        Files.writeString(temp.resolve("orders-openapi.yaml"), SPEC, StandardCharsets.UTF_8);
        Files.writeString(temp.resolve("health.yaml"), COMPLETE_SPEC, StandardCharsets.UTF_8);
    }

    @Test
    void call_writesTheScaffoldAndPrintsWhatItWroteAndWhatToDoNext() {
        // when
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "orders-api");

        // then
        assertThat(exitCode).isZero();
        assertThat(err.toString()).isEmpty();
        assertThat(out.toString().lines().toList())
                .containsExactly(
                        "brat import orders-openapi.yaml → orders-api",
                        "  wrote orders-api/orders-api.brat.yaml   (2 requests in 1 sub-suite, 1 setup request)",
                        "  wrote orders-api/local/env.yaml",
                        "  wrote orders-api/staging/env.yaml",
                        "next: fill in orders-api.brat.yaml, local/env.yaml, set BRAT_SECRET_CLIENT_SECRET,"
                                + " order and connect the requests, then",
                        "  brat run orders-api -e local",
                        "tip: with --response-schemas, the suite also checks response bodies against the spec");
        assertThat(temp.resolve("orders-api/orders-api.brat.yaml")).isRegularFile();
        assertThat(temp.resolve("orders-api/staging/env.yaml")).isRegularFile();
    }

    @Test
    void call_printsWhatTheWalkthroughShowsForItsSpec() throws IOException {
        // given
        var root = System.getProperty("brat.repository.root");
        assertThat(root)
                .as("the system property brat.repository.root, set by surefire")
                .isNotBlank();
        Files.copy(
                Path.of(root, "brat-openapi/src/test/resources/openapi/orders-openapi.yaml"),
                temp.resolve("walkthrough.yaml"));

        // when
        var exitCode = underTest.execute("walkthrough.yaml", "--out", "orders-api");

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString().lines().toList())
                .containsExactly(
                        "brat import walkthrough.yaml → orders-api",
                        "  wrote orders-api/orders-api.brat.yaml   (9 requests in 2 sub-suites," + " 1 setup request)",
                        "  wrote orders-api/bodies/import-orders.json",
                        "  wrote orders-api/local/env.yaml",
                        "  wrote orders-api/staging-server-reset-nightly/env.yaml",
                        "next: fill in orders-api.brat.yaml, local/env.yaml, set BRAT_SECRET_CLIENT_SECRET,"
                                + " BRAT_SECRET_API_KEY, order and connect the requests, then",
                        "  brat run orders-api -e local",
                        "tip: with --response-schemas, the suite also checks response bodies against the spec");
    }

    /** A spec whose one operation documents the schema of its response. */
    private static String userSpec(int port) {
        return """
                openapi: 3.0.3
                info: { title: Users }
                servers: [{ url: "http://localhost:%d", description: local }]
                paths:
                  /user:
                    get:
                      summary: read a user
                      responses:
                        "200":
                          description: the user
                          content:
                            application/json:
                              schema: { $ref: "#/components/schemas/User" }
                components:
                  schemas:
                    User:
                      type: object
                      required: [id]
                      properties:
                        id: { type: string }
                        email: { type: string, nullable: true }
                """.formatted(port);
    }

    @Test
    void call_withResponseSchemasWritesASuiteThatChecksTheBody() throws IOException {
        // given
        var body = new AtomicReference<>("{\"id\": \"u-1\", \"email\": null}");
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/user", exchange -> {
            var bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            Files.writeString(
                    temp.resolve("users.yaml"), userSpec(server.getAddress().getPort()), StandardCharsets.UTF_8);

            // when
            var imported = underTest.execute("users.yaml", "--response-schemas");
            var launch =
                    Launch.of(temp.resolve("users/users.brat.yaml").toString()).withEnvironment("local");
            var matching = BRAT.run(launch);
            body.set("{\"id\": 5}");
            var differing = BRAT.run(launch);

            // then
            assertThat(imported).isZero();
            assertThat(out.toString().lines().toList())
                    .containsExactly(
                            "brat import users.yaml → users",
                            "  wrote users/users.brat.yaml   (1 request)",
                            "  wrote users/schemas/user.json",
                            "  wrote users/local/env.yaml",
                            "next: brat run users -e local");
            assertThat(matching.failed()).isFalse();
            assertThat(differing.failed()).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void call_writesIntoTheDirectoryTheImportSuggestsWithoutOut() {
        // when
        var exitCode = underTest.execute("orders-openapi.yaml");

        // then
        assertThat(exitCode).isZero();
        assertThat(temp.resolve("orders-api/orders-api.brat.yaml")).isRegularFile();
        assertThat(out.toString()).startsWith("brat import orders-openapi.yaml → orders-api\n");
    }

    @Test
    void call_printsOnlyTheRunLineWhenThereIsNothingToFillIn() {
        // when
        var exitCode = underTest.execute("health.yaml", "--out", "health");

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString().lines().toList())
                .containsExactly(
                        "brat import health.yaml → health",
                        "  wrote health/health.brat.yaml   (1 request)",
                        "  wrote health/local/env.yaml",
                        "next: brat run health -e local",
                        "tip: with --response-schemas, the suite also checks response bodies against the spec");
    }

    @Test
    void call_printsTheBodyFilesAndHonoursBodyFileLines() {
        // when
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "orders-api", "--body-file-lines", "0");

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString()).contains("  wrote orders-api/bodies/replace-an-order.json\n");
        assertThat(temp.resolve("orders-api/bodies/replace-an-order.json")).isRegularFile();
    }

    @Test
    void call_exitsWith2ForANegativeBodyFileLines() {
        // when
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "orders-api", "--body-file-lines", "-1");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("-1");
        assertThat(out.toString()).isEmpty();
        assertThat(temp.resolve("orders-api")).doesNotExist();
    }

    @Test
    void call_exitsWith2WithoutASpec() {
        // when
        var exitCode = underTest.execute();

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2NamingASpecThatCannotBeRead() {
        // when
        var exitCode = underTest.execute("missing.yaml");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("missing.yaml");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2SayingASpecIsNotUtf8() throws IOException {
        // given
        Files.writeString(
                temp.resolve("latin1.yaml"),
                SPEC.replace("Orders API", "Bestellungen für Müller"),
                StandardCharsets.ISO_8859_1);

        // when
        var exitCode = underTest.execute("latin1.yaml", "--out", "latin1");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("latin1.yaml", "UTF-8");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_exitsWith2ForASpecTheImportRefuses() throws IOException {
        // given
        Files.writeString(temp.resolve("swagger.yaml"), "swagger: \"2.0\"\n");

        // when
        var exitCode = underTest.execute("swagger.yaml", "--out", "swagger");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("Swagger 2");
        assertThat(out.toString()).isEmpty();
        assertThat(temp.resolve("swagger")).doesNotExist();
    }

    @Test
    void call_exitsWith2ForADirectoryThatHoldsFilesAndLeavesThemAlone() throws IOException {
        // given
        var existing = Files.createDirectories(temp.resolve("orders-api"));
        Files.writeString(existing.resolve("mine.brat.yaml"), "name: mine\n");

        // when
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "orders-api");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: ").contains("mine.brat.yaml");
        assertThat(out.toString()).isEmpty();
        assertThat(Files.readString(existing.resolve("mine.brat.yaml"))).isEqualTo("name: mine\n");
        try (var files = Files.list(existing)) {
            assertThat(files.toList()).hasSize(1);
        }
    }

    @Test
    void call_printsItsUsageToStdoutForHelp() {
        // when
        var exitCode = underTest.execute("--help");

        // then
        assertThat(exitCode).isZero();
        assertThat(out.toString()).contains("Usage: import", "--out", "--body-file-lines");
    }

    @Test
    void call_isListedInTheUsageOfBrat() {
        // given
        var brat = new CommandLine(new BratCli());
        var bratOut = new StringWriter();
        brat.setOut(new PrintWriter(bratOut));

        // when
        brat.execute("--help");

        // then
        assertThat(bratOut.toString()).contains("import", "Imports an OpenAPI 3 spec", "brat import");
    }

    @Test
    void call_printsTheStackTraceOfAnErrorWithVerbose() throws IOException {
        // given - a spec over the YAML engine's reach: broken, so the parser's own failure is the cause
        Files.writeString(temp.resolve("broken.yaml"), "openapi: 3.0.3\npaths: [unclosed\n", StandardCharsets.UTF_8);

        // when
        var exitCode = underTest.execute("broken.yaml", "--verbose");

        // then - the line first, then the trace with its cause
        assertThat(exitCode).isEqualTo(2);
        var lines = err.toString().lines().toList();
        assertThat(lines.getFirst()).startsWith("brat: The OpenAPI document is not valid YAML");
        assertThat(err.toString())
                .contains("BratException")
                .contains("Caused by:")
                .contains("\tat ");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_printsOnlyTheLineWithoutVerbose() throws IOException {
        // given
        Files.writeString(temp.resolve("broken.yaml"), "openapi: 3.0.3\npaths: [unclosed\n", StandardCharsets.UTF_8);

        // when
        var exitCode = underTest.execute("broken.yaml");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString().lines().toList()).hasSize(1);
    }

    @Test
    void call_exitsWith2NamingTheTypeOfAnyOtherFailure() {
        // when - a NUL in a path is no BratException but the JDK's own InvalidPathException
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "bad\u0000name");

        // then
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith("brat: InvalidPathException: ");
        assertThat(err.toString().lines().toList()).hasSize(1);
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void call_printsTheSameWithVerboseWhenTheImportSucceeds() {
        // when
        var exitCode = underTest.execute("orders-openapi.yaml", "--out", "orders-api", "--verbose");

        // then
        assertThat(exitCode).isZero();
        assertThat(err.toString()).isEmpty();
        assertThat(out.toString()).startsWith("brat import orders-openapi.yaml → orders-api");
    }
}
