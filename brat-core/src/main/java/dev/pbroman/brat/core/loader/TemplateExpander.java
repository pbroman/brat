/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;
import lombok.extern.slf4j.Slf4j;

import static dev.pbroman.brat.core.util.Constants.TEMPLATE_EXTENSIONS;

/**
 * Expands the template calls in a suite document: finds each template its source holds, and splices the
 * template's content in where the call was written, so that binding sees ordinary requests.
 */
@Slf4j
final class TemplateExpander {

    /** The relation a value's position names when it came from a template: {@code used at <call>}. */
    static final String USED = "used";

    /** The template kinds, each the key a template document holds its content under. */
    static final List<String> KINDS =
            List.of(SuiteKeys.REQUESTS, SuiteKeys.ASSERTIONS, SuiteKeys.CASES, SuiteKeys.SUB_SUITES);

    private TemplateExpander() {
        // static helpers only
    }

    /**
     * Returns {@code document} with every template call in it expanded.
     * <p>
     * <strong>What a call is.</strong> An item of a {@code requests} list — the root suite's, or that of a
     * suite reached through {@code subSuites} at any depth — that is a mapping holding the key
     * {@code template}. A {@code template} key anywhere else is not looked at, and binding rejects it as
     * an unknown key. A call holds {@code template} and no other key; its value is a string naming the
     * template, valid as {@link TemplateSource} says a name must be.
     * <p>
     * <strong>Finding the template.</strong> The name is looked up in {@code templates}, at most once per
     * call of this method however many calls use it, and the origin it was found at is logged at DEBUG. The
     * template document is composed by {@link YamlComposer} within {@link YamlLimits#TEMPLATE}, and must be
     * a mapping whose keys are among {@code args} and the kinds {@value SuiteKeys#REQUESTS},
     * {@value SuiteKeys#ASSERTIONS}, {@value SuiteKeys#CASES} and {@value SuiteKeys#SUB_SUITES}, with
     * exactly one kind. Its kind must be the list the call stands in — here always {@code requests} — and
     * hold a list. A template declaring {@code args}, and a template call among a template's own requests,
     * are rejected.
     * <p>
     * <strong>Splicing.</strong> The call is replaced by the items of the template's list, in their order
     * and as written; a template whose list is empty removes the call. The items around it keep their
     * order. A template used by several calls gives each its own copy.
     * <p>
     * <strong>Positions.</strong> The returned document's index places every value where it was written: a
     * value of the suite where it always was, at its pointer in the expanded document; a value from a
     * template at its position in the template, in the template's file — its origin — with one step
     * {@value #USED} at the call's position: {@code file:/…/temp-user.brat-template.yaml line 3, column 5,
     * used at line 12, column 5}.
     * <p>
     * A document with no template call is returned as it is. A suite, a list or a request of the wrong
     * shape is left as it is, for binding to report. Neither {@code document} nor its tree is modified.
     *
     * @param document the composed suite document; must not be {@code null}
     * @param templates where templates are found; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @return the document with its template calls expanded; never {@code null}
     * @throws BratException naming the template, placed at the call — at its {@code template} key — if the
     *         value is not a string; if it is not a valid name, saying why, and for a name ending in a
     *         template file's extension that it is written without one; if no template of that name is
     *         found, listing what {@link TemplateSource#searched()} returns, or, for
     *         {@link TemplateSource#NONE}, saying the document was loaded without a template source; or if
     *         the template's kind is not {@code requests}, naming the kind it holds and the list it was used
     *         in. Placed at the key, if the call holds a key beside {@code template}, naming it. Naming the
     *         template's origin, placed in the template with one step {@value #USED} at the call, if the
     *         template document is empty or not valid YAML or exceeds a limit, as {@link YamlComposer} says;
     *         if it is not a mapping; if it holds a key that is neither {@code args} nor a kind, naming it
     *         and listing those it may hold; if it holds no kind, or more than one, naming those it holds;
     *         if it declares {@code args}; if its {@code requests} is not a list; or if one of its requests
     *         is a template call. Anything {@code templates} throws propagates as it is
     */
    static YamlDocument expand(YamlDocument document, TemplateSource templates, String origin) {
        if (!callsTemplate(document.root())) {
            return document;
        }
        var walk = new Walk(document, templates, origin);
        var root = walk.suite(document.root(), "");
        return new YamlDocument(root, new SourceIndex(walk.positions()));
    }

