/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import dev.pbroman.brat.core.exception.BratException;
import lombok.extern.slf4j.Slf4j;

/**
 * The expansion stage of loading a suite: turns a suite document's content into the tree binding sees, with
 * every template expanded and every {@code defaults:} block applied, and an index placing each of its values
 * where it was written.
 */
@Slf4j
final class SuiteExpander {

    private SuiteExpander() {
        // static helpers only
    }

    /**
     * Expands {@code yaml} as {@link #expand(String, String, TemplateSource, IncludeSource, Set, Consumer)} does,
     * logging each warning at WARN.
     *
     * @param yaml the suite document's content; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @param templates where the templates the document uses are found; must not be {@code null}
     * @param includes what reads the files the document and its templates include; must not be {@code null}
     * @param protocols the protocols a {@code defaults:} key may name; must not be {@code null}
     * @return the expanded document; never {@code null}
     * @throws BratException in every case {@link #expand(String, String, TemplateSource, IncludeSource, Set,
     *         Consumer)} does
     */
    static YamlDocument expand(
            String yaml, String origin, TemplateSource templates, IncludeSource includes, Set<String> protocols) {
        return expand(yaml, origin, templates, includes, protocols, log::warn);
    }

    /**
     * Expands {@code yaml} into the tree binding sees.
     * <p>
     * In order: the document is composed by {@link YamlComposer} within {@link YamlLimits#SUITE}; its root must
     * be a mapping; its template calls are expanded by {@link TemplateExpander#expand}; its {@code defaults:}
     * blocks are applied by {@link SuiteDefaults#apply}. The result then holds no key and no marker that only
     * the loader reads: no {@code template}, call {@code args} or {@code defaults} key where those steps look
     * for one, and no {@code !remove} and no unquoted placeholder anywhere. Its short assertions are in their long
     * form, as {@link ShortAssertions#rewrite} writes them. Its patterns stand where
     * {@link ShapePatternChecks#check} allows one, and hold what it allows.
     * <p>
     * Nothing is bound and nothing {@code SuiteChecks} checks is checked: a key binding does not know, a
     * value of the wrong shape, a missing name or a duplicate one is left in the tree as it stands.
     * <p>
     * The returned document's index places every value as those two steps do, so an error about the
     * expanded tree names the line its author wrote.
     *
     * @param yaml the suite document's content; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @param templates where the templates the document uses are found; must not be {@code null}
     * @param includes what reads the files the document and its templates include; must not be {@code null}
     * @param protocols the protocols a {@code defaults:} key may name; must not be {@code null}
     * @param warnings what each of {@link TemplateExpander#expand}'s warnings is passed to; must not be
     *        {@code null}
     * @return the expanded document, its root a mapping; never {@code null}
     * @throws BratException as {@link YamlComposer#compose} says, for the suite's limits; if the root is not a
     *         mapping, saying a suite document must be one; as {@link TemplateExpander#expand} and
     *         {@link SuiteDefaults#apply} say; at a {@code !remove} that no merge consumed, saying it found
     *         nothing to remove; and at an unquoted placeholder left in the suite, saying it is a template
     *         placeholder and this file is not a template; at a short assertion as {@link ShortAssertions#rewrite}
     *         says; and at a pattern as {@link ShapePatternChecks#check} says
     */
    static YamlDocument expand(
            String yaml,
            String origin,
            TemplateSource templates,
            IncludeSource includes,
            Set<String> protocols,
            Consumer<String> warnings) {
        var composed = YamlComposer.compose(yaml, YamlLimits.SUITE, origin, includes);
        if (!(composed.root() instanceof Map)) {
            throw LoaderErrors.at(origin, composed, "", "A suite document must be a mapping");
        }
        var expanded = TemplateExpander.expand(composed, templates, includes, origin, warnings);
        var document = SuiteDefaults.apply(expanded, protocols, origin);
        var unconsumed = MergePatchUtils.firstRemove(document.root());
        if (unconsumed.isPresent()) {
            throw LoaderErrors.nothingToRemove(origin, document, unconsumed.get());
        }
        var unquoted = YamlTreeUtils.first(document.root(), UnquotedPlaceholder.class::isInstance);
        if (unquoted.isPresent()) {
            var match = unquoted.get();
            throw LoaderErrors.notATemplate(origin, document, match.pointer(), String.valueOf(match.value()));
        }
        var rewritten = ShortAssertions.rewrite(document, origin);
        ShapePatternChecks.check(rewritten, origin);
        return rewritten;
    }
}
