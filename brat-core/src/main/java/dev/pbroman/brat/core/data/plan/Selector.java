/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import dev.pbroman.brat.core.rendering.ReportMarkers;

/**
 * Which part of a suite a run executes: by path, by tag, or both, minus excluded tags. An immutable value,
 * built from {@link #ALL} one step at a time. Planning it against a suite gives the {@link RunPlan} a run
 * executes.
 * <p>
 * Within one kind the entries are a union — two paths select what either selects, two tags what carries
 * either. Across kinds they intersect, and an excluded tag wins over everything: a main request is selected
 * when it matches some path (or no path is given), carries some tag (or no tag is given), and carries no
 * excluded tag. Setup and teardown requests come along with the main requests they surround; those of a suite
 * with no main request are selected as main requests are.
 */
public final class Selector {

    /** Selects every request of a suite: no paths, no tags, nothing excluded. */
    public static final Selector ALL = new Selector(Set.of(), Set.of(), Set.of());

    private final Set<String> paths;
    private final Set<String> tags;
    private final Set<String> excludedTags;

    private Selector(Set<String> paths, Set<String> tags, Set<String> excludedTags) {
        this.paths = paths;
        this.tags = tags;
        this.excludedTags = excludedTags;
    }

    /**
     * This selector, also selecting by {@code paths}: each a path as a report prints it, with or
     * without the root suite's name before it. A path naming a request selects it; one naming a suite selects what is
     * beneath it. How a path is matched is part of planning, which the {@link RunPlan} records.
     *
     * @param paths the paths to add, as written; must not be {@code null} nor hold {@code null}. A path
     *        already held is not added twice
     * @return a selector holding this one's paths, then the new ones; this one is unchanged
     */
    public Selector selecting(String... paths) {
        return new Selector(adding(this.paths, paths), tags, excludedTags);
    }

    /**
     * This selector, also selecting by {@code tags}: a main request carrying any of them, as its own tag or
     * an enclosing suite's, and the setup and teardown of a suite with no main request carrying any of them.
     *
     * @param tags the tags to add, as written; must not be {@code null} nor hold {@code null}. A tag already
     *        held is not added twice
     * @return a selector holding this one's tags, then the new ones; this one is unchanged
     */
    public Selector tagged(String... tags) {
        return new Selector(paths, adding(this.tags, tags), excludedTags);
    }

    /**
     * This selector, also excluding {@code tags}: a main request carrying any of them is not selected,
     * whatever else selects it, and neither are the setup and teardown of a suite with no main request
     * carrying any of them.
     *
     * @param tags the tags to add, as written; must not be {@code null} nor hold {@code null}. A tag already
     *        held is not added twice
     * @return a selector holding this one's excluded tags, then the new ones; this one is unchanged
     */
    public Selector excludingTags(String... tags) {
        return new Selector(paths, this.tags, adding(excludedTags, tags));
    }

    private static Set<String> adding(Set<String> held, String... added) {
        var result = new LinkedHashSet<>(held);
        result.addAll(List.of(added));
        return Collections.unmodifiableSet(result);
    }

    /**
     * Whether this selector selects every request of any suite: it holds no path, no tag and no excluded
     * tag. True of {@link #ALL}, and of any selector built from it with nothing added.
     *
     * @return whether it selects everything
     */
    public boolean selectsAll() {
        return paths.isEmpty() && tags.isEmpty() && excludedTags.isEmpty();
    }

    /**
     * The paths it selects by.
     *
     * @return the paths, in the order they were added; never {@code null}, unmodifiable
     */
    public Set<String> paths() {
        return paths;
    }

    /**
     * The tags it selects by.
     *
     * @return the tags, in the order they were added; never {@code null}, unmodifiable
     */
    public Set<String> tags() {
        return tags;
    }

    /**
     * The tags it excludes.
     *
     * @return the excluded tags, in the order they were added; never {@code null}, unmodifiable
     */
    public Set<String> excludedTags() {
        return excludedTags;
    }

    /**
     * A short, human-readable description of this selector, such as {@code tag smoke · not tag flaky}.
     * The console summary prints it after the count of selected requests.
     * <p>
     * A selector that {@link #selectsAll()} is described as {@code all}. Any other is described by up to
     * three parts, separated by {@link ReportMarkers#PART_SEPARATOR}, and a part is left out when its kind
     * is empty:
     * <ol>
     *   <li>{@code select} and the paths;</li>
     *   <li>{@code tag} and the tags;</li>
     *   <li>{@code not tag} and the excluded tags.</li>
     * </ol>
     * Each part lists its entries in the order they were added, separated by {@code ", "}, as given and
     * unquoted: {@code select order api/refusals · tag smoke, orders · not tag flaky}.
     *
     * @return the description; never {@code null}
     */
    public String describe() {
        if (selectsAll()) {
            return "all";
        }
        var result = new ArrayList<String>();
        describePart(paths, "select", result);
        describePart(tags, "tag", result);
        describePart(excludedTags, "not tag", result);

        return String.join(ReportMarkers.PART_SEPARATOR, result);
    }

    private static void describePart(Set<String> part, String name, List<String> result) {
        if (!part.isEmpty()) {
            result.add(name + " " + String.join(", ", part));
        }
    }

    /**
     * Two selectors are equal when they hold the same paths, tags and excluded tags, whatever the order
     * they were added in.
     *
     * @param other the object to compare with
     * @return whether it is an equal selector
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof Selector that
                && paths.equals(that.paths)
                && tags.equals(that.tags)
                && excludedTags.equals(that.excludedTags);
    }

    @Override
    public int hashCode() {
        return Objects.hash(paths, tags, excludedTags);
    }

    /**
     * The same as {@link #describe()}.
     *
     * @return the description
     */
    @Override
    public String toString() {
        return describe();
    }
}
