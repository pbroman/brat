/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.launch;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Require;

/**
 * What a run is launched with: a suite, optionally an environment, launch parameters, and directories of
 * templates.
 * <p>
 * Everything is held as given — a path relative to the working directory, an absolute one, either
 * behind {@code file:}, or a {@code classpath:} location for the suite — and only resolved when the
 * launch is read. The suite is a file, or a directory holding one. The environment is named one of two
 * ways, never both: as a <strong>name</strong>, meaning the directory of that name beside the suite, or
 * as a <strong>directory</strong> anywhere. Built with {@link #of(String)} and the {@code with…}
 * methods, each returning a new launch:
 *
 * <pre>{@code
 * var launch = Launch.of("orders-api")              // the one suite in orders-api/
 *         .withEnvironment("dev")                   // orders-api/dev/
 *         .withParams(Map.of("timeout", "20000"))
 *         .withTemplates(List.of("../shared-templates"));
 * }</pre>
 *
 * @param suite the suite file, or a directory holding exactly one, as given; never {@code null} or
 *        blank
 * @param environmentDirectory the environment directory, as given, or {@code null}; never blank, and
 *        never set together with {@code environment}
 * @param environment the name of the environment directory beside the suite, or {@code null}; never
 *        blank, never a path, and never set together with {@code environmentDirectory}. With neither, a
 *        suite runs with an empty {@code env} and environment-variable secrets only
 * @param params the launch parameters, read as {@code ${params.x}} or, prefixed with a namespace, as
 *        overrides; never {@code null}, unmodifiable, holding no {@code null} key or value
 * @param templates directories of templates, as given, searched in this order after {@code templates/}
 *        beside the suite and before the classpath ({@link TemplateSearchPath}); never {@code null},
 *        unmodifiable, holding no {@code null} or blank entry. Empty for a launch naming none
 */
public record Launch(
        String suite,
        String environmentDirectory,
        String environment,
        Map<String, String> params,
        List<String> templates) {

    /**
     * Validates and copies the arguments.
     *
     * @param suite the suite file or directory, as given
     * @param environmentDirectory the environment directory, as given, or {@code null}
     * @param environment the environment's name, or {@code null}
     * @param params the launch parameters
     * @param templates the template directories, as given
     * @throws BratException if {@code suite} is {@code null} or blank; if {@code environmentDirectory}
     *         is blank; if {@code environment} is blank, holds a {@code /} or {@code \}, or is
     *         {@code .} or {@code ..} — a name, not a path, the message pointing at
     *         {@code environmentDirectory} for a path; if {@code environment} is {@code templates}, saying
     *         that the directory of that name beside a suite holds its templates; if both
     *         {@code environmentDirectory} and {@code environment} are set, naming both; if {@code params}
     *         is {@code null} or holds a {@code null} key or value; or if {@code templates} is {@code null}
     *         or holds a {@code null} or blank entry
     */
    public Launch {
        Require.nonBlank(suite, "The suite to launch must not be blank");
        if (environmentDirectory != null) {
            Require.nonBlank(environmentDirectory, "The environment directory must not be blank");
        }
        if (environment != null) {
            Require.nonBlank(environment, "The environment name must not be blank");
            if (environment.contains("/")
                    || environment.contains("\\")
                    || ".".equals(environment)
                    || "..".equals(environment)) {
                throw new BratException("The environment '" + environment + "' is a path, not a name: an environment "
                        + "name means the directory of that name beside the suite. Name any other directory as "
                        + "the environment directory instead");
            }
            if (TemplateSearchPath.TEMPLATES_DIRECTORY.equals(environment)) {
                throw new BratException("'" + environment + "' cannot be an environment's name: the directory of "
                        + "that name beside a suite holds its templates. Rename the environment directory");
            }
        }
        if (environmentDirectory != null && environment != null) {
            throw new BratException("A launch names an environment or an environment directory, not both: '"
                    + environment + "' and '" + environmentDirectory + "'");
        }
        Require.nonNull(params, "The launch params must not be null");
        for (var entry : params.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new BratException(
                        "Launch params must not hold a null key or value, but '" + entry.getKey() + "' does");
            }
        }
        params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
        Require.nonNull(templates, "The template locations must not be null");
        for (var location : templates) {
            Require.nonBlank(location, "A template location must not be blank");
        }
        templates = List.copyOf(templates);
    }

    /**
     * A launch of {@code suite}, with no environment, no parameters and no template directories.
     *
     * @param suite the suite file, or a directory holding exactly one, as given; must not be
     *        {@code null} or blank
     * @return the launch
     * @throws BratException if {@code suite} is {@code null} or blank
     */
    public static Launch of(String suite) {
        return new Launch(suite, null, null, Map.of(), List.of());
    }

    /**
     * A copy of this launch reading {@code directory} as its environment, in place of any environment it
     * named before.
     *
     * @param directory the environment directory, as given; must not be {@code null} or blank
     * @return a new launch, identical but for its environment
     * @throws BratException if {@code directory} is {@code null} or blank
     */
    public Launch withEnvironmentDirectory(String directory) {
        Require.nonBlank(directory, "The environment directory must not be blank");
        return new Launch(suite, directory, null, params, templates);
    }

    /**
     * A copy of this launch reading the directory named {@code name} beside the suite as its environment,
     * in place of any environment it named before.
     *
     * @param name the environment's name, such as {@code dev}; must not be {@code null} or blank, and must
     *        be a name rather than a path
     * @return a new launch, identical but for its environment
     * @throws BratException if {@code name} is {@code null} or blank, or is a path, as the constructor
     *         says
     */
    public Launch withEnvironment(String name) {
        Require.nonBlank(name, "The environment name must not be blank");
        return new Launch(suite, null, name, params, templates);
    }

    /**
     * A copy of this launch carrying {@code newParams} instead of its current parameters.
     *
     * @param newParams the launch parameters; must not be {@code null} or hold a {@code null} key or
     *        value. Copied
     * @return a new launch, identical but for its parameters
     * @throws BratException if {@code newParams} is {@code null} or holds a {@code null} key or value
     */
    public Launch withParams(Map<String, String> newParams) {
        return new Launch(suite, environmentDirectory, environment, newParams, templates);
    }

    /**
     * A copy of this launch searching {@code locations} for templates, in place of any it named before.
     *
     * @param locations the template directories, as given, in the order they are searched; must not be
     *        {@code null} or hold a {@code null} or blank entry. Copied
     * @return a new launch, identical but for its template directories
     * @throws BratException if {@code locations} is {@code null} or holds a {@code null} or blank entry
     */
    public Launch withTemplates(List<String> locations) {
        return new Launch(suite, environmentDirectory, environment, params, locations);
    }
}
