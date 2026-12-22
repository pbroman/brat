/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;

import static dev.pbroman.brat.core.util.Constants.HTTP;
import static dev.pbroman.brat.core.util.Constants.PROTOCOL;

/**
 * Applies a suite document's {@code defaults:} blocks: merges each into the request definitions of the
 * requests it covers, then removes them, so that binding sees ordinary requests.
 */
final class SuiteDefaults {

    /** The relation a value's position names when it came from a {@code defaults:} block. */
    static final String INHERITED_BY = "inherited by the request";

    private SuiteDefaults() {
        // static helpers only
    }

    /**
     * Returns {@code document} with every {@code defaults:} block applied and removed.
     * <p>
     * <strong>Which defaults a request gets.</strong> Each suite's effective defaults are its parent's
     * effective defaults with its own {@code defaults:} merged over them ({@link MergePatchUtils#merge},
     * no discriminated positions), so a sub-suite's block adds to, overrides, or with {@code !remove}
     * deletes what its parent's gave. The root suite's parent gives none. Every request in a suite's
     * {@code requests}, whatever its phase, gets that suite's effective defaults for its protocol: the
     * {@code protocol} of its {@code requestDefinition}, or {@code http} when it names none or has no
     * {@code requestDefinition}. Its {@code requestDefinition} becomes those defaults with its own
     * definition merged over them, so a value the request writes wins, and a {@code !remove} in it deletes
     * an inherited key. A request with no {@code requestDefinition} gets the defaults alone. A request
     * whose protocol has no defaults is left as it is.
     * <p>
     * <strong>Positions.</strong> The returned document's index places every value where it was written:
     * a value the request wrote, or a value of the document no defaults touched, where it always was; a
     * value inherited from a {@code defaults:} block where it sits in that block, with one step
     * {@value #INHERITED_BY} at the request's own position — {@code line 6, column 7, inherited by the
     * request at line 14, column 5}.
     * <p>
     * A document in which no suite declares {@code defaults:} is returned as it is. A {@link RemoveMarker}
     * in a request's definition that found nothing to delete is left in the tree for the caller to report;
     * one in a {@code defaults:} block that finds nothing in the defaults it inherits fails here, since
     * nothing is merged into a block of defaults later. A suite, a list of requests or sub-suites, or a
     * request of the wrong shape is left as it is, for binding to report. Neither {@code document} nor its
     * tree is modified.
     *
     * @param document the composed suite document; must not be {@code null}
     * @param protocols the protocols the loader can bind, which a {@code defaults:} key must name; must not
     *        be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @return the document with its defaults applied; never {@code null}
     * @throws BratException naming the key and where it sat, if a {@code defaults:} value is not a mapping;
     *         if one of its keys is not a protocol in {@code protocols}, listing those that are; if the
     *         value under a protocol key is not a mapping; or if a {@code !remove} in it finds nothing to
     *         delete in the defaults the suite inherits, saying it found nothing to remove and that in
     *         {@code defaults:} it deletes a default inherited from a parent suite
     */
    static YamlDocument apply(YamlDocument document, Set<String> protocols, String origin) {
        if (!declaresDefaults(document.root())) {
            return document;
        }
        var walk = new Walk(
                document, protocols, origin, new TreeMap<>(document.positions().asMap()));
        var root = walk.suite(document.root(), "", Defaults.NONE);
        return new YamlDocument(root, new SourceIndex(walk.positions()));
    }

    /**
     * A suite's effective defaults.
     *
     * @param tree protocol to the defaults for its request definitions
     * @param written for every JSON Pointer in {@code tree}, the pointer in the document where that value
     *        was written
     */
    private record Defaults(Map<?, ?> tree, Map<String, String> written) {

        static final Defaults NONE = new Defaults(Map.of(), Map.of());
    }

