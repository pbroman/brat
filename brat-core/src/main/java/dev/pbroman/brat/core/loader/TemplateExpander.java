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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.TokenScanner;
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

    // Gains cases and subSuites once calls are expanded in those lists.
    /** The kinds whose template a call can stand in for: those of the lists calls are expanded in. */
    private static final List<String> SPLICED_KINDS = List.of(SuiteKeys.REQUESTS, SuiteKeys.ASSERTIONS);

    /**
     * The most items the calls of one document may splice, counted at every depth, as {@link #expand} says.
     */
    static final int MAX_SPLICED = 10_000;

    /**
     * The discriminated positions of a request, for laying call-site keys over one: where a patch naming the
     * discriminator replaces the object whole rather than merging into it.
     */
    static final Map<String, String> REQUEST_DISCRIMINATORS = Map.of(
            "/" + SuiteKeys.AUTH, SuiteKeys.TYPE,
            "/" + SuiteKeys.SKIP_CONDITION, SuiteKeys.FUNC,
            "/" + SuiteKeys.FLOW_CONTROL + "/" + SuiteKeys.REPEAT_UNTIL + "/" + SuiteKeys.CONDITION, SuiteKeys.FUNC);

    /** The discriminated positions of an assertion: the assertion itself, by its {@code func}. */
    static final Map<String, String> ASSERTION_DISCRIMINATORS = Map.of("", SuiteKeys.FUNC);

    /** What stands inside {@code ${args.x}}: {@code args.} and a name, the name in group 1. */
    private static final Pattern ARGS_TOKEN =
            Pattern.compile(Pattern.quote(SuiteKeys.ARGS + ".") + "(" + Placeholders.NAME.pattern() + ")");

    /** What stands inside {@code ${x}} or {@code ${x:-…}}: a name, in group 1, and perhaps a default. */
    private static final Pattern VARIABLE_TOKEN = Pattern.compile("(" + Placeholders.NAME.pattern() + ")(:-.*)?");

    private TemplateExpander() {
        // static helpers only
    }

    /**
     * Returns {@code document} with every template call in it expanded, logging each warning at WARN.
     *
     * @param document the composed suite document; must not be {@code null}
     * @param templates where templates are found; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @return the document with its template calls expanded; never {@code null}
     * @throws BratException in every case {@link #expand(YamlDocument, TemplateSource, String, Consumer)}
     *         does
     */
    static YamlDocument expand(YamlDocument document, TemplateSource templates, String origin) {
        return expand(document, templates, origin, log::warn);
    }

    /**
     * Returns {@code document} with every template call in it expanded.
     * <p>
     * <strong>What a call is.</strong> An item that is a mapping holding the key {@code template}, in a list
     * a template can be spliced into: a {@code requests} list — the root suite's, or that of a suite reached
     * through {@code subSuites} at any depth — or the {@code assertions} list under a request's
     * {@code responseActions}, for any request of such a {@code requests} list. A {@code template} key
     * anywhere else is not looked at, and binding rejects it as an unknown key. A call holds
     * {@code template}, optionally {@code args}, and optionally other keys: its <em>call-site keys</em>.
     * Its {@code template} is a string naming the template, valid as {@link TemplateSource} says a name must
     * be; its {@code args}, a mapping giving a value to some of the args the template declares.
     * <p>
     * <strong>Finding the template.</strong> The name is looked up in {@code templates}, at most once per
     * call of this method however many calls use it, at whatever depth, and the origin it was found at is
     * logged at DEBUG. The template document is composed by {@link YamlComposer} within
     * {@link YamlLimits#TEMPLATE}, and must be a mapping whose keys are among {@code args} and the kinds
     * {@value SuiteKeys#REQUESTS}, {@value SuiteKeys#ASSERTIONS}, {@value SuiteKeys#CASES} and
     * {@value SuiteKeys#SUB_SUITES}, with exactly one kind. Its kind must be the list the call stands in —
     * {@code requests} in a {@code requests} list, {@code assertions} in an {@code assertions} list — and
     * hold a list.
     * <p>
     * <strong>Declaring args.</strong> A template's {@code args}, when present, is a mapping from each arg's
     * name — matching {@link Placeholders#NAME} — to its default. An entry left empty ({@code user:})
     * declares a required arg; any other value, {@code ""} included, is the default. A default may hold
     * placeholders, at any depth, naming required args only.
     * <p>
     * <strong>The value of each arg</strong>, for one call: the value the call's {@code args} gives,
     * {@code null} included; otherwise its default, with that default's placeholders substituted as below
     * from the required args' values; a required arg the call does not give is an error.
     * <p>
     * <strong>Substitution.</strong> Every string of the template's list — a value or a key, at any depth —
     * is scanned for placeholders, as {@link Placeholders} defines one; the template's {@code args} is not
     * part of the list. A value that is exactly one placeholder is replaced by its arg's value, with its type
     * — a mapping, a list, a number, a boolean, {@code null} or text — as a copy. A placeholder inside a
     * longer string, or in a key whole or in part, is replaced by the value as text: text as it is, a number
     * in plain notation with its scale kept ({@code 9.90} stays {@code 9.90}, {@code 1e3} becomes
     * {@code 1000}), a boolean as {@code true} or {@code false}. An arg's value
     * is never scanned in turn, so a {@code {{x}}} in a value the call gives is inserted as written. Each
     * call is substituted apart, so the cached template is never changed. A call's own call-site keys are not
     * substituted: a placeholder in them is sent as written.
     * <p>
     * <strong>Nesting, outside in.</strong> Once substituted, the template's list is searched for calls as
     * the suite is — in a {@code requests} template, its requests and their {@code assertions}; in an
     * {@code assertions} template, its assertions — and each is expanded by these same rules before this
     * call is spliced, so a nested call's name, args and call-site keys may come from this call's
     * placeholders. A nested call is an error if its name is that of a call it stands inside, its own
     * caller's included: the chain of names from the outermost call down may hold no name twice. A name
     * used twice side by side, or in two separate branches, is no cycle. There is no limit on depth.
     * <p>
     * <strong>Call-site keys</strong> are laid over what the call expands into, nested calls included,
     * which must then be exactly one item: a call with call-site keys whose template, expanded, gives none or
     * several is an error. They are merged by {@link MergePatchUtils#merge} over that item, at the
     * discriminated positions {@link #REQUEST_DISCRIMINATORS} for a request and
     * {@link #ASSERTION_DISCRIMINATORS} for an assertion — so a map merges key by key, a list or a scalar
     * replaces, {@code !remove} deletes, a {@code !remove} that finds nothing stays in the item for a later
     * merge, and an {@code auth}, {@code skipCondition}, poll {@code condition} or assertion that names its
     * {@code type} or {@code func} replaces the template's whole. The merge comes after substitution and
     * after nesting.
     * <p>
     * <strong>Splicing.</strong> The call is replaced by the items of the template's list, substituted,
     * nested calls expanded and call-site keys merged, in their order; a template whose list is empty removes
     * the call. The items around it keep their order.
     * <p>
     * <strong>Size.</strong> Every item a call splices counts toward one total per call of this method, at
     * every depth: an item a nested call splices into its template's list counts once there, and again when
     * the call around it splices that list. The total may be at most {@value #MAX_SPLICED}; the call whose
     * splice passes it is an error, raised before anything beyond it is expanded.
     * <p>
     * <strong>Positions.</strong> The returned document's index places every value where it was written: a
     * value of the suite where it always was, at its pointer in the expanded document; a value from a
     * template at its position in the template, in the template's file — its origin — with one step
     * {@value #USED} at the call's position: {@code file:/…/temp-user.brat-template.yaml line 3, column 5,
     * used at line 12, column 5}. A value from a nested template has one such step for each call it passed
     * through, innermost first: {@code … line 3, column 5, used at file:/…/outer.brat-template.yaml line 7,
     * column 9, used at line 12, column 5}. A key renamed by substitution keeps the position it was written
     * at. A value that replaced a whole-value placeholder, and everything inside it, is placed where the
     * arg's value was written: in the call's {@code args}, or as the default in the template's {@code args},
     * used at the call. A value a call-site key gave, and a mapping the merge built from the template's keys
     * and the call's, is placed where the call wrote it — the merged item itself at the call.
     * <p>
     * <strong>Warnings</strong>, each passed to {@code warnings} as one message naming a file and, where
     * there is one, a position:
     * <ul>
     *   <li>each string of {@code document} itself — a value or a key, anywhere, a call's {@code args} and
     *       call-site keys included — holding a placeholder, named or not, saying it is sent as written,
     *       since placeholders are substituted in a template only; once per string;</li>
     *   <li>a declared arg that neither the template's list nor another arg's default uses, naming the arg
     *       and the template; once per template;</li>
     *   <li>an arg whose value is text holding a function call (<code>${__</code>) and that one call substitutes
     *       in more than one place of its template's list, naming the arg and the count, and saying the
     *       function runs anew in each place and how to send one value: pass it once and read it back from
     *       the response, or fix it in {@code setVars} and pass {@code ${vars.…}}. Once per call and arg; with
     *       nesting, each call counts only the places of its own template's list.</li>
     * </ul>
     * <p>
     * A document with no template call is returned as it is, after its warnings. A suite, a list or a
     * request of the wrong shape is left as it is, for binding to report. Neither {@code document} nor its
     * tree is modified.
     * <p>
     * <strong>Where errors are placed.</strong> An error at a call names the document the call stands in:
     * the suite, or — for a nested call — the template whose list holds it, used at each call around it. An
     * error in a template names the template's origin, used at the call that brought it in and at each call
     * around that one.
     *
     * @param document the composed suite document; must not be {@code null}
     * @param templates where templates are found; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @param warnings what each warning is passed to; must not be {@code null}
     * @return the document with its template calls expanded; never {@code null}
     * @throws BratException <strong>at the call</strong>, naming the template — at its {@code template}
     *         key — if the value is not a string; if it is not a valid name, saying why, and for a name ending
     *         in a template file's extension that it is written without one; if no template of that name is
     *         found, listing what {@link TemplateSource#searched()} returns, or, for
     *         {@link TemplateSource#NONE}, saying the document was loaded without a template source; if the
     *         template's kind is not the list the call stands in, naming the kind it holds and the list it
     *         was used in; if the call stands inside a call of the same name, saying the template uses itself
     *         and showing the chain of names, outermost first ({@code a → b → a}); if args the template
     *         requires are not given, naming every one; or if the splice takes the total past
     *         {@value #MAX_SPLICED}, naming the limit. At the call's first call-site key, if the template
     *         expands to no item or to more than one, naming the key, the template and how many items it gives,
     *         and saying call-site keys need a template of one item. At the call's {@code args}, if it is not
     *         a mapping. At an arg, if the template does not declare it, naming it and those the template
     *         declares; if its value is {@code !remove}, saying an arg cannot be; or if it is an unquoted
     *         placeholder, saying this file is not a template.
     *         <strong>In the template</strong>: if the template document is empty or not valid YAML or
     *         exceeds a limit, as {@link YamlComposer} says; if it is not a mapping; if it holds a key that
     *         is neither {@code args} nor a kind, naming it and listing those it may hold; if it holds no
     *         kind, or more than one, naming those it holds; or if its {@code requests} or
     *         {@code assertions} is not a list. If its {@code args} is not a mapping; if an arg's name is not
     *         a placeholder name; if a default is written as a null ({@code null}, {@code ~}), saying to
     *         leave it empty for a required arg; if a default is {@code !remove}; if a default holds an
     *         unquoted placeholder, saying it must be quoted; or if a placeholder in a default names nothing,
     *         an arg that has a default, or no declared arg. If its list holds: an unquoted placeholder,
     *         saying it must be quoted; a placeholder naming nothing, or naming no declared arg; or a
     *         {@code ${args.x}}, or a {@code ${x}} naming a declared arg, saying template args are written
     *         {@code {{x}}}. For one call: if a placeholder inside a longer string or in a key has an arg
     *         whose value is a mapping, a list or {@code null}, naming the arg and what it holds; if a
     *         placeholder in a key, or inside a {@code ${…}} token, has an arg whose value holds
     *         <code>${</code>, naming the arg and saying such a label must be plain text, the value passed in a
     *         separate arg; or if two keys of one mapping are the same once substituted, naming both as
     *         written. Each of these for a nested call and its template as well. Anything {@code templates}
     *         throws propagates as it is
     */
    static YamlDocument expand(
            YamlDocument document, TemplateSource templates, String origin, Consumer<String> warnings) {
        if (holdsBraces(document.root())) {
            warnPlaceholders(document, origin, warnings);
        }
        if (!callsTemplate(document.root())) {
            return document;
        }
        return new Walk(templates, origin, warnings).suiteDocument(document);
    }

    /**
     * Passes {@code warnings} one message for each string of {@code document} holding a placeholder.
     *
     * @param document the suite document
     * @param origin what to call it
     * @param warnings what each warning is passed to
     */
    private static void warnPlaceholders(YamlDocument document, String origin, Consumer<String> warnings) {
        for (var string : stringsIn(document.root(), "")) {
            var placeholders = Placeholders.scan(string.text());
            if (!placeholders.isEmpty()) {
                warnings.accept(LoaderErrors.placed(
                        origin,
                        document,
                        string.pointer(),
                        "'" + placeholders.getFirst().written()
                                + "' is sent as written: placeholders are substituted in a template only"));
            }
        }
    }

    /**
     * A string of a tree: a value, or a key — whose pointer is that of its entry.
     *
     * @param text the string
     * @param pointer where it is
     */
    private record Text(String text, String pointer) {}

    /**
     * Every string of {@code node}, keys and values, in document order: an entry's key before its value.
     *
     * @param node a tree
     * @param pointer its pointer
     * @return the strings, each with its pointer
     */
    private static List<Text> stringsIn(Object node, String pointer) {
        var result = new ArrayList<Text>();
        if (node instanceof String text) {
            result.add(new Text(text, pointer));
        } else if (node instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var child = pointer + "/" + JacksonUtils.pointerToken(key);
                result.add(new Text(key, child));
                result.addAll(stringsIn(entry.getValue(), child));
            }
        } else if (node instanceof List<?> list) {
            for (var i = 0; i < list.size(); i++) {
                result.addAll(stringsIn(list.get(i), pointer + "/" + i));
            }
        }
        return result;
    }

    /**
     * Whether any string of {@code node}, a value or a key, holds <code>{{</code>: the cheap test that spares a
     * document without one the scan.
     *
     * @param node a tree, or {@code null}
     * @return whether a <code>{{</code> is anywhere in it
     */
    private static boolean holdsBraces(Object node) {
        if (node instanceof String text) {
            return text.contains(Placeholders.OPENING);
        }
        if (node instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (String.valueOf(entry.getKey()).contains(Placeholders.OPENING) || holdsBraces(entry.getValue())) {
                    return true;
                }
            }
            return false;
        }
        if (node instanceof List<?> list) {
            for (var item : list) {
                if (holdsBraces(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * An arg a template declares.
     *
     * @param required whether a call must give it
     * @param fallback its default as written, placeholders unsubstituted; {@code null} for a required arg
     */
    record Declared(boolean required, Object fallback) {}

    /**
     * A template as found, composed and checked apart from where it is used: its document, positions
     * unplaced, its kind, its args and, for a kind a call can stand in, its list.
     *
     * @param document the composed template document
     * @param positions the document's positions, unplaced, sorted by pointer for lookups by prefix
     * @param origin where it was found
     * @param kind the kind it holds
     * @param args the args it declares, by name in the order written; empty when it declares none
     * @param items the items of its kind's list, placeholders unsubstituted; empty for a kind no call can
     *        stand in yet
     */
    record Template(
            YamlDocument document,
            NavigableMap<String, SourcePosition> positions,
            String origin,
            String kind,
            Map<String, Declared> args,
            List<?> items) {}

    /**
     * The document a template is called from, as a substitution needs it.
     *
     * @param document the document the call stands in: the suite, or a template's list substituted for the
     *        call around it, its positions placed in their files
     * @param positions its positions, sorted by pointer for lookups by prefix
     * @param origin what to call the suite document in an error; a position with no file of its own is in it
     * @param warnings what each warning is passed to
     */
    record Caller(
            YamlDocument document,
            NavigableMap<String, SourcePosition> positions,
            String origin,
            Consumer<String> warnings) {}

    /**
     * One expansion of a document: the templates found so far, and how many items have been spliced.
     */
    private static final class Walk {

        private final TemplateSource templates;
        private final String origin;
        private final Consumer<String> warnings;
        private final Map<String, Template> found = new HashMap<>();
        /** How many items the calls expanded so far have spliced, at every depth. */
        private int splicedItems;

        Walk(TemplateSource templates, String origin, Consumer<String> warnings) {
            this.templates = templates;
            this.origin = origin;
            this.warnings = warnings;
        }

        /**
         * A document calls stand in — the suite, or a template's list substituted for one call — and the
         * index of what it expands into, built while walking it.
         *
         * @param document the document, its positions placed
         * @param caller the document as a substitution of a call in it needs it
         * @param chain the names of the calls being expanded around it, outermost first; empty for the suite
         * @param expanded the index being built, keyed by pointer in the expanded document; added to
         */
        private record Scope(
                YamlDocument document, Caller caller, List<String> chain, Map<String, SourcePosition> expanded) {

            Scope(YamlDocument document, String origin, Consumer<String> warnings, List<String> chain) {
                this(
                        document,
                        new Caller(document, new TreeMap<>(document.positions().asMap()), origin, warnings),
                        chain,
                        new LinkedHashMap<>());
            }

            /** {@code node}, at {@code from} in the document and {@code to} in the result, kept as it is. */
            Object keep(Object node, String from, String to) {
                for (var entry : subtree(caller.positions(), from).entrySet()) {
                    expanded.put(to + entry.getKey().substring(from.length()), entry.getValue());
                }
                return node;
            }

            /** Records the position of the value at {@code from} alone, at {@code to}. */
            void place(String from, String to) {
                document.positions().at(from).ifPresent(position -> expanded.put(to, position));
            }
        }

        /** The expanded suite document. */
        YamlDocument suiteDocument(YamlDocument document) {
            var scope = new Scope(document, origin, warnings, List.of());
            var root = suite(scope, document.root(), "", "");
            return new YamlDocument(root, new SourceIndex(scope.expanded()));
        }

        /** The suite at {@code from}, its requests and its sub-suites' expanded, placed at {@code to}. */
        private Object suite(Scope scope, Object node, String from, String to) {
            if (!(node instanceof Map<?, ?> suite)) {
                return scope.keep(node, from, to);
            }
            scope.place(from, to);
            var result = new LinkedHashMap<String, Object>();
            for (var entry : suite.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var token = "/" + JacksonUtils.pointerToken(key);
                var value = entry.getValue();
                result.put(
                        key,
                        switch (key) {
                            case SuiteKeys.REQUESTS -> list(scope, value, from + token, to + token, SuiteKeys.REQUESTS);
                            case SuiteKeys.SUB_SUITES -> subSuites(scope, value, from + token, to + token);
                            default -> scope.keep(value, from + token, to + token);
                        });
            }
            return result;
        }

        /** Each sub-suite of the list at {@code from}, expanded. */
        private Object subSuites(Scope scope, Object node, String from, String to) {
            if (!(node instanceof List<?> list)) {
                return scope.keep(node, from, to);
            }
            scope.place(from, to);
            var result = new ArrayList<>(list.size());
            for (var i = 0; i < list.size(); i++) {
                result.add(suite(scope, list.get(i), from + "/" + i, to + "/" + i));
            }
            return result;
        }

        /**
         * The list of the kind {@code kind} at {@code from}, each call replaced by its template's items, and
         * for {@code requests} the {@code assertions} of each of its own requests expanded.
         */
        private Object list(Scope scope, Object node, String from, String to, String kind) {
            if (!(node instanceof List<?> list) || !holdsCall(list, kind)) {
                return scope.keep(node, from, to);
            }
            scope.place(from, to);
            var result = new ArrayList<>();
            for (var i = 0; i < list.size(); i++) {
                var item = list.get(i);
                var itemFrom = from + "/" + i;
                var itemTo = to + "/" + result.size();
                if (isCall(item)) {
                    splice(scope, (Map<?, ?>) item, itemFrom, to, kind, result);
                } else if (SuiteKeys.REQUESTS.equals(kind)) {
                    result.add(request(scope, item, itemFrom, itemTo));
                } else {
                    result.add(scope.keep(item, itemFrom, itemTo));
                }
            }
            return result;
        }

        /** The request at {@code from}, the calls in its {@code responseActions.assertions} expanded. */
        private Object request(Scope scope, Object node, String from, String to) {
            if (!assertionsCallTemplate(node)) {
                return scope.keep(node, from, to);
            }
            scope.place(from, to);
            var result = new LinkedHashMap<String, Object>();
            for (var entry : ((Map<?, ?>) node).entrySet()) {
                var key = String.valueOf(entry.getKey());
                var token = "/" + JacksonUtils.pointerToken(key);
                result.put(
                        key,
                        SuiteKeys.RESPONSE_ACTIONS.equals(key)
                                ? responseActions(scope, (Map<?, ?>) entry.getValue(), from + token, to + token)
                                : scope.keep(entry.getValue(), from + token, to + token));
            }
            return result;
        }

        /** A request's {@code responseActions} at {@code from}, the calls in its {@code assertions} expanded. */
        private Object responseActions(Scope scope, Map<?, ?> actions, String from, String to) {
            scope.place(from, to);
            var result = new LinkedHashMap<String, Object>();
            for (var entry : actions.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var token = "/" + JacksonUtils.pointerToken(key);
                result.put(
                        key,
                        SuiteKeys.ASSERTIONS.equals(key)
                                ? list(scope, entry.getValue(), from + token, to + token, SuiteKeys.ASSERTIONS)
                                : scope.keep(entry.getValue(), from + token, to + token));
            }
            return result;
        }

        /**
         * Appends the items of the template {@code call} uses to {@code result}, placing their values.
         *
         * @param scope the document the call stands in
         * @param call the call
         * @param callPointer its pointer in that document
         * @param listPointer the pointer, in the expanded document, of the list it stands in
         * @param list the kind of list it stands in: {@code requests} or {@code assertions}
         * @param result the expanded list, appended to
         */
        private void splice(
                Scope scope, Map<?, ?> call, String callPointer, String listPointer, String list, List<Object> result) {
            var templatePointer = callPointer + "/" + SuiteKeys.TEMPLATE;
            if (!(call.get(SuiteKeys.TEMPLATE) instanceof String name)) {
                throw at(scope, templatePointer, "'" + SuiteKeys.TEMPLATE + "' must name a template, as a string");
            }
            var callSiteKeys = new LinkedHashMap<String, Object>();
            for (var entry : call.entrySet()) {
                var named = String.valueOf(entry.getKey());
                if (!SuiteKeys.TEMPLATE.equals(named) && !SuiteKeys.ARGS.equals(named)) {
                    callSiteKeys.put(named, entry.getValue());
                }
            }
            checkName(scope, name, templatePointer);
            if (scope.chain().contains(name)) {
                var chain = new ArrayList<>(scope.chain());
                chain.add(name);
                throw at(scope, templatePointer, "'" + name + "' uses itself: " + String.join(" → ", chain));
            }
            var template = found(scope, name, callPointer, templatePointer);
            // Per call, never cached: whether a kind fits depends on the list the call stands in.
            if (!list.equals(template.kind())) {
                throw at(
                        scope,
                        templatePointer,
                        "'" + name + "' holds " + template.kind() + ", used in "
                                + (SuiteKeys.ASSERTIONS.equals(list) ? "an " : "a ") + list + " list");
            }
            var instance = instantiate(scope, template, name, call, callPointer);
            if (holdsCall(instance.items(), list)) {
                instance = nestedExpanded(scope, instance, name, list);
            }
            if (!callSiteKeys.isEmpty()) {
                instance = merged(scope, instance, name, callSiteKeys, callPointer, list);
            }
            count(scope, instance.items().size(), templatePointer);
            var base = result.size();
            result.addAll(instance.items());
            for (var entry : instance.positions().entrySet()) {
                var rest = entry.getKey().substring(1);
                var end = rest.indexOf('/');
                var index = Integer.parseInt(end < 0 ? rest : rest.substring(0, end));
                var tail = end < 0 ? "" : rest.substring(end);
                scope.expanded().put(listPointer + "/" + (base + index) + tail, entry.getValue());
            }
        }

        /**
         * The items {@code call} expands into: the call's args checked and resolved, and the template's list
         * substituted with them, each value placed as {@link #expand} says.
         *
         * @param scope the document the call stands in
         * @param template the template the call uses, checked
         * @param name the template's name
         * @param call the call
         * @param callPointer the call's pointer in that document
         * @return the items and their positions
         */
        private TemplateSubstituter.Substituted instantiate(
                Scope scope, Template template, String name, Map<?, ?> call, String callPointer) {
            var given = givenArgs(scope, template, name, call, callPointer);
            return new TemplateSubstituter(scope.caller(), template, name, given, callPointer).substitute();
        }

        /**
         * {@code instance}, the substituted list of the template {@code name}, with every call in it expanded
         * by the rules of {@link #expand}, nested calls being looked up in the same source and counted toward
         * the same total.
         *
         * @param scope the document the call that substituted it stands in
         * @param instance the substituted list and its positions, relative to the list
         * @param name the name of the template it is a list of, the innermost of the chain being expanded
         * @param kind the template's kind
         * @return the list with its calls expanded, and its positions
         * @throws BratException as {@link #expand} says for a nested call, and if a nested call names a
         *         template of the chain being expanded around it
         */
        private TemplateSubstituter.Substituted nestedExpanded(
                Scope scope, TemplateSubstituter.Substituted instance, String name, String kind) {
            var chain = new ArrayList<>(scope.chain());
            chain.add(name);
            var document = new YamlDocument(instance.items(), new SourceIndex(instance.positions()));
            var inner = new Scope(document, origin, warnings, List.copyOf(chain));
            var items = (List<?>) list(inner, instance.items(), "", "", kind);
            inner.expanded().remove("");
            return new TemplateSubstituter.Substituted(new ArrayList<>(items), inner.expanded());
        }

        /**
         * {@code instance} with {@code callSiteKeys} merged over its one item, as {@link #expand} says.
         *
         * @param scope the document the call stands in
         * @param instance what the call expands into, nested calls expanded, and its positions
         * @param name the template's name
         * @param callSiteKeys the call's keys other than {@code template} and {@code args}, in its order; not
         *        empty
         * @param callPointer the call's pointer in that document
         * @param list the kind of list the call stands in, which decides the discriminated positions
         * @return the one merged item and its positions
         * @throws BratException at the first call-site key, if {@code instance} holds no item or several
         */
        private TemplateSubstituter.Substituted merged(
                Scope scope,
                TemplateSubstituter.Substituted instance,
                String name,
                Map<String, Object> callSiteKeys,
                String callPointer,
                String list) {
            var items = instance.items();
            if (items.size() != 1) {
                var key = callSiteKeys.keySet().iterator().next();
                var item = SuiteKeys.ASSERTIONS.equals(list) ? "assertion" : "request";
                throw at(
                        scope,
                        callPointer + "/" + JacksonUtils.pointerToken(key),
                        "'" + key + "' beside '" + SuiteKeys.TEMPLATE + "' needs a template of one " + item + ", and '"
                                + name + "' expands to " + items.size());
            }
            var merged = MergePatchUtils.merge(
                    items.getFirst(),
                    callSiteKeys,
                    SuiteKeys.ASSERTIONS.equals(list) ? ASSERTION_DISCRIMINATORS : REQUEST_DISCRIMINATORS);
            var positions = new LinkedHashMap<String, SourcePosition>();
            for (var entry : merged.origins().entrySet()) {
                var pointer = entry.getKey();
                var position = entry.getValue() == MergePatchUtils.Side.PATCH
                        ? scope.document().positions().at(callPointer + pointer)
                        : Optional.ofNullable(instance.positions().get("/0" + pointer));
                position.ifPresent(found -> positions.put("/0" + pointer, found));
            }
            var result = new ArrayList<Object>();
            result.add(merged.value());
            return new TemplateSubstituter.Substituted(result, positions);
        }

        /**
         * Adds {@code items} to the total spliced so far.
         *
         * @param scope the document the call stands in
         * @param items how many items a call splices
         * @param templatePointer the pointer of the call's {@code template} key, where passing the limit is
         *        reported
         * @throws BratException if the total passes {@link #MAX_SPLICED}
         */
        private void count(Scope scope, int items, String templatePointer) {
            splicedItems += items;
            if (splicedItems > MAX_SPLICED) {
                throw at(
                        scope,
                        templatePointer,
                        "The suite document expands into more than the " + MAX_SPLICED + " permitted template items");
            }
        }

        /**
         * The args {@code call} gives, checked against what {@code template} declares.
         *
         * @return each given arg's value by name, in the order the call wrote them
         */
        private Map<String, Object> givenArgs(
                Scope scope, Template template, String name, Map<?, ?> call, String callPointer) {
            var argsPointer = callPointer + "/" + SuiteKeys.ARGS;
            var result = new LinkedHashMap<String, Object>();
            if (call.containsKey(SuiteKeys.ARGS)) {
                if (!(call.get(SuiteKeys.ARGS) instanceof Map<?, ?> args)) {
                    throw at(
                            scope,
                            argsPointer,
                            "'" + SuiteKeys.ARGS + "' must be a mapping from each arg's name to its value");
                }
                for (var entry : args.entrySet()) {
                    var arg = String.valueOf(entry.getKey());
                    var pointer = argsPointer + "/" + JacksonUtils.pointerToken(arg);
                    if (!template.args().containsKey(arg)) {
                        throw at(
                                scope,
                                pointer,
                                "'" + arg + "' is not an arg of '" + name + "', which declares "
                                        + (template.args().isEmpty()
                                                ? "none"
                                                : String.join(
                                                        ", ", template.args().keySet())));
                    }
                    if (entry.getValue() == RemoveMarker.INSTANCE) {
                        throw at(scope, pointer, "An arg cannot be '" + RemoveMarker.TAG + "'");
                    }
                    var unquoted = YamlTreeUtils.first(entry.getValue(), UnquotedPlaceholder.class::isInstance);
                    if (unquoted.isPresent()) {
                        throw LoaderErrors.notATemplate(
                                origin,
                                scope.document(),
                                pointer + unquoted.get().pointer(),
                                String.valueOf(unquoted.get().value()));
                    }
                    result.put(arg, entry.getValue());
                }
            }
            var missing = new ArrayList<String>();
            for (var entry : template.args().entrySet()) {
                if (entry.getValue().required() && !result.containsKey(entry.getKey())) {
                    missing.add("'" + entry.getKey() + "'");
                }
            }
            if (!missing.isEmpty()) {
                throw at(
                        scope,
                        callPointer + "/" + SuiteKeys.TEMPLATE,
                        "'" + name + "' requires " + String.join(", ", missing) + ", which the call does not give");
            }
            return result;
        }

        /** The template called {@code name}, found and checked the first time, as found after that. */
        private Template found(Scope scope, String name, String callPointer, String templatePointer) {
            var known = found.get(name);
            if (known != null) {
                return known;
            }
            var source = templates.find(name).orElseThrow(() -> at(scope, templatePointer, notFound(name)));
            log.debug("Template '{}' is {}", name, source.origin());
            var callPosition = scope.document().positions().at(callPointer);
            YamlDocument composed;
            try {
                composed = YamlComposer.compose(source.content(), YamlLimits.TEMPLATE);
            } catch (BratException e) {
                var usedAt = callPosition
                        .map(position -> ", " + USED + " at " + position.render(origin, source.origin()))
                        .orElse("");
                throw new BratException(source.origin() + ": " + e.getMessage() + usedAt, e);
            }
            var template = checked(name, source.origin(), composed, callPosition);
            found.put(name, template);
            return template;
        }

        /**
         * {@code composed}, checked for everything that does not depend on where it is used: its keys, its
         * one kind, its args declaration, and that kind's content and placeholders. Errors are placed in the
         * template, used at {@code callPosition}; an unused arg is warned about here, once per template.
         */
        private Template checked(
                String name, String templateOrigin, YamlDocument composed, Optional<SourcePosition> callPosition) {
            var placedIndex = new LinkedHashMap<String, SourcePosition>();
            for (var entry : composed.positions().asMap().entrySet()) {
                placedIndex.put(entry.getKey(), placed(entry.getValue(), templateOrigin, callPosition));
            }
            var inTemplate = new YamlDocument(composed.root(), new SourceIndex(placedIndex), composed.writtenNulls());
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
            var args = root.containsKey(SuiteKeys.ARGS)
                    ? declaredArgs(root.get(SuiteKeys.ARGS), inTemplate)
                    : Map.<String, Declared>of();
            if (!SPLICED_KINDS.contains(kind)) {
                return new Template(
                        composed, new TreeMap<>(composed.positions().asMap()), templateOrigin, kind, args, List.of());
            }
            var listPointer = "/" + kind;
            if (!(root.get(kind) instanceof List<?> items)) {
                throw LoaderErrors.at(origin, inTemplate, listPointer, "'" + kind + "' in a template must be a list");
            }
            checkPlaceholders(name, kind, items, args, inTemplate);
            return new Template(
                    composed, new TreeMap<>(composed.positions().asMap()), templateOrigin, kind, args, items);
        }

        /**
         * The args a template's {@code args} declares, checked as {@link #expand} says.
         *
         * @param declaration the value of the template's {@code args}
         * @param inTemplate the template document, its positions placed
         * @return each arg by name, in the order written
         */
        private Map<String, Declared> declaredArgs(Object declaration, YamlDocument inTemplate) {
            var argsPointer = "/" + SuiteKeys.ARGS;
            if (!(declaration instanceof Map<?, ?> declared)) {
                throw LoaderErrors.at(
                        origin,
                        inTemplate,
                        argsPointer,
                        "'" + SuiteKeys.ARGS + "' in a template must be a mapping from each arg's name to its default");
            }
            var result = new LinkedHashMap<String, Declared>();
            for (var entry : declared.entrySet()) {
                var name = String.valueOf(entry.getKey());
                var pointer = argsPointer + "/" + JacksonUtils.pointerToken(name);
                var fallback = entry.getValue();
                if (!Placeholders.NAME.matcher(name).matches()) {
                    throw LoaderErrors.at(
                            origin,
                            inTemplate,
                            pointer,
                            "'" + name + "' is not a valid arg name: it must match " + Placeholders.NAME.pattern());
                }
                if (inTemplate.writtenNulls().contains(pointer)) {
                    throw LoaderErrors.at(
                            origin,
                            inTemplate,
                            pointer,
                            "The default of '" + name + "' is written as a null: leave it empty ('" + name
                                    + ":') for a required arg");
                }
                if (fallback == RemoveMarker.INSTANCE) {
                    throw LoaderErrors.at(
                            origin, inTemplate, pointer, "'" + name + "' cannot default to '" + RemoveMarker.TAG + "'");
                }
                result.put(name, new Declared(fallback == null, fallback));
            }
            for (var entry : result.entrySet()) {
                if (entry.getValue().required()) {
                    continue;
                }
                var pointer = argsPointer + "/" + JacksonUtils.pointerToken(entry.getKey());
                rejectUnquoted(entry.getValue().fallback(), pointer, inTemplate);
                for (var string : stringsIn(entry.getValue().fallback(), pointer)) {
                    for (var placeholder : Placeholders.scan(string.text())) {
                        var arg = placeholder.named() ? result.get(placeholder.content()) : null;
                        if (arg == null) {
                            throw LoaderErrors.at(origin, inTemplate, string.pointer(), namesNoArg(placeholder));
                        }
                        if (!arg.required()) {
                            throw LoaderErrors.at(
                                    origin,
                                    inTemplate,
                                    string.pointer(),
                                    "'" + placeholder.written() + "' in the default of '" + entry.getKey()
                                            + "' names an arg with a default of its own: a default may use"
                                            + " required args only");
                        }
                    }
                }
            }
            return result;
        }

        /** Rejects the first unquoted placeholder in {@code node}, a part of a template, saying it must be quoted. */
        private void rejectUnquoted(Object node, String pointer, YamlDocument inTemplate) {
            var unquoted = YamlTreeUtils.first(node, UnquotedPlaceholder.class::isInstance);
            if (unquoted.isPresent()) {
                var written = String.valueOf(unquoted.get().value());
                throw LoaderErrors.at(
                        origin,
                        inTemplate,
                        pointer + unquoted.get().pointer(),
                        "\"" + written + "\" must be quoted: unquoted, YAML reads " + written + " as a mapping");
            }
        }

        /** The message for a placeholder that names nothing, or names no declared arg. */
        private static String namesNoArg(Placeholders.Placeholder placeholder) {
            return placeholder.named()
                    ? "'" + placeholder.written() + "' names no arg the template declares"
                    : "'" + placeholder.written() + "' is not a placeholder name: one matches "
                            + Placeholders.NAME.pattern();
        }

        /**
         * Checks what a template's list holds that is wrong whatever the call: unquoted placeholders,
         * placeholders naming nothing or no declared arg, and args written as {@code ${…}} tokens; then warns
         * about each declared arg nothing uses.
         *
         * @param name the template's name
         * @param kind the template's kind
         * @param items the template's list
         * @param args the args it declares
         * @param inTemplate the template document, its positions placed
         */
        private void checkPlaceholders(
                String name, String kind, List<?> items, Map<String, Declared> args, YamlDocument inTemplate) {
            var listPointer = "/" + kind;
            rejectUnquoted(items, listPointer, inTemplate);
            var used = new HashSet<String>();
            for (var string : stringsIn(items, listPointer)) {
                for (var placeholder : Placeholders.scan(string.text())) {
                    if (!placeholder.named() || !args.containsKey(placeholder.content())) {
                        throw LoaderErrors.at(origin, inTemplate, string.pointer(), namesNoArg(placeholder));
                    }
                    used.add(placeholder.content());
                }
                var token = argWrittenAsToken(string.text(), args.keySet());
                if (token.isPresent()) {
                    throw LoaderErrors.at(
                            origin,
                            inTemplate,
                            string.pointer(),
                            "'" + token.get() + "' is written as a ${…} token: template args are written {{"
                                    + token.get() + "}}");
                }
            }
            for (var declared : args.values()) {
                for (var string : stringsIn(declared.fallback(), "")) {
                    for (var placeholder : Placeholders.scan(string.text())) {
                        used.add(placeholder.content());
                    }
                }
            }
            for (var arg : args.keySet()) {
                if (!used.contains(arg)) {
                    warnings.accept(LoaderErrors.placed(
                            origin,
                            inTemplate,
                            "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(arg),
                            "Template '" + name + "' declares '" + arg + "', which nothing in it uses"));
                }
            }
        }

        /** Rejects a name a source must never be asked for, as {@link TemplateSource} defines one. */
        private void checkName(Scope scope, String name, String templatePointer) {
            for (var extension : TEMPLATE_EXTENSIONS) {
                if (name.endsWith(extension)) {
                    throw at(
                            scope,
                            templatePointer,
                            invalid(
                                    name,
                                    "write it without '" + extension + "', as '"
                                            + name.substring(0, name.length() - extension.length()) + "'"));
                }
            }
            if (name.contains("\\") || name.contains(":")) {
                throw at(scope, templatePointer, invalid(name, "it may hold neither '\\' nor ':'"));
            }
            for (var segment : name.split("/", -1)) {
                if (segment.isEmpty()) {
                    throw at(
                            scope,
                            templatePointer,
                            invalid(name, "it has an empty part between, before or after a '/'"));
                }
                if (".".equals(segment) || "..".equals(segment)) {
                    throw at(scope, templatePointer, invalid(name, "no part of it may be '.' or '..'"));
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

        /** An error about the document of {@code scope} at {@code pointer}. */
        private BratException at(Scope scope, String pointer, String message) {
            return LoaderErrors.at(origin, scope.document(), pointer, message);
        }
    }

    /**
     * The arg a {@code ${…}} token in {@code text} names as if it were a variable: {@code ${args.x}} for any
     * {@code x}, or {@code ${x}} and {@code ${x:-…}} for an {@code x} among {@code declared}. The tokens are
     * those {@link TokenScanner#tokensIn(String)} finds, each judged by its own text, and then the tokens
     * nested inside it, found the same way in what stands between its braces — so {@code ${user}} as a
     * function's argument is found too.
     *
     * @param text the string; must not be {@code null}
     * @param declared the names of the template's args; must not be {@code null}
     * @return the first such name, left to right; empty when there is none
     */
    private static Optional<String> argWrittenAsToken(String text, Set<String> declared) {
        for (var token : TokenScanner.tokensIn(text)) {
            var inside = token.text().substring(2, token.text().length() - 1);
            var asArgs = ARGS_TOKEN.matcher(inside);
            if (asArgs.lookingAt()) {
                return Optional.of(asArgs.group(1));
            }
            var asVariable = VARIABLE_TOKEN.matcher(inside);
            if (asVariable.matches() && declared.contains(asVariable.group(1))) {
                return Optional.of(asVariable.group(1));
            }
            var nested = argWrittenAsToken(inside, declared);
            if (nested.isPresent()) {
                return nested;
            }
        }
        return Optional.empty();
    }

    /**
     * {@code position}, in the template at {@code templateOrigin}, used at {@code call}: one step
     * {@value #USED} at the call itself, then the steps of the call's own chain, so a call that stands in a
     * template adds each call around it, innermost first.
     */
    static SourcePosition placed(SourcePosition position, String templateOrigin, Optional<SourcePosition> call) {
        var inFile = position.inFile(templateOrigin);
        if (call.isEmpty()) {
            return inFile;
        }
        var at = call.get();
        var result = inFile.via(USED, new SourcePosition(at.file(), at.line(), at.column(), List.of()));
        for (var step : at.via()) {
            result = result.via(step.relation(), step.position());
        }
        return result;
    }

    /**
     * The entries of {@code index} at {@code pointer} and under it: the positions of a value and of
     * everything it holds.
     *
     * @param index positions sorted by pointer; must not be {@code null}
     * @param pointer a JSON Pointer, {@code ""} for the root; must not be {@code null}
     * @return the entry at {@code pointer}, if any, then every entry whose pointer starts with
     *         {@code pointer/}, in pointer order — never one that merely shares a prefix, as {@code /a/10} with
     *         {@code /a/1}; a new map, never {@code null}
     */
    static Map<String, SourcePosition> subtree(NavigableMap<String, SourcePosition> index, String pointer) {
        var result = new LinkedHashMap<String, SourcePosition>();
        var own = index.get(pointer);
        if (own != null) {
            result.put(pointer, own);
        }
        // '0' follows '/', so this range holds exactly the pointers that start with pointer + "/".
        result.putAll(index.subMap(pointer + "/", true, pointer + "0", false));
        return result;
    }

    /** Whether {@code item} of a list of requests is a template call. */
    private static boolean isCall(Object item) {
        return item instanceof Map<?, ?> map && map.containsKey(SuiteKeys.TEMPLATE);
    }

    /**
     * Whether {@code items}, a substituted template list of the kind {@code list}, holds a call: one of its
     * items, or for {@code requests} a call in one of its requests' {@code assertions}.
     */
    private static boolean holdsCall(List<?> items, String list) {
        for (var item : items) {
            if (isCall(item) || SuiteKeys.REQUESTS.equals(list) && assertionsCallTemplate(item)) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code request} holds a template call in its {@code responseActions.assertions}. */
    private static boolean assertionsCallTemplate(Object request) {
        return request instanceof Map<?, ?> map
                && map.get(SuiteKeys.RESPONSE_ACTIONS) instanceof Map<?, ?> actions
                && actions.get(SuiteKeys.ASSERTIONS) instanceof List<?> assertions
                && assertions.stream().anyMatch(TemplateExpander::isCall);
    }

    /**
     * Whether a suite, or a suite under it, holds a template call in its {@code requests}, or in the
     * {@code assertions} of one of them.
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
                if (isCall(request) || assertionsCallTemplate(request)) {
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