    /**
     * A template as found, composed and checked apart from where it is used: its document, positions
     * unplaced, its kind and, for a {@code requests} template, its requests.
     *
     * @param document the composed template document
     * @param origin where it was found
     * @param kind the kind it holds
     * @param requests the items of its {@code requests} list; empty for another kind
     */
    private record Template(YamlDocument document, String origin, String kind, List<?> requests) {}

    /**
     * One expansion of a document: the templates found so far, and how each changed list of requests
     * renumbers its items.
     */
    private static final class Walk {

        private final YamlDocument document;
        private final TemplateSource templates;
        private final String origin;
        private final Map<String, Template> found = new HashMap<>();
        /** Per list of requests that held a call: each old index's new one, or -1 for a call. */
        private final Map<String, int[]> renumbered = new HashMap<>();
        /** The positions of the values spliced in, at their pointers in the expanded document. */
        private final Map<String, SourcePosition> spliced = new LinkedHashMap<>();

        Walk(YamlDocument document, TemplateSource templates, String origin) {
            this.document = document;
            this.templates = templates;
            this.origin = origin;
        }

        /** The suite at {@code pointer}, its requests and its sub-suites' expanded. */
        Object suite(Object node, String pointer) {
            if (!(node instanceof Map<?, ?> suite)) {
                return node;
            }
            var result = new LinkedHashMap<String, Object>();
            for (var entry : suite.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var child = pointer + "/" + JacksonUtils.pointerToken(key);
                switch (key) {
                    case SuiteKeys.REQUESTS -> result.put(key, requests(entry.getValue(), child));
                    case SuiteKeys.SUB_SUITES -> result.put(key, subSuites(entry.getValue(), child));
                    default -> result.put(key, entry.getValue());
                }
            }
            return result;
        }

        /** Each sub-suite of the list at {@code pointer}, expanded. */
        private Object subSuites(Object node, String pointer) {
            if (!(node instanceof List<?> list)) {
                return node;
            }
            var result = new ArrayList<>(list.size());
            for (var i = 0; i < list.size(); i++) {
                result.add(suite(list.get(i), pointer + "/" + i));
            }
            return result;
        }

        /** The list of requests at {@code pointer}, each call replaced by its template's requests. */
        private Object requests(Object node, String pointer) {
            if (!(node instanceof List<?> list) || list.stream().noneMatch(TemplateExpander::isCall)) {
                return node;
            }
            var result = new ArrayList<>();
            var indices = new int[list.size()];
            for (var i = 0; i < list.size(); i++) {
                var item = list.get(i);
                if (isCall(item)) {
                    indices[i] = -1;
                    splice((Map<?, ?>) item, pointer + "/" + i, pointer, result);
                } else {
                    indices[i] = result.size();
                    result.add(item);
                }
            }
            renumbered.put(pointer, indices);
            return result;
        }

        /** Appends the requests of the template {@code call} uses to {@code result}, placing their values. */
        private void splice(Map<?, ?> call, String callPointer, String listPointer, List<Object> result) {
            var templatePointer = callPointer + "/" + SuiteKeys.TEMPLATE;
            if (!(call.get(SuiteKeys.TEMPLATE) instanceof String name)) {
                throw at(templatePointer, "'" + SuiteKeys.TEMPLATE + "' must name a template, as a string");
            }
            for (var key : call.keySet()) {
                var named = String.valueOf(key);
                if (!SuiteKeys.TEMPLATE.equals(named)) {
                    throw at(
                            callPointer + "/" + JacksonUtils.pointerToken(named),
                            "'" + named + "' cannot stand beside '" + SuiteKeys.TEMPLATE + "': a template call holds '"
                                    + SuiteKeys.TEMPLATE + "' and no other key");
                }
            }
            checkName(name, templatePointer);
            var template = found(name, callPointer, templatePointer);
            // Per call, never cached: whether a kind fits depends on the list the call stands in.
            if (!SuiteKeys.REQUESTS.equals(template.kind())) {
                throw at(templatePointer, "'" + name + "' holds " + template.kind() + ", used in a requests list");
            }
            var base = result.size();
            for (var request : template.requests()) {
                result.add(copyOf(request));
            }
            var callPosition = document.positions().at(callPointer);
            var prefix = "/" + SuiteKeys.REQUESTS + "/";
            for (var entry : template.document().positions().asMap().entrySet()) {
                var key = entry.getKey();
                if (!key.startsWith(prefix)) {
                    continue;
                }
                var rest = key.substring(prefix.length());
                var end = rest.indexOf('/');
                var index = Integer.parseInt(end < 0 ? rest : rest.substring(0, end));
                var tail = end < 0 ? "" : rest.substring(end);
                spliced.put(
                        listPointer + "/" + (base + index) + tail,
                        placed(entry.getValue(), template.origin(), callPosition));
            }
        }