    /**
     * One pass over a document, collecting the index of the document it produces.
     *
     * @param document the composed document
     * @param protocols the protocols a {@code defaults:} key may name
     * @param origin what to call the document in an error
     * @param positions the index being built, starting as the composed one, sorted by pointer so that a
     *        value's positions are one range; mutated
     */
    private record Walk(
            YamlDocument document,
            Set<String> protocols,
            String origin,
            NavigableMap<String, SourcePosition> positions) {

        /** The suite at {@code pointer}, its own defaults applied over {@code inherited} and removed. */
        Object suite(Object node, String pointer, Defaults inherited) {
            if (!(node instanceof Map<?, ?> suite)) {
                return node;
            }
            var defaults = suite.containsKey(SuiteKeys.DEFAULTS)
                    ? mergedDefaults(suite.get(SuiteKeys.DEFAULTS), pointer + "/" + SuiteKeys.DEFAULTS, inherited)
                    : inherited;
            var result = new LinkedHashMap<String, Object>();
            for (var entry : suite.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var child = pointer + "/" + key;
                switch (key) {
                    case SuiteKeys.DEFAULTS -> {
                        // consumed: its values live on in the requests that inherit them
                    }
                    case SuiteKeys.REQUESTS -> result.put(key, each(entry.getValue(), child, defaults, true));
                    case SuiteKeys.SUB_SUITES -> result.put(key, each(entry.getValue(), child, defaults, false));
                    default -> result.put(key, entry.getValue());
                }
            }
            return result;
        }

        /** Each item of a requests or subSuites list, as a request or as a suite. */
        private Object each(Object node, String pointer, Defaults defaults, boolean requests) {
            if (!(node instanceof List<?> list)) {
                return node;
            }
            var result = new ArrayList<>();
            for (var i = 0; i < list.size(); i++) {
                var child = pointer + "/" + i;
                result.add(requests ? request(list.get(i), child, defaults) : suite(list.get(i), child, defaults));
            }
            return result;
        }

        /** {@code defaults} with the block written at {@code pointer} merged over them, after checking it. */
        private Defaults mergedDefaults(Object block, String pointer, Defaults inherited) {
            if (!(block instanceof Map<?, ?> map)) {
                throw LoaderErrors.at(
                        origin, document, pointer, "'defaults' must be a mapping of protocol to defaults");
            }
            for (var entry : map.entrySet()) {
                var protocol = String.valueOf(entry.getKey());
                var at = pointer + "/" + JacksonUtils.pointerToken(protocol);
                if (!protocols.contains(protocol)) {
                    throw LoaderErrors.at(
                            origin,
                            document,
                            at,
                            "'" + protocol + "' under 'defaults' is not a protocol this loader knows, which are "
                                    + new TreeSet<>(protocols));
                }
                if (!(entry.getValue() instanceof Map)) {
                    throw LoaderErrors.at(
                            origin, document, at, "'" + protocol + "' under 'defaults' must be a mapping");
                }
            }
            var merged = MergePatchUtils.merge(inherited.tree(), block, Map.of(), Set.of());
            var unconsumed = MergePatchUtils.firstRemove(merged.value());
            if (unconsumed.isPresent()) {
                // A marker in a block of defaults can only remove what the parent's defaults hold: nothing
                // merges into defaults later, so one that found nothing here never will.
                throw LoaderErrors.at(
                        origin,
                        document,
                        pointer + unconsumed.get(),
                        "'" + RemoveMarker.TAG + "' found nothing to remove. In 'defaults', it deletes a default this"
                                + " suite would otherwise inherit from a parent suite's 'defaults'");
            }
            var written = new LinkedHashMap<String, String>();
            for (var entry : merged.origins().entrySet()) {
                var at = entry.getKey();
                var source = entry.getValue();
                written.put(
                        at,
                        source.side() == MergePatchUtils.Side.TARGET
                                ? inherited.written().get(source.pointer())
                                : pointer + source.pointer());
            }
            // a mapping merged over a mapping is always one
            return new Defaults((Map<?, ?>) merged.value(), written);
        }

        /** The request at {@code pointer}, its request definition merged over its protocol's defaults. */
        private Object request(Object node, String pointer, Defaults defaults) {
            if (!(node instanceof Map<?, ?> request)) {
                return node;
            }
            var definition = request.get(SuiteKeys.REQUEST_DEFINITION);
            var protocol =
                    definition instanceof Map<?, ?> map && map.get(PROTOCOL) instanceof String named ? named : HTTP;
            var byProtocol = defaults.tree();
            if (!byProtocol.containsKey(protocol)) {
                return node;
            }
            var definitionPointer = pointer + "/" + SuiteKeys.REQUEST_DEFINITION;
            var merged = MergePatchUtils.merge(
                    byProtocol.get(protocol), definition == null ? Map.of() : definition, Map.of(), Set.of());
            positions.remove(definitionPointer);
            // '0' follows '/', so this range holds exactly the pointers under the definition.
            positions.subMap(definitionPointer + "/", definitionPointer + "0").clear();
            var requestPosition = document.positions().at(pointer);
            for (var entry : merged.origins().entrySet()) {
                var at = entry.getKey();
                var source = entry.getValue();
                var position = source.side() == MergePatchUtils.Side.PATCH
                        ? document.positions()
                                .at(definitionPointer + source.pointer())
                                .or(() -> requestPosition)
                        : inherited(defaults, protocol, source.pointer(), requestPosition);
                position.ifPresent(found -> positions.put(definitionPointer + at, found));
            }
            var result = new LinkedHashMap<String, Object>();
            for (var entry : request.entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            result.put(SuiteKeys.REQUEST_DEFINITION, merged.value());
            return result;
        }

        /** Where an inherited value was written, carried to the request at {@code requestPosition}. */
        private Optional<SourcePosition> inherited(
                Defaults defaults, String protocol, String pointer, Optional<SourcePosition> requestPosition) {
            var written = defaults.written().get("/" + JacksonUtils.pointerToken(protocol) + pointer);
            return document.positions()
                    .at(written)
                    .map(found -> requestPosition
                            .map(request -> found.via(INHERITED_BY, request))
                            .orElse(found));
        }
    }

    private static boolean declaresDefaults(Object suite) {
        if (!(suite instanceof Map<?, ?> map)) {
            return false;
        }
        if (map.containsKey(SuiteKeys.DEFAULTS)) {
            return true;
        }
        if (map.get(SuiteKeys.SUB_SUITES) instanceof List<?> subSuites) {
            for (var subSuite : subSuites) {
                if (declaresDefaults(subSuite)) {
                    return true;
                }
            }
        }
        return false;
    }
}
