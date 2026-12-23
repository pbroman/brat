/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.junit;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.runner.RunPlanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static dev.pbroman.brat.core.util.Constants.TAG_PATTERN;
import static dev.pbroman.brat.core.util.Constants.TAG_RULE;

/**
 * Which requests of a suite its tests run: the test's own choice, narrowed by {@value #EXCLUDE_TAGS}.
 *
 * @param plan what to run, or {@code null} when the configuration leaves nothing
 * @param skipReason why there is nothing to run, or {@code null} when there is
 */
record Selection(RunPlan plan, String skipReason) {

    /** The configuration key excluding tags from every suite: {@code brat.excludeTags=flaky,wip}. */
    static final String EXCLUDE_TAGS = "brat.excludeTags";

    private static final Logger LOG = LoggerFactory.getLogger(Selection.class);
    private static final String SEPARATOR = ",";
    private static final Pattern TAG = Pattern.compile(TAG_PATTERN);

    /**
     * Resolves what to run: {@code own}, narrowed by the tags {@value #EXCLUDE_TAGS} excludes.
     * <p>
     * <strong>The test's own choice</strong> must select something: it fails as {@link RunPlanner#plan} does. A
     * tag it excludes that no request carries is logged at WARN, by name, and changes nothing.
     * <p>
     * <strong>The configuration</strong> is read from {@code system} if it sets {@value #EXCLUDE_TAGS}, even to
     * nothing, and from {@code file} otherwise: tags separated by commas, blanks around them and empty
     * entries ignored. It covers every suite, so a tag there only takes requests away, and
     * fails no suite, whether or not a request carries it:
     * <ul>
     *   <li>its tags are excluded as well as the test's own;</li>
     *   <li>when no main request of the suite carries one of them, the plan is the test's own;</li>
     *   <li>when it leaves none of the main requests the test selects, there is no plan, and the reason names
     *       the key, its tags and where they are configured.</li>
     * </ul>
     *
     * @param own the test's own choice; never {@code null}
     * @param suite the loaded suite; never {@code null}
     * @param system the system properties; never {@code null}
     * @param file the content of {@code junit-platform.properties}, empty without one; never {@code null}
     * @return the plan, or the reason there is none
     * @throws BratException if {@code own} selects nothing, or names a tag no request carries; or if the
     *         configuration names something that cannot be a tag, quoting it and naming where it is
     */
    static Selection resolve(Selector own, Suite suite, Properties system, Properties file) {
        var plan = RunPlanner.plan(own, suite);
        for (var tag : plan.unmatchedExcludedTags()) {
            LOG.warn("No request of '{}' carries the excluded tag '{}'", suite.name(), tag);
        }
        var excluded = Excluded.configured(system, file);
        return excluded.tags().isEmpty() ? new Selection(plan, null) : narrowed(plan, excluded);
    }

    /**
     * Narrows the test's own plan by the configured tags.
     *
     * @param own the plan of the test's own choice
     * @param excluded the configured tags; at least one
     * @return the narrower plan, or the reason there is none
     */
    private static Selection narrowed(RunPlan own, Excluded excluded) {
        if (own.requests().stream().noneMatch(request -> isMain(request) && excluded.matches(request))) {
            return new Selection(own, null);
        }
        if (own.selectedRequests().stream().allMatch(request -> !isMain(request) || excluded.matches(request))) {
            return new Selection(
                    null,
                    EXCLUDE_TAGS + " (" + excluded.where() + ") excludes every request that would run: "
                            + String.join(", ", excluded.tags()));
        }
        var selector = own.selector().excludingTags(excluded.tags().toArray(String[]::new));
        return new Selection(RunPlanner.plan(selector, own.suite()), null);
    }

    /** Whether tags select {@code request}: a setup or teardown request runs with its suite instead. */
    private static boolean isMain(PlannedRequest request) {
        return request.phase() == Phase.MAIN;
    }

    /**
     * The tags {@value #EXCLUDE_TAGS} names.
     *
     * @param tags the tags, in the order written
     * @param where what configures them, for messages
     */
    private record Excluded(Set<String> tags, String where) {

        /** The tags configured in {@code system} if it sets the key, else in {@code file}; possibly none. */
        static Excluded configured(Properties system, Properties file) {
            return system.getProperty(EXCLUDE_TAGS) != null
                    ? read(system, Output.SYSTEM_PROPERTY)
                    : read(file, Output.PROPERTIES_FILE);
        }

        /** Whether {@code request} carries one of these tags. */
        boolean matches(PlannedRequest request) {
            return !Collections.disjoint(request.tags(), tags);
        }

        private static Excluded read(Properties properties, String where) {
            var tags = new LinkedHashSet<String>();
            for (var entry : properties.getProperty(EXCLUDE_TAGS, "").split(SEPARATOR)) {
                var tag = entry.strip();
                if (tag.isEmpty()) {
                    continue;
                }
                if (!TAG.matcher(tag).matches()) {
                    throw new BratException(
                            "'" + tag + "' in " + EXCLUDE_TAGS + ", " + where + ", is not a tag: use " + TAG_RULE);
                }
                tags.add(tag);
            }
            return new Excluded(Collections.unmodifiableSet(tags), where);
        }
    }
}
