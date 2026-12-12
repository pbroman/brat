/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.launch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.loader.TemplateDocument;
import dev.pbroman.brat.core.loader.TemplateSource;
import dev.pbroman.brat.core.util.Require;
import dev.pbroman.brat.core.util.ResourceReader;

import static dev.pbroman.brat.core.util.Constants.*;

/**
 * The templates a suite can use when it is launched: searched by name in three places, in this order, the
 * first that holds the name winning.
 * <ol>
 *     <li><strong>{@value #TEMPLATES_DIRECTORY}/ beside the suite</strong>, in the suite's own medium: for
 *         {@code file:/work/api/users.brat.yaml}, {@code file:/work/api/templates/}; for
 *         {@code classpath:suites/users.brat.yaml}, {@code classpath:suites/templates/}. Left out for a
 *         suite with no location.</li>
 *     <li><strong>The locations given at launch</strong>, in their order.</li>
 *     <li><strong>The classpath under {@value #CLASSPATH_TEMPLATES}</strong>, where a jar of shared
 *         templates puts them.</li>
 * </ol>
 * So a launch location adds templates and never replaces one beside the suite, and replaces one on the
 * classpath. A name {@code acme/problem-json} is {@code acme/problem-json.brat-template.yaml}, or
 * {@code .yml}, in a place. Lookup only ever asks for a named file and never lists a directory, which
 * is what lets a place be on the classpath.
 * <p>
 * The search path a run uses is the one {@link LaunchReader} builds from its {@link Launch}. Anything that
 * must resolve a name exactly as a run would builds one from the same three inputs.
 */
public final class TemplateSearchPath implements TemplateSource {

    /** The directory beside a suite that holds its templates. */
    public static final String TEMPLATES_DIRECTORY = "templates";

    /** Where on the classpath templates are found, after every other place. */
    public static final String CLASSPATH_TEMPLATES = "brat/templates/";

    private static final String KIND = "templates";

    private final List<String> places;
    private final ClassLoader classLoader;

    /**
     * Constructs the search path of a suite at {@code suiteLocation}, launched with {@code locations}.
     * <p>
     * Each of {@code locations} is a directory, given as a launch gives one: {@code classpath:…}, or a
     * filesystem path with or without {@code file:}, relative to the working directory unless absolute. A
     * filesystem directory is checked here, so a mistyped location fails at launch rather than as a template
     * not found; one on the classpath cannot be checked and is not.
     *
     * @param suiteLocation the suite file's location, carrying its {@code file:} or {@code classpath:}
     *        prefix, as {@link LaunchReader} resolves it; or {@code null} for a suite with no location, whose
     *        search path has no place beside it
     * @param locations the template directories given at launch, in the order they are searched; must not
     *        be {@code null} or hold a {@code null} or blank entry. Copied
     * @param classLoader the class loader classpath places are looked up with, the suite's own among them;
     *        must not be {@code null}
     * @throws BratException if {@code suiteLocation} carries neither prefix; if {@code locations} is
     *         {@code null} or holds a {@code null} or blank entry; if one of them names no valid path, or a
     *         filesystem directory that does not exist or is not a directory, naming it as given and as
     *         resolved; or if {@code classLoader} is {@code null}
     */
    public TemplateSearchPath(String suiteLocation, List<String> locations, ClassLoader classLoader) {
        Require.nonNull(locations, "The template locations must not be null");
        Require.nonNull(classLoader, "The class loader templates are found with must not be null");
        var places = new ArrayList<String>();
        if (suiteLocation != null) {
            if (!suiteLocation.startsWith(FILE_PREFIX) && !suiteLocation.startsWith(CLASSPATH_PREFIX)) {
                throw new BratException("The suite location '" + suiteLocation + "' carries no file: or classpath: "
                        + "prefix, so the templates beside it cannot be found");
            }
            places.add(ResourceReader.resolve(TEMPLATES_DIRECTORY + "/", suiteLocation));
        }
        for (var location : locations) {
            Require.nonBlank(location, "A template location must not be blank");
            places.add(directoryOf(location));
        }
        places.add(CLASSPATH_PREFIX + CLASSPATH_TEMPLATES);
        this.places = Collections.unmodifiableList(places);
        this.classLoader = classLoader;
    }

    /**
     * Finds {@code name} in the first place holding it.
     * <p>
     * In each place in order, {@code <place><name>.brat-template.yaml} and {@code .brat-template.yml} are
     * looked for — a classpath place with the constructor's class loader, an entry that is a directory not
     * counting. The first place holding one of the two gives the template: its content read as UTF-8, its
     * origin that file's location, {@code file:}- or {@code classpath:}-prefixed as the place is.
     *
     * @param name the template's name, as {@link TemplateSource} defines one
     * @return the template, or empty if no place holds it
     * @throws BratException if the first place holding the name holds both files, naming both and saying to
     *         remove one; or if the file found cannot be read, naming it
     */
    @Override
    public Optional<TemplateDocument> find(String name) {
        for (String place : places) {
            var origins = new ArrayList<String>();
            for (String extension : TEMPLATE_EXTENSIONS) {
                var origin = place + name + extension;
                if (ResourceReader.exists(origin, classLoader)) {
                    origins.add(origin);
                }
            }
            if (origins.size() > 1) {
                throw new BratException(String.format(
                        "Multiple templates with the same name found: '%s', remove one",
                        String.join("' and '", origins)));
            }
            if (!origins.isEmpty()) {
                var origin = origins.getFirst();
                var template = ResourceReader.readFileToString(origin, classLoader);
                return Optional.of(new TemplateDocument(template, origin));
            }
        }
        return Optional.empty();
    }

    /**
     * The places searched, in order, each ending in {@code /}: the directory beside the suite, when there
     * is a suite location; each launch location, resolved — {@code file:} and absolute, or
     * {@code classpath:} as given; then {@code classpath:brat/templates/}.
     *
     * @return the places; never {@code null}, unmodifiable
     */
    @Override
    public List<String> searched() {
        return places;
    }

    /**
     * A launch location as a place: prefixed, ending in {@code /}.
     *
     * @param given the location as given at launch
     * @return the place
     * @throws BratException as the constructor says for a location
     */
    private static String directoryOf(String given) {
        if (given.startsWith(CLASSPATH_PREFIX)) {
            return given.endsWith("/") ? given : given + "/";
        }
        var path = LaunchLocations.directory(given);
        LaunchUtils.checkDirectory(path, given, KIND);
        return FILE_PREFIX + path + "/";
    }
}