        /** The template called {@code name}, found and checked the first time, as found after that. */
        private Template found(String name, String callPointer, String templatePointer) {
            var known = found.get(name);
            if (known != null) {
                return known;
            }
            var source = templates.find(name).orElseThrow(() -> at(templatePointer, notFound(name)));
            log.debug("Template '{}' is {}", name, source.origin());
            var callPosition = document.positions().at(callPointer);
            YamlDocument composed;
            try {
                composed = YamlComposer.compose(source.content(), YamlLimits.TEMPLATE);
            } catch (BratException e) {
                var usedAt = callPosition
                        .map(position -> ", " + USED + " at " + position.render(origin, source.origin()))
                        .orElse("");
                throw new BratException(source.origin() + ": " + e.getMessage() + usedAt, e);
            }
            var template = checked(source.origin(), composed, callPosition);
            found.put(name, template);
            return template;
        }

        /**
         * {@code composed}, checked for everything that does not depend on where it is used: its keys, its
         * one kind, and that kind's content. Errors are placed in the template, used at {@code callPosition}.
         */
        private Template checked(String templateOrigin, YamlDocument composed, Optional<SourcePosition> callPosition) {
            var placedIndex = new LinkedHashMap<String, SourcePosition>();
            for (var entry : composed.positions().asMap().entrySet()) {
                placedIndex.put(entry.getKey(), placed(entry.getValue(), templateOrigin, callPosition));
            }
            var inTemplate = new YamlDocument(composed.root(), new SourceIndex(placedIndex));
            if (!(composed.root() instanceof Map<?, ?> root)) {
                throw LoaderErrors.at(origin, inTemplate, "", "A template document must be a mapping");
            }
            var kinds = new ArrayList<String>();
            for (var key : root.keySet()) {
                var named = String.valueOf(key);
                if (KINDS.contains(named)) {
                    kinds.add(named);
                } else if (!SuiteKeys.ARGS.equals(named)) {
                    throw LoaderErrors.at(
                            origin,
                            inTemplate,
                            "/" + JacksonUtils.pointerToken(named),
                            "Unknown key '" + named + "' in a template, which holds '" + SuiteKeys.ARGS
                                    + "' and one of " + String.join(", ", KINDS));
                }
            }
            if (kinds.size() != 1) {
                throw LoaderErrors.at(
                        origin,
                        inTemplate,
                        "",
                        "A template holds exactly one of " + String.join(", ", KINDS) + ", and this one holds "
                                + (kinds.isEmpty() ? "none" : String.join(" and ", kinds)));
            }
            var kind = kinds.getFirst();
            if (root.containsKey(SuiteKeys.ARGS)) {
                throw LoaderErrors.at(
                        origin,
                        inTemplate,
                        "/" + SuiteKeys.ARGS,
                        "A template declaring '" + SuiteKeys.ARGS + "' is not supported");
            }
            if (!SuiteKeys.REQUESTS.equals(kind)) {
                return new Template(composed, templateOrigin, kind, List.of());
            }
            var requestsPointer = "/" + SuiteKeys.REQUESTS;
            if (!(root.get(SuiteKeys.REQUESTS) instanceof List<?> requests)) {
                throw LoaderErrors.at(
                        origin,
                        inTemplate,
                        requestsPointer,
                        "'" + SuiteKeys.REQUESTS + "' in a template must be a list");
            }
            for (var i = 0; i < requests.size(); i++) {
                if (isCall(requests.get(i))) {
                    throw LoaderErrors.at(
                            origin,
                            inTemplate,
                            requestsPointer + "/" + i + "/" + SuiteKeys.TEMPLATE,
                            "A template call ('" + SuiteKeys.TEMPLATE + "') inside a template is not supported");
                }
            }
            return new Template(composed, templateOrigin, kind, requests);
        }

        /** Rejects a name a source must never be asked for, as {@link TemplateSource} defines one. */
        private void checkName(String name, String templatePointer) {
            for (var extension : TEMPLATE_EXTENSIONS) {
                if (name.endsWith(extension)) {
                    throw at(
                            templatePointer,
                            invalid(
                                    name,
                                    "write it without '" + extension + "', as '"
                                            + name.substring(0, name.length() - extension.length()) + "'"));
                }
            }
            if (name.contains("\\") || name.contains(":")) {
                throw at(templatePointer, invalid(name, "it may hold neither '\\' nor ':'"));
            }
            for (var segment : name.split("/", -1)) {
                if (segment.isEmpty()) {
                    throw at(templatePointer, invalid(name, "it has an empty part between, before or after a '/'"));
                }
                if (".".equals(segment) || "..".equals(segment)) {
                    throw at(templatePointer, invalid(name, "no part of it may be '.' or '..'"));
                }
            }
        }

        private static String invalid(String name, String reason) {
            return "'" + name + "' is not a valid template name: " + reason;
        }

        /** Why {@code name} was not found, saying where it was looked for. */
        private String notFound(String name) {
            if (templates == TemplateSource.NONE) {
                return "No template '" + name + "': this document was loaded without a template source";
            }
            var searched = templates.searched();
            return "No template '" + name + "'"
                    + (searched.isEmpty() ? "" : " — looked in " + String.join(", ", searched));
        }

        /** An error about the suite document at {@code pointer}. */
        private BratException at(String pointer, String message) {
            return LoaderErrors.at(origin, document, pointer, message);
        }

        /**
         * The expanded document's index: the suite's own positions renumbered where a list of requests
         * changed, a call's own dropped, and the spliced values' added.
         */
        Map<String, SourcePosition> positions() {
            var result = new LinkedHashMap<String, SourcePosition>();
            for (var entry : document.positions().asMap().entrySet()) {
                renumber(entry.getKey()).ifPresent(pointer -> result.put(pointer, entry.getValue()));
            }
            result.putAll(spliced);
            return result;
        }

        /**
         * Where the value at {@code pointer} is in the expanded document.
         *
         * @return its new pointer, or empty for a call and anything under one
         */
        private Optional<String> renumber(String pointer) {
            var segment = "/" + SuiteKeys.REQUESTS + "/";
            var from = 0;
            int at;
            while ((at = pointer.indexOf(segment, from)) >= 0) {
                var list = pointer.substring(0, at + segment.length() - 1);
                var indices = renumbered.get(list);
                if (indices != null) {
                    var rest = pointer.substring(list.length() + 1);
                    var end = rest.indexOf('/');
                    var index = indices[Integer.parseInt(end < 0 ? rest : rest.substring(0, end))];
                    return index < 0
                            ? Optional.empty()
                            : Optional.of(list + "/" + index + (end < 0 ? "" : rest.substring(end)));
                }
                from = at + 1;
            }
            return Optional.of(pointer);
        }
    }

    /** {@code position}, in the template at {@code templateOrigin}, used at {@code call}. */
    private static SourcePosition placed(
            SourcePosition position, String templateOrigin, Optional<SourcePosition> call) {
        var inFile = position.inFile(templateOrigin);
        return call.map(at -> inFile.via(USED, at)).orElse(inFile);
    }

    /** Whether {@code item} of a list of requests is a template call. */
    private static boolean isCall(Object item) {
        return item instanceof Map<?, ?> map && map.containsKey(SuiteKeys.TEMPLATE);
    }

    /** A copy of {@code node} sharing no map or list with it. */
    private static Object copyOf(Object node) {
        if (node instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), copyOf(entry.getValue()));
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            var copy = new ArrayList<>(list.size());
            for (var item : list) {
                copy.add(copyOf(item));
            }
            return copy;
        }
        return node;
    }

    /**
     * Whether a suite, or a suite under it, holds a template call in its {@code requests}.
     *
     * @param suite a suite of the composed tree
     * @return whether a call is there
     */
    private static boolean callsTemplate(Object suite) {
        if (!(suite instanceof Map<?, ?> map)) {
            return false;
        }
        if (map.get(SuiteKeys.REQUESTS) instanceof List<?> requests) {
            for (var request : requests) {
                if (request instanceof Map<?, ?> item && item.containsKey(SuiteKeys.TEMPLATE)) {
                    return true;
                }
            }
        }
        if (map.get(SuiteKeys.SUB_SUITES) instanceof List<?> subSuites) {
            for (var subSuite : subSuites) {
                if (callsTemplate(subSuite)) {
                    return true;
                }
            }
        }
        return false;
    }
}
