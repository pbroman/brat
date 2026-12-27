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

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.TokenScanner;
import dev.pbroman.brat.core.util.JacksonUtils;
import lombok.extern.slf4j.Slf4j;

import static dev.pbroman.brat.core.util.Constants.CASE_NAME_CLOSE;
import static dev.pbroman.brat.core.util.Constants.CASE_NAME_OPEN;
import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;
import static dev.pbroman.brat.core.util.Constants.TEMPLATE_EXTENSIONS;

/**
 * Expands the template calls in a suite document: finds each template its source holds, and splices the
 * template's content in where the call was written, so that binding sees ordinary requests.
 */
@Slf4j
final class TemplateExpander {

    /** The relation a value's position names when it came from a template: {@code used at <call>}. */
    static final String USED = "used";

    /**
     * How the relation a value's position names when it came through a case begins: {@code in case '<name>'
     * at <case>}.
     */
    static final String IN_CASE = "in case";

    /** The template kinds, each the key a template document holds its content under. */
    static final List<String> KINDS =
            List.of(SuiteKeys.REQUESTS, SuiteKeys.ASSERTIONS, SuiteKeys.CASES, SuiteKeys.SUB_SUITES);

    /** The kinds of list whose items, and whose calls, may hold {@code cases}. */
    private static final List<String> TAKE_CASES = List.of(SuiteKeys.REQUESTS, SuiteKeys.SUB_SUITES);

    /** The most values one document's expansion may produce, counted as {@link #expand} says. */
    static final int MAX_VALUES = 1_000_000;

    /** The most calls deep a template call may stand, the call in the suite counting as the first. */
    static final int MAX_DEPTH = 32;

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

    /**
     * The discriminated positions of a suite, for laying call-site keys or a case's keys over one: where a patch
     * naming the discriminator replaces the object whole rather than merging into it.
     */
    static final Map<String, String> SUITE_DISCRIMINATORS = Map.of(
            "/" + SuiteKeys.AUTH, SuiteKeys.TYPE,
            "/" + SuiteKeys.SKIP_CONDITION, SuiteKeys.FUNC);

    /**
     * The union positions of a request or a suite, for laying call-site keys or a case's keys over one: its
     * {@code tags}, which a call or a case adds to, so one field behaves the same in a merge as down the tree.
     */
    static final Set<String> TAG_UNIONS = Set.of("/" + SuiteKeys.TAGS);

    /** The error for a call's or a case's {@code args} that is not a mapping. */
    private static final String ARGS_NOT_A_MAPPING =
            "'" + SuiteKeys.ARGS + "' must be a mapping from each arg's name to its value";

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
     * Returns {@code document} with every template call in it expanded, its templates including no files: as
     * {@link #expand(YamlDocument, TemplateSource, IncludeSource, String, Consumer)} does with
     * {@link IncludeSource#NONE}.
     *
     * @param document the composed suite document; must not be {@code null}
     * @param templates where templates are found; must not be {@code null}
     * @param origin what to call the document in an error, or {@code null}
     * @param warnings what each warning is passed to; must not be {@code null}
     * @return the document with its template calls expanded; never {@code null}
     * @throws BratException in every case the longer form does
     */
    static YamlDocument expand(
            YamlDocument document, TemplateSource templates, String origin, Consumer<String> warnings) {
        return expand(document, templates, IncludeSource.NONE, origin, warnings);
    }

    /**
     * Returns {@code document} with every template call in it expanded.
     * <p>
     * <strong>What a call is.</strong> An item that is a mapping holding the key {@code template}, in a list
     * a template can be spliced into: a {@code requests} list or a {@code subSuites} list — the root suite's,
     * or that of a suite reached through {@code subSuites} at any depth — or the {@code assertions} list under
     * a request's {@code responseActions}, for any request of such a {@code requests} list. A {@code template} key
     * anywhere else is not looked at, and binding rejects it as an unknown key. A call holds
     * {@code template}, optionally {@code args}, and optionally other keys: its <em>call-site keys</em>.
     * Its {@code template} is a string naming the template, valid as {@link TemplateSource} says a name must
     * be; its {@code args}, a mapping giving a value to some of the args the template declares.
     * <p>
     * <strong>Finding the template.</strong> The name is looked up in {@code templates}, at most once per
     * call of this method however many calls use it, at whatever depth, and the origin it was found at is
     * logged at DEBUG. The template document is composed by {@link YamlComposer} within
     * {@link YamlLimits#TEMPLATE}, its {@code !include}s read by {@code includes}, and must be a mapping whose keys
     * are among {@code args} and the kinds {@value SuiteKeys#REQUESTS}, {@value SuiteKeys#ASSERTIONS},
     * {@value SuiteKeys#CASES} and {@value SuiteKeys#SUB_SUITES}, with exactly one kind. Its kind must be the list
     * the call stands in — {@code requests} in a {@code requests} list, {@code subSuites} in a {@code subSuites}
     * list, {@code assertions} in an {@code assertions} list — and hold a list, which may be empty.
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
     * — a mapping, a list, a pattern, a number, a boolean, {@code null} or text — as a copy. A placeholder inside a
     * longer string, or in a key whole or in part, is replaced by the value as text: text as it is, a number
     * in plain notation with its scale kept ({@code 9.90} stays {@code 9.90}, {@code 1e3} becomes
     * {@code 1000}), a boolean as {@code true} or {@code false}. An arg's value
     * is never scanned in turn, so a {@code {{x}}} in a value the call gives is inserted as written. Each
     * call is substituted apart, so the cached template is never changed. A call's own call-site keys are not
     * substituted: a placeholder in them is sent as written.
     * <p>
     * <strong>Nesting, outside in.</strong> Once substituted, the template's list is searched for calls as
     * the suite is — in a {@code requests} template, its requests and their {@code assertions}; in a
     * {@code subSuites} template, its suites as the root suite is, at any depth; in an {@code assertions}
     * template, its assertions — and each is expanded by these same rules before this call is spliced, so a
     * nested call's name, args and call-site keys may come from this call's placeholders: a name built from an
     * arg is checked, looked up and cycle-checked as the name it substitutes to. A nested call is an error if
     * its name is that of a call it stands inside, its own
     * caller's included: the chain of names from the outermost call down may hold no name twice. A name
     * used twice side by side, or in two separate branches, is no cycle. A call may stand at most
     * {@value #MAX_DEPTH} calls deep, counting a call in the suite as the first and each call it stands inside
     * as one more: a call deeper than that is an error, whatever the names.
     * <p>
     * <strong>Call-site keys</strong> are laid over what the call expands into, nested calls included,
     * which must then be exactly one item: a call with call-site keys whose template, expanded, gives none or
     * several is an error. They are merged by {@link MergePatchUtils#merge} over that item, at the
     * discriminated positions {@link #REQUEST_DISCRIMINATORS} for a request, {@link #SUITE_DISCRIMINATORS} for
     * a sub-suite and {@link #ASSERTION_DISCRIMINATORS} for an assertion, and at the union positions
     * {@link #TAG_UNIONS} for a request or a sub-suite — so a map merges key by key, a list or a scalar
     * replaces ({@code requests} and {@code subSuites} included) except {@code tags}, which a call adds to:
     * the template's tags, then each of the call's the template does not have. {@code !remove} deletes —
     * {@code tags: !remove} the template's tags with them — a {@code !remove} that finds nothing stays in the
     * item for a later merge, and an {@code auth}, {@code skipCondition}, poll {@code condition} or assertion
     * that names its {@code type} or {@code func} replaces the template's whole. The merge comes after
     * substitution and after nesting.
     * <p>
     * <strong>Splicing.</strong> The call is replaced by the items of the template's list, substituted,
     * nested calls expanded and call-site keys merged, in their order; a template whose list is empty removes
     * the call. The items around it keep their order.
     * <p>
     * <strong>Cases.</strong> A request holding the key {@code cases}, in a {@code requests} list where calls
     * are expanded, and a {@code requests} call holding it, are each replaced by one request per case, in the
     * cases' order; a sub-suite holding it, in a {@code subSuites} list where calls are expanded, and a
     * {@code subSuites} call holding it, by one sub-suite per case. What is said below of a request holds for
     * such a sub-suite alike. {@code cases} is a list, not empty, of mappings. A case holds {@code name} — text,
     * not blank, with no {@code /}, and unlike the name of every case before it in the list — and optionally
     * {@code args}, a mapping, and other keys: its <em>case keys</em>, any the request may hold but
     * {@code cases} and {@code template}. The root suite cannot hold {@code cases}, and an {@code assertions}
     * call cannot.
     * <ul>
     *   <li><strong>A request in the suite</strong>, without its {@code cases}, is a template whose args are
     *       the names its cases' {@code args} give, each one required: for each case it is checked and
     *       substituted as a template's list is, with that case's {@code args}. So every placeholder in it
     *       must be given by every case, and an arg a case gives that no placeholder in it uses is an
     *       error. For a sub-suite this covers everything in it, the {@code cases} of its requests and
     *       sub-suites included.</li>
     *   <li><strong>A request in a template's list</strong> has the template's placeholders, substituted with
     *       the rest of the list; a case there takes no {@code args}, and changes the request with its case
     *       keys only. So does a request, a sub-suite or a call holding {@code cases} anywhere in a sub-suite
     *       a case makes, which is a template's list in this sense.</li>
     *   <li><strong>A call</strong>, for each case, gets the call's {@code args} with the case's laid over
     *       them key by key; with those the template is substituted, its nested calls are expanded and its
     *       items counted — exactly one is required — and the call-site keys are merged.</li>
     * </ul>
     * Then the case keys are merged over the request as call-site keys are — at
     * {@link #REQUEST_DISCRIMINATORS} for a request, {@link #SUITE_DISCRIMINATORS} for a sub-suite, and at
     * {@link #TAG_UNIONS} for both, so a case's {@code tags} add to the request's — a
     * {@code !remove} that finds nothing being kept for a later merge, so one in a case's {@code defaults}
     * reaches the defaults the sub-suite inherits; and the request is named {@code <name> [<case>]},
     * {@code <name>} its name so far, which must be text. A sub-suite is then expanded as a template's list
     * is: the calls in it, those its case's keys brought included, and the requests and sub-suites with cases
     * in it. A case's own {@code args} substitute the request or the template only: the case's keys and the
     * values of its {@code args} are not substituted with them. Each request a case makes is spliced, and
     * its values count toward the total below, as those of a call's substitution do.
     * <p>
     * <strong>Shared case sets.</strong> An item of a {@code cases} list holding {@code template} is a call of
     * a template of the kind {@code cases}: a shared case set. Before the rules above, each is replaced in
     * place by the set's cases, substituted with the call's {@code args}, the calls in the set's own list
     * expanded the same way, the set's substituted list counting toward the total below; the rules above
     * then apply to the spliced list as if it had been written there. Such a call holds {@code template} and
     * {@code args} only, and so does a call in a set's list; a case in a set holds {@code name} and
     * {@code args} only. An
     * arg a case from a set gives that no placeholder of the request uses, or that the template a call with
     * cases uses does not declare, is ignored. A spliced case's values are placed as a template's are, in the
     * set's file, {@value #USED} at the call. A set cannot be used in the {@code cases} of a request or a call
     * in a template's list, where a case takes no {@code args}.
     * <p>
     * <strong>Size.</strong> One call of this method may produce at most {@value #MAX_VALUES} values. A value
     * is a mapping, a list or a scalar; a key is not one, and a pattern counts as what it holds. What counts is
     * what substitution produces: for each call, the template's list substituted for it, and for each case, the
     * request or sub-suite substituted or
     * copied for it, and for each shared case set's call, the set's list — every value in them, the values an
     * arg puts in place of a whole-value placeholder included, each counted once, as it is produced. So an arg
     * whose value is 1,000 values — a list and its 999 items — put in 1,000 places adds 1,000,000. Nothing
     * else counts: not the document's own values, not the merge of call-site or case keys, and not moving a
     * nested call's items into the list around it, which copies nothing. The value that takes the total past
     * the limit is an error, at the call or case whose substitution produces it, raised before anything after
     * it is produced.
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
     * and the call's, is placed where the call wrote it — the merged item itself at the call. A value of a
     * request a case makes — written in the request, or in the template a call with cases uses — is placed
     * as it would be without cases, with one more step {@value #IN_CASE} {@code '<name>'} at the case's
     * position, in its place among the steps, innermost first: the first step for a request's own cases,
     * right after {@code used at} the call for a call's cases — {@code … line 3, column 5, used at line 12,
     * column 5, in case 'as admin' at line 16, column 9}. A case that came from a shared case set is itself
     * placed in the set, {@value #USED} at the set's call, so that step follows the {@code in case} step:
     * {@code … line 5, column 7, in case 'empty' at …/invalid-usernames.brat-template.yaml line 2, column 5,
     * used at line 10, column 9}. A value a case key gave is placed where the case
     * wrote it, a whole value from a case's {@code args} where the case wrote the arg, and the request's name
     * at the case's {@code name}.
     * <p>
     * <strong>Warnings</strong>, each passed to {@code warnings} as one message naming a file and, where
     * there is one, a position:
     * <ul>
     *   <li>each string of {@code document} itself — a value or a key, anywhere, a call's {@code args} and
     *       call-site keys and a case's keys and {@code args} included — holding a placeholder, named or not,
     *       saying it is sent as written, since placeholders are substituted in a template only; once per
     *       string. Not the strings of a request or a sub-suite holding {@code cases} outside its
     *       {@code cases} list, which are substituted;</li>
     *   <li>a declared arg that neither the template's list nor another arg's default uses, naming the arg
     *       and the template; once per template;</li>
     *   <li>an arg whose value is text holding a function call (<code>${__</code>) and that one call substitutes
     *       in more than one place of its template's list, naming the arg and the count, and saying the
     *       function runs anew in each place and how to send one value: pass it once and read it back from
     *       the response, or fix it in {@code setVars} and pass {@code ${vars.…}}. Once per call and arg, and
     *       per case and arg; with nesting, each call counts only the places of its own template's list.</li>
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
     * @param includes what reads the files a template includes; must not be {@code null}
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
     *         and showing the chain of names, outermost first ({@code a → b → a}); if it stands more than
     *         {@value #MAX_DEPTH} calls deep, naming the limit and showing the chain of names, outermost
     *         first; if args the template requires are not given, naming every one; or if its substitution
     *         takes the total past {@value #MAX_VALUES}, naming the limit. At a case, if its substitution
     *         takes the total past the limit, as for a call. At the call's first call-site key, if the template
     *         expands to no item or to more than one, naming the key, the template and how many items it gives,
     *         and saying call-site keys need a template of one item. At the call's {@code args}, if it is not
     *         a mapping. At an arg, if the template does not declare it, naming it and those the template
     *         declares; if its value is {@code !remove}, saying an arg cannot be; or if it is an unquoted
     *         placeholder, saying this file is not a template.
     *         <strong>In the template</strong>: if the template document is empty or not valid YAML or
     *         exceeds a limit, as {@link YamlComposer} says; if it is not a mapping; if it holds a key that
     *         is neither {@code args} nor a kind, naming it and listing those it may hold; if it holds no
     *         kind, or more than one, naming those it holds; or if its kind's value is not a list. If its
     *         {@code args} is not a mapping; if an arg's name is not
     *         a placeholder name; if a default is written as a null ({@code null}, {@code ~}), saying to
     *         leave it empty for a required arg; if a default is {@code !remove}; if a default holds an
     *         unquoted placeholder, saying it must be quoted; or if a placeholder in a default names nothing,
     *         an arg that has a default, or no declared arg. If its list holds: an unquoted placeholder,
     *         saying it must be quoted; a placeholder naming nothing, or naming no declared arg; or a
     *         {@code ${args.x}}, or a {@code ${x}} naming a declared arg, saying template args are written
     *         {@code {{x}}}. For one call: if a placeholder inside a longer string or in a key has an arg
     *         whose value is a mapping, a list, a pattern or {@code null}, naming the arg and what it holds; if a
     *         placeholder in a key, or inside a {@code ${…}} token, has an arg whose value holds
     *         <code>${</code>, naming the arg and saying such a label must be plain text, the value passed in a
     *         separate arg; or if two keys of one mapping are the same once substituted, naming both as
     *         written. Each of these for a nested call and its template as well.
     *         <strong>For cases</strong>: at the root suite's {@code cases}, saying the root suite runs once and
     *         to put it in {@code subSuites} to run it per case; at an {@code assertions} call's {@code cases},
     *         saying cases make requests or sub-suites. In the document the request, sub-suite or call stands
     *         in: at {@code cases}, if it is not a list, or is empty, saying it needs a case; for a call, if the
     *         template expands to no item or more than one, naming the template and how many. At a case, if
     *         it is not a mapping. At its {@code name}, or at the case when it has none, if the name is
     *         missing, not text or blank, holds {@code /}, or is that of an earlier case, naming it. At a case
     *         key {@code cases} or {@code template}, saying a case cannot hold one. At its {@code args}, if it
     *         is not a mapping, or, in a template's list, if it is there at all, saying values come from the
     *         template's args there. At an arg, if its value is {@code !remove} or an unquoted placeholder,
     *         as for a call's args; for a request, if no placeholder in it uses the arg, naming the arg and
     *         the case; for a call, if the template does not declare it, as for a call's args. At a
     *         placeholder of a request, if a case does not give its arg, naming the placeholder and the first
     *         case that does not. At the call's {@code template} key, if the call and a case together do not
     *         give every arg the template requires, naming every one and the case. At the request, sub-suite
     *         or call, if its name is not text once substituted and merged. And for a request or a sub-suite
     *         in the suite, every check of a template's list.
     *         <strong>For shared case sets</strong>: at a key beside {@code template} in a {@code cases} list,
     *         or in a set's list, naming it and saying a set takes {@code args} only; in a set, at a key of a
     *         case other than {@code name} and {@code args}, naming it and saying an override belongs on a
     *         request's own cases; at the {@code template} key of a set's call in the {@code cases} of a request,
     *         a sub-suite or a call in a template's list, or in a sub-suite a case makes, saying a set gives args
     *         and a case there takes none. A case
     *         spliced from a set is checked as above, its errors placed in the set. Anything {@code templates}
     *         throws propagates as it is
     */
    static YamlDocument expand(
            YamlDocument document,
            TemplateSource templates,
            IncludeSource includes,
            String origin,
            Consumer<String> warnings) {
        if (document.root() instanceof Map<?, ?> root && root.containsKey(SuiteKeys.CASES)) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    "/" + SuiteKeys.CASES,
                    "The root suite runs once, so it takes no '" + SuiteKeys.CASES + "': put it in '"
                            + SuiteKeys.SUB_SUITES + "' to run it once per case");
        }
        if (holdsBraces(document.root())) {
            warnPlaceholders(document, origin, warnings);
        }
        if (!callsTemplate(document.root())) {
            return document;
        }
        return new Walk(templates, includes, origin, warnings).suiteDocument(document);
    }

    /**
     * Passes {@code warnings} one message for each string of {@code document} holding a placeholder.
     *
     * @param document the suite document
     * @param origin what to call it
     * @param warnings what each warning is passed to
     */
    private static void warnPlaceholders(YamlDocument document, String origin, Consumer<String> warnings) {
        for (var string : stringsWarnedAbout(document.root())) {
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
     * The strings of a suite document whose placeholders are sent as written: every string, but those of a
     * request or a sub-suite holding {@code cases} outside its {@code cases} list.
     *
     * @param root the suite document's root
     * @return the strings, each with its pointer, in document order
     */
    private static List<Text> stringsWarnedAbout(Object root) {
        var substituted = new ArrayList<String>();
        requestsWithCases(root, "", substituted);
        var result = new ArrayList<Text>();
        for (var string : stringsIn(root, "")) {
            if (substituted.stream().noneMatch(pointer -> outsideItsCases(string.pointer(), pointer))) {
                result.add(string);
            }
        }
        return result;
    }

    /**
     * Collects the pointer of each request and sub-suite holding {@code cases} in the suite at {@code pointer},
     * and under it.
     */
    private static void requestsWithCases(Object suite, String pointer, List<String> into) {
        if (!(suite instanceof Map<?, ?> map)) {
            return;
        }
        if (map.get(SuiteKeys.REQUESTS) instanceof List<?> requests) {
            for (var i = 0; i < requests.size(); i++) {
                if (holdsCases(requests.get(i))) {
                    into.add(pointer + "/" + SuiteKeys.REQUESTS + "/" + i);
                }
            }
        }
        if (map.get(SuiteKeys.SUB_SUITES) instanceof List<?> subSuites) {
            for (var i = 0; i < subSuites.size(); i++) {
                var subPointer = pointer + "/" + SuiteKeys.SUB_SUITES + "/" + i;
                if (holdsCases(subSuites.get(i))) {
                    into.add(subPointer);
                }
                requestsWithCases(subSuites.get(i), subPointer, into);
            }
        }
    }

    /** Whether {@code pointer} is inside the request at {@code request}, and not inside its {@code cases}. */
    private static boolean outsideItsCases(String pointer, String request) {
        var cases = request + "/" + SuiteKeys.CASES;
        return pointer.startsWith(request + "/") && !pointer.equals(cases) && !pointer.startsWith(cases + "/");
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
        } else if (node instanceof ShapePattern pattern) {
            result.addAll(stringsIn(pattern.content(), pointer));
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
        if (node instanceof ShapePattern pattern) {
            return holdsBraces(pattern.content());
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
     * unplaced, its kind, its args and its list.
     *
     * @param document the composed template document
     * @param positions the document's positions, unplaced, sorted by pointer for lookups by prefix
     * @param origin where it was found
     * @param kind the kind it holds
     * @param args the args it declares, by name in the order written; empty when it declares none
     * @param items the items of its kind's list, placeholders unsubstituted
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
        private final IncludeSource includes;
        private final String origin;
        private final Consumer<String> warnings;
        private final Map<String, Template> found = new HashMap<>();
        /** How many values the substitutions so far have produced. */
        private int producedValues;

        Walk(TemplateSource templates, IncludeSource includes, String origin, Consumer<String> warnings) {
            this.templates = templates;
            this.includes = includes;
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
         * @param inTemplate whether its placeholders are substituted already, as in a template's list or in a
         *        sub-suite a case made, so that a case in it takes no {@code args} and no shared case set
         */
        private record Scope(
                YamlDocument document,
                Caller caller,
                List<String> chain,
                Map<String, SourcePosition> expanded,
                boolean inTemplate) {

            Scope(YamlDocument document, String origin, Consumer<String> warnings, List<String> chain) {
                this(document, origin, warnings, chain, !chain.isEmpty());
            }

            Scope(
                    YamlDocument document,
                    String origin,
                    Consumer<String> warnings,
                    List<String> chain,
                    boolean inTemplate) {
                this(
                        document,
                        new Caller(document, new TreeMap<>(document.positions().asMap()), origin, warnings),
                        chain,
                        new LinkedHashMap<>(),
                        inTemplate);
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
                            case SuiteKeys.SUB_SUITES ->
                                list(scope, value, from + token, to + token, SuiteKeys.SUB_SUITES);
                            default -> scope.keep(value, from + token, to + token);
                        });
            }
            return result;
        }

        /**
         * The list of the kind {@code kind} at {@code from}, each call replaced by its template's items, each
         * request or sub-suite with cases by those its cases make, for {@code requests} the {@code assertions}
         * of each of its own requests expanded, and for {@code subSuites} each of its own sub-suites.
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
                } else if (TAKE_CASES.contains(kind) && holdsCases(item)) {
                    cased(scope, (Map<?, ?>) item, itemFrom, to, kind, result);
                } else if (SuiteKeys.REQUESTS.equals(kind)) {
                    result.add(request(scope, item, itemFrom, itemTo));
                } else if (SuiteKeys.SUB_SUITES.equals(kind)) {
                    result.add(suite(scope, item, itemFrom, itemTo));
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
         * @param list the kind of list it stands in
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
                if (!SuiteKeys.TEMPLATE.equals(named)
                        && !SuiteKeys.ARGS.equals(named)
                        && !SuiteKeys.CASES.equals(named)) {
                    callSiteKeys.put(named, entry.getValue());
                }
            }
            if (SuiteKeys.CASES.equals(list)) {
                for (var key : call.keySet()) {
                    var named = String.valueOf(key);
                    if (!SuiteKeys.TEMPLATE.equals(named) && !SuiteKeys.ARGS.equals(named)) {
                        throw at(scope, callPointer + "/" + JacksonUtils.pointerToken(named), besideSetCall(named));
                    }
                }
            }
            if (SuiteKeys.ASSERTIONS.equals(list) && call.containsKey(SuiteKeys.CASES)) {
                throw at(
                        scope,
                        callPointer + "/" + SuiteKeys.CASES,
                        "'" + SuiteKeys.CASES + "' beside '" + SuiteKeys.TEMPLATE + "' in an assertions list: cases"
                                + " make requests or sub-suites, not assertions");
            }
            checkName(scope, name, templatePointer);
            if (scope.chain().contains(name)) {
                var chain = new ArrayList<>(scope.chain());
                chain.add(name);
                throw at(scope, templatePointer, "'" + name + "' uses itself: " + String.join(" → ", chain));
            }
            if (scope.chain().size() >= MAX_DEPTH) {
                var chain = new ArrayList<>(scope.chain());
                chain.add(name);
                throw at(
                        scope,
                        templatePointer,
                        "'" + name + "' stands " + chain.size() + " calls deep, more than the " + MAX_DEPTH
                                + " permitted: " + String.join(" → ", chain));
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
            if (call.containsKey(SuiteKeys.CASES)) {
                casedCall(scope, template, name, call, callSiteKeys, callPointer, listPointer, list, result);
                return;
            }
            var instance = instantiate(scope, template, name, call, callPointer);
            if (holdsCall(instance.items(), list)) {
                instance = nestedExpanded(scope, instance, name, list);
            }
            if (!callSiteKeys.isEmpty()) {
                instance = merged(scope, instance, name, callSiteKeys, callPointer, list);
            }
            append(scope, instance, listPointer, result);
        }

        /**
         * Appends {@code instance}'s items to {@code result}, the expanded list at {@code listPointer}, and
         * their positions to the scope's index.
         */
        private static void append(
                Scope scope, TemplateSubstituter.Substituted instance, String listPointer, List<Object> result) {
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
            var templatePointer = callPointer + "/" + SuiteKeys.TEMPLATE;
            return new TemplateSubstituter(
                            scope.caller(),
                            template,
                            name,
                            given,
                            callPointer,
                            values -> count(scope, values, templatePointer))
                    .substitute();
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
            return expandedIn(List.copyOf(chain), instance, kind);
        }

        /**
         * {@code instance}, a list of the kind {@code kind}, with what it holds to expand expanded as a
         * document of its own, inside the calls of {@code chain}.
         */
        private TemplateSubstituter.Substituted expandedIn(
                List<String> chain, TemplateSubstituter.Substituted instance, String kind) {
            return expandedIn(chain, instance, kind, !chain.isEmpty());
        }

        /**
         * {@code instance}, a list of the kind {@code kind}, with what it holds to expand expanded as a
         * document of its own, inside the calls of {@code chain}, its cases read as in a template's list when
         * {@code inTemplate}.
         */
        private TemplateSubstituter.Substituted expandedIn(
                List<String> chain, TemplateSubstituter.Substituted instance, String kind, boolean inTemplate) {
            var document = new YamlDocument(instance.items(), new SourceIndex(instance.positions()));
            var inner = new Scope(document, origin, warnings, chain, inTemplate);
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
                var item = itemOf(list);
                throw at(
                        scope,
                        callPointer + "/" + JacksonUtils.pointerToken(key),
                        "'" + key + "' beside '" + SuiteKeys.TEMPLATE + "' needs a template of one " + item + ", and '"
                                + name + "' expands to " + items.size());
            }
            return mergedOver(scope, instance, callSiteKeys, callPointer, list);
        }

        /**
         * {@code keys}, written in the mapping at {@code patchPointer}, merged over the one item of
         * {@code instance} at the discriminated positions of {@code list}; each value placed where it was
         * written, and a mapping the merge built where {@code keys} are.
         *
         * @param scope the document {@code keys} were written in
         * @param instance one item and its positions
         * @param keys the keys to merge over it; not empty
         * @param patchPointer the pointer, in that document, of the mapping holding {@code keys}
         * @param list the kind of list the item stands in
         * @return the merged item and its positions
         */
        private TemplateSubstituter.Substituted mergedOver(
                Scope scope,
                TemplateSubstituter.Substituted instance,
                Map<String, Object> keys,
                String patchPointer,
                String list) {
            var merged =
                    MergePatchUtils.merge(instance.items().getFirst(), keys, discriminatorsOf(list), unionsOf(list));
            var positions = new LinkedHashMap<String, SourcePosition>();
            for (var entry : merged.origins().entrySet()) {
                var pointer = entry.getKey();
                var origin = entry.getValue();
                var position = origin.side() == MergePatchUtils.Side.PATCH
                        ? scope.document().positions().at(patchPointer + origin.pointer())
                        : Optional.ofNullable(instance.positions().get("/0" + origin.pointer()));
                position.ifPresent(found -> positions.put("/0" + pointer, found));
            }
            var result = new ArrayList<Object>();
            result.add(merged.value());
            return new TemplateSubstituter.Substituted(result, positions);
        }

        /**
         * Appends the requests or sub-suites the cases of {@code request} make to {@code result}, placing their
         * values, as {@link #expand} says for a request or a sub-suite with cases.
         *
         * @param scope the document the request stands in
         * @param request the request or sub-suite, holding {@code cases}
         * @param requestPointer its pointer in that document
         * @param listPointer the pointer, in the expanded document, of the list it stands in
         * @param list the kind of that list: {@code requests} or {@code subSuites}
         * @param result the expanded list, appended to
         * @throws BratException as {@link #expand} says for cases
         */
        private void cased(
                Scope scope,
                Map<?, ?> request,
                String requestPointer,
                String listPointer,
                String list,
                List<Object> result) {
            var inTemplate = scope.inTemplate();
            var caseList = checkedCases(scope, request, requestPointer, inTemplate);
            var caseScope = caseList.scope();
            var cases = caseList.cases();
            var casesPointer = requestPointer + "/" + SuiteKeys.CASES;
            var body = new LinkedHashMap<String, Object>();
            for (var entry : request.entrySet()) {
                if (!SuiteKeys.CASES.equals(String.valueOf(entry.getKey()))) {
                    body.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
            var inline =
                    inTemplate ? null : inlineTemplate(caseScope, body, requestPointer, caseList, casesPointer, list);
            for (var k = 0; k < cases.size(); k++) {
                var aCase = cases.get(k);
                var casePointer = casesPointer + "/" + k;
                var caseName = (String) aCase.get(SuiteKeys.NAME);
                var step = IN_CASE + " '" + caseName + "'";
                var casePosition = caseScope.document().positions().at(casePointer);
                TemplateSubstituter.Substituted instance;
                if (inline == null) {
                    // In a template's list the placeholders are substituted already: a case changes keys only.
                    var positions = new LinkedHashMap<String, SourcePosition>();
                    var casesTail = "/" + SuiteKeys.CASES;
                    for (var entry : subtree(caseScope.caller().positions(), requestPointer)
                            .entrySet()) {
                        var tail = entry.getKey().substring(requestPointer.length());
                        if (tail.equals(casesTail) || tail.startsWith(casesTail + "/")) {
                            continue;
                        }
                        positions.put(
                                "/0" + tail,
                                casePosition
                                        .map(at -> withFirstStep(entry.getValue(), step, at))
                                        .orElse(entry.getValue()));
                    }
                    var items = new ArrayList<Object>();
                    items.add(TemplateSubstituter.copyOf(body, values -> count(caseScope, values, casePointer)));
                    instance = new TemplateSubstituter.Substituted(items, positions);
                } else {
                    var given = new LinkedHashMap<String, Object>();
                    var givenAt = new HashMap<String, String>();
                    caseArgs(aCase, casePointer, given, givenAt);
                    instance = new TemplateSubstituter(
                                    caseScope.caller(),
                                    inline,
                                    "the " + itemOf(list),
                                    given,
                                    givenAt,
                                    casePosition,
                                    step,
                                    values -> count(caseScope, values, casePointer))
                            .substitute();
                }
                finish(caseScope, instance, aCase, casePointer, requestPointer, listPointer, list, result);
            }
        }

        /**
         * {@code body}, a request or sub-suite in the suite without its {@code cases}, as a template of the kind
         * {@code list} whose args are those its cases give, each required — its placeholders checked as
         * {@link #expand} says.
         */
        private Template inlineTemplate(
                Scope scope,
                Map<String, Object> body,
                String requestPointer,
                CaseList caseList,
                String casesPointer,
                String list) {
            var cases = caseList.cases();
            rejectUnquoted(body, requestPointer, scope.document());
            var declared = new LinkedHashMap<String, Declared>();
            for (var aCase : cases) {
                if (aCase.get(SuiteKeys.ARGS) instanceof Map<?, ?> args) {
                    for (var arg : args.keySet()) {
                        declared.put(String.valueOf(arg), new Declared(true, null));
                    }
                }
            }
            var used = new HashSet<String>();
            for (var string : stringsIn(body, requestPointer)) {
                for (var placeholder : Placeholders.scan(string.text())) {
                    if (!placeholder.named()) {
                        throw at(scope, string.pointer(), namesNoArg(placeholder));
                    }
                    for (var aCase : cases) {
                        if (!(aCase.get(SuiteKeys.ARGS) instanceof Map<?, ?> args)
                                || !args.containsKey(placeholder.content())) {
                            throw at(
                                    scope,
                                    string.pointer(),
                                    "'" + placeholder.written() + "' has no value in case '"
                                            + aCase.get(SuiteKeys.NAME)
                                            + "': every case must give each placeholder of the " + itemOf(list));
                        }
                    }
                    used.add(placeholder.content());
                }
                var token = argWrittenAsToken(string.text(), declared.keySet());
                if (token.isPresent()) {
                    throw at(scope, string.pointer(), writtenAsToken(token.get()));
                }
            }
            for (var k = 0; k < cases.size(); k++) {
                // A set is written for several requests: an arg this one does not use is not for it.
                if (!caseList.shared().contains(k) && cases.get(k).get(SuiteKeys.ARGS) instanceof Map<?, ?> args) {
                    for (var arg : args.keySet()) {
                        if (!used.contains(String.valueOf(arg))) {
                            throw at(
                                    scope,
                                    casesPointer + "/" + k + "/" + SuiteKeys.ARGS + "/"
                                            + JacksonUtils.pointerToken(String.valueOf(arg)),
                                    "'" + arg + "' of case '" + cases.get(k).get(SuiteKeys.NAME)
                                            + "' is used by no placeholder in the " + itemOf(list));
                        }
                    }
                }
            }
            var positions = new TreeMap<String, SourcePosition>();
            for (var entry : subtree(scope.caller().positions(), requestPointer).entrySet()) {
                positions.put("/" + list + "/0" + entry.getKey().substring(requestPointer.length()), entry.getValue());
            }
            var items = List.of(body);
            var document = new YamlDocument(Map.of(list, items), new SourceIndex(positions));
            return new Template(document, positions, null, list, declared, items);
        }

        /**
         * Appends the requests or sub-suites the cases of {@code call} make to {@code result}, placing their
         * values, as {@link #expand} says for a call with cases.
         *
         * @param scope the document the call stands in
         * @param template the template the call uses, found and of the call's list's kind
         * @param name the template's name
         * @param call the call, holding {@code cases}
         * @param callSiteKeys the call's keys other than {@code template}, {@code args} and {@code cases}
         * @param callPointer the call's pointer in that document
         * @param listPointer the pointer, in the expanded document, of the list it stands in
         * @param list the kind of that list: {@code requests} or {@code subSuites}
         * @param result the expanded list, appended to
         * @throws BratException as {@link #expand} says for a call and for cases
         */
        private void casedCall(
                Scope scope,
                Template template,
                String name,
                Map<?, ?> call,
                Map<String, Object> callSiteKeys,
                String callPointer,
                String listPointer,
                String list,
                List<Object> result) {
            var caseList = checkedCases(scope, call, callPointer, scope.inTemplate());
            var caseScope = caseList.scope();
            var cases = caseList.cases();
            var casesPointer = callPointer + "/" + SuiteKeys.CASES;
            var templatePointer = callPointer + "/" + SuiteKeys.TEMPLATE;
            var callArgs = givenArgs(caseScope, template, name, call, callPointer, false);
            var callPosition = caseScope.document().positions().at(callPointer);
            for (var k = 0; k < cases.size(); k++) {
                var aCase = cases.get(k);
                var casePointer = casesPointer + "/" + k;
                var caseName = (String) aCase.get(SuiteKeys.NAME);
                var given = new LinkedHashMap<>(callArgs);
                var givenAt = new HashMap<String, String>();
                for (var arg : callArgs.keySet()) {
                    givenAt.put(arg, callPointer + "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(arg));
                }
                var fromCase = new LinkedHashMap<String, Object>();
                caseArgs(aCase, casePointer, fromCase, givenAt);
                if (caseList.shared().contains(k)) {
                    // A set is written for several templates: what this one does not declare is not for it.
                    fromCase.keySet().retainAll(template.args().keySet());
                }
                given.putAll(fromCase);
                for (var arg : given.keySet()) {
                    if (!template.args().containsKey(arg)) {
                        throw at(caseScope, givenAt.get(arg), notAnArg(arg, name, template));
                    }
                }
                var missing = missingRequired(template, given);
                if (!missing.isEmpty()) {
                    throw at(
                            caseScope,
                            templatePointer,
                            "'" + name + "' requires " + String.join(", ", missing)
                                    + ", which neither the call nor case '" + caseName + "' gives");
                }
                var casePosition = caseScope.document().positions().at(casePointer);
                var usedAt = callPosition.map(at -> casePosition
                        .map(inCase -> withFirstStep(at, IN_CASE + " '" + caseName + "'", inCase))
                        .orElse(at));
                var instance = new TemplateSubstituter(
                                caseScope.caller(),
                                template,
                                "'" + name + "'",
                                given,
                                givenAt,
                                usedAt,
                                USED,
                                values -> count(caseScope, values, casePointer))
                        .substitute();
                if (holdsCall(instance.items(), list)) {
                    instance = nestedExpanded(caseScope, instance, name, list);
                }
                if (instance.items().size() != 1) {
                    throw at(
                            caseScope,
                            casesPointer,
                            "'" + SuiteKeys.CASES + "' needs a template of one " + itemOf(list) + ", and '" + name
                                    + "' expands to " + instance.items().size());
                }
                if (!callSiteKeys.isEmpty()) {
                    instance = merged(caseScope, instance, name, callSiteKeys, callPointer, list);
                }
                finish(caseScope, instance, aCase, casePointer, callPointer, listPointer, list, result);
            }
        }

        /**
         * The cases of {@code holder}, a request or a call, each checked as {@link #expand} says.
         *
         * @param scope the document the holder stands in
         * @param holder the request or call, holding {@code cases}
         * @param holderPointer its pointer in that document
         * @param inTemplate whether the document is a template's list, where a case takes no {@code args}
         * @return the cases, the calls of shared case sets among them spliced, each a mapping with a valid name
         */
        private CaseList checkedCases(Scope scope, Map<?, ?> holder, String holderPointer, boolean inTemplate) {
            var casesPointer = holderPointer + "/" + SuiteKeys.CASES;
            if (!(holder.get(SuiteKeys.CASES) instanceof List<?> written)) {
                throw at(scope, casesPointer, "'" + SuiteKeys.CASES + "' must be a list of cases, each a mapping");
            }
            var spliced = new Spliced(scope, written, Set.of());
            for (var k = 0; k < written.size(); k++) {
                if (isCall(written.get(k))) {
                    if (inTemplate) {
                        throw at(
                                scope,
                                casesPointer + "/" + k + "/" + SuiteKeys.TEMPLATE,
                                "A shared case set gives args, and in a template or a sub-suite with cases a case"
                                        + " takes none: it changes the request with keys");
                    }
                    spliced = splicedCases(scope, written, casesPointer);
                    break;
                }
            }
            var caseScope = spliced.scope();
            var list = spliced.items();
            if (list.isEmpty()) {
                throw at(caseScope, casesPointer, "'" + SuiteKeys.CASES + "' holds no case: it needs at least one");
            }
            var result = new ArrayList<Map<?, ?>>();
            var names = new HashSet<String>();
            for (var k = 0; k < list.size(); k++) {
                var casePointer = casesPointer + "/" + k;
                if (!(list.get(k) instanceof Map<?, ?> aCase)) {
                    throw at(caseScope, casePointer, "A case must be a mapping");
                }
                var namePointer = casePointer + "/" + SuiteKeys.NAME;
                if (!(aCase.get(SuiteKeys.NAME) instanceof String caseName) || caseName.isBlank()) {
                    throw at(
                            caseScope,
                            aCase.containsKey(SuiteKeys.NAME) ? namePointer : casePointer,
                            "A case needs a '" + SuiteKeys.NAME + "', as text that is not blank");
                }
                if (caseName.contains(PATH_DELIMITER)) {
                    throw at(
                            caseScope,
                            namePointer,
                            "'" + caseName + "' may not be a case name: it holds '" + PATH_DELIMITER
                                    + "', which separates the segments of a path");
                }
                if (!names.add(caseName)) {
                    throw at(caseScope, namePointer, "Two cases are named '" + caseName + "'");
                }
                if (aCase.containsKey(SuiteKeys.CASES)) {
                    throw at(
                            caseScope,
                            casePointer + "/" + SuiteKeys.CASES,
                            "A case cannot hold '" + SuiteKeys.CASES + "'");
                }
                if (aCase.containsKey(SuiteKeys.ARGS)) {
                    checkCaseArgs(caseScope, aCase.get(SuiteKeys.ARGS), casePointer + "/" + SuiteKeys.ARGS, inTemplate);
                }
                result.add(aCase);
            }
            return new CaseList(caseScope, result, spliced.shared());
        }

        /**
         * A {@code cases} list as the rules for cases read it: in the document it was written in, or in one
         * that places the cases spliced from shared case sets.
         *
         * @param scope the document whose index places the cases, at the list's pointer
         * @param cases the cases, each a mapping with a valid name
         * @param shared the indexes of the cases that came from a shared case set
         */
        private record CaseList(Scope scope, List<Map<?, ?>> cases, Set<Integer> shared) {}

        /**
         * A {@code cases} list with its calls of shared case sets spliced, not yet checked as cases.
         *
         * @param scope the document {@code items} are placed in, at the list's pointer
         * @param items the list's items
         * @param shared the indexes of the items that came from a set
         */
        private record Spliced(Scope scope, List<?> items, Set<Integer> shared) {}

        /**
         * {@code cases}, a {@code cases} list holding a call of a shared case set, each call replaced by the
         * set's cases as {@link #expand} says, in a scope placing every item where it was written: the cases of
         * the list's own at their positions, a set's in the set's file, used at the call. The scope is
         * {@code scope}'s document and its expanded index, with only the list's positions replaced.
         *
         * @param scope the document the list stands in
         * @param cases the list as written
         * @param casesPointer its pointer in that document
         * @return the spliced list, its scope, and which of its items came from a set
         * @throws BratException as {@link #expand} says for a shared case set and its call
         */
        private Spliced splicedCases(Scope scope, List<?> cases, String casesPointer) {
            // Spliced positions go to an index of their own, relative to the list: the list itself vanishes
            // from the expanded document, so nothing of it may reach the scope's expanded index.
            var relative = new Scope(
                    scope.document(), scope.caller(), scope.chain(), new LinkedHashMap<>(), scope.inTemplate());
            var items = new ArrayList<Object>();
            var shared = new HashSet<Integer>();
            for (var k = 0; k < cases.size(); k++) {
                var item = cases.get(k);
                var itemFrom = casesPointer + "/" + k;
                if (isCall(item)) {
                    var before = items.size();
                    splice(relative, (Map<?, ?>) item, itemFrom, "", SuiteKeys.CASES, items);
                    for (var i = before; i < items.size(); i++) {
                        shared.add(i);
                    }
                } else {
                    items.add(relative.keep(item, itemFrom, "/" + items.size()));
                }
            }
            var positions = new TreeMap<>(scope.caller().positions());
            // '0' follows '/', so this range holds exactly the pointers under the list.
            positions.subMap(casesPointer + "/", casesPointer + "0").clear();
            for (var entry : relative.expanded().entrySet()) {
                positions.put(casesPointer + entry.getKey(), entry.getValue());
            }
            var document = new YamlDocument(scope.document().root(), new SourceIndex(positions));
            var spliced = new Scope(
                    document,
                    new Caller(document, positions, origin, warnings),
                    scope.chain(),
                    scope.expanded(),
                    scope.inTemplate());
            return new Spliced(spliced, items, Set.copyOf(shared));
        }

        /** Checks a case's {@code args}, at {@code argsPointer}, as {@link #expand} says. */
        private void checkCaseArgs(Scope scope, Object args, String argsPointer, boolean inTemplate) {
            if (inTemplate) {
                throw at(
                        scope,
                        argsPointer,
                        "'" + SuiteKeys.ARGS + "' on a case in a template or a sub-suite with cases: there, cases"
                                + " change the request with keys; values come from the template's args, or the"
                                + " sub-suite's cases");
            }
            if (!(args instanceof Map<?, ?> map)) {
                throw at(scope, argsPointer, ARGS_NOT_A_MAPPING);
            }
            for (var entry : map.entrySet()) {
                checkArgValue(
                        scope,
                        entry.getValue(),
                        argsPointer + "/" + JacksonUtils.pointerToken(String.valueOf(entry.getKey())));
            }
        }

        /**
         * Rejects an arg's value, given at {@code pointer} by a call or a case, that is {@code !remove} or holds
         * an unquoted placeholder.
         */
        private void checkArgValue(Scope scope, Object value, String pointer) {
            if (value == RemoveMarker.INSTANCE) {
                throw at(scope, pointer, "An arg cannot be '" + RemoveMarker.TAG + "'");
            }
            var unquoted = YamlTreeUtils.first(value, UnquotedPlaceholder.class::isInstance);
            if (unquoted.isPresent()) {
                throw LoaderErrors.notATemplate(
                        origin,
                        scope.document(),
                        pointer + unquoted.get().pointer(),
                        String.valueOf(unquoted.get().value()));
            }
        }

        /** The required args of {@code template} that {@code given} lacks, each quoted, in declared order. */
        private static List<String> missingRequired(Template template, Map<String, Object> given) {
            var missing = new ArrayList<String>();
            for (var entry : template.args().entrySet()) {
                if (entry.getValue().required() && !given.containsKey(entry.getKey())) {
                    missing.add("'" + entry.getKey() + "'");
                }
            }
            return missing;
        }

        /**
         * Lays the {@code args} of {@code aCase} over {@code given}, key by key, recording where each was
         * written in {@code givenAt}.
         */
        private static void caseArgs(
                Map<?, ?> aCase, String casePointer, Map<String, Object> given, Map<String, String> givenAt) {
            if (aCase.get(SuiteKeys.ARGS) instanceof Map<?, ?> args) {
                for (var entry : args.entrySet()) {
                    var arg = String.valueOf(entry.getKey());
                    given.put(arg, entry.getValue());
                    givenAt.put(arg, casePointer + "/" + SuiteKeys.ARGS + "/" + JacksonUtils.pointerToken(arg));
                }
            }
        }

        /**
         * Makes one case's request or sub-suite out of {@code instance}, its one item: the case's keys merged
         * over it, its name given, the calls the case's keys brought expanded — for a sub-suite, everything it
         * holds to expand; then counts and appends it.
         *
         * @param scope the document the request or call stands in
         * @param instance the request or sub-suite, before the case's keys, and its positions
         * @param aCase the case
         * @param casePointer the case's pointer in that document
         * @param holderPointer the pointer of the request, sub-suite or call holding the case
         * @param listPointer the pointer, in the expanded document, of the list it stands in
         * @param list the kind of that list: {@code requests} or {@code subSuites}
         * @param result the expanded list, appended to
         */
        private void finish(
                Scope scope,
                TemplateSubstituter.Substituted instance,
                Map<?, ?> aCase,
                String casePointer,
                String holderPointer,
                String listPointer,
                String list,
                List<Object> result) {
            var caseKeys = new LinkedHashMap<String, Object>();
            for (var entry : aCase.entrySet()) {
                var key = String.valueOf(entry.getKey());
                if (!SuiteKeys.NAME.equals(key) && !SuiteKeys.ARGS.equals(key)) {
                    caseKeys.put(key, entry.getValue());
                }
            }
            if (!caseKeys.isEmpty()) {
                instance = mergedOver(scope, instance, caseKeys, casePointer, list);
            }
            var item = itemOf(list);
            if (!(instance.items().getFirst() instanceof Map<?, ?> request)
                    || !(request.get(SuiteKeys.NAME) instanceof String requestName)) {
                throw at(
                        scope,
                        holderPointer,
                        "A " + item + " with '" + SuiteKeys.CASES + "' needs a '" + SuiteKeys.NAME + "', as text: each"
                                + " case's " + item + " is named after it");
            }
            var named = new LinkedHashMap<String, Object>();
            for (var entry : request.entrySet()) {
                named.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            named.put(SuiteKeys.NAME, requestName + CASE_NAME_OPEN + aCase.get(SuiteKeys.NAME) + CASE_NAME_CLOSE);
            var positions = new LinkedHashMap<>(instance.positions());
            scope.document()
                    .positions()
                    .at(casePointer + "/" + SuiteKeys.NAME)
                    .ifPresent(at -> positions.put("/0/" + SuiteKeys.NAME, at));
            var items = new ArrayList<Object>();
            items.add(named);
            instance = new TemplateSubstituter.Substituted(items, positions);
            if (SuiteKeys.SUB_SUITES.equals(list)) {
                instance = walkedSuite(scope, instance);
            } else if (assertionsCallTemplate(named)) {
                instance = expandedIn(scope.chain(), instance, SuiteKeys.REQUESTS);
            }
            append(scope, instance, listPointer, result);
        }

        /**
         * {@code instance}, one sub-suite a case made, with everything it holds to expand expanded as a
         * template's list is, inside the calls of {@code scope}'s chain: the calls in its {@code requests}, in
         * their {@code assertions} and in its {@code subSuites} at any depth, and the requests and sub-suites
         * with cases in it, whose cases are read as cases in a template's list — they take no {@code args} and
         * no shared case set. Nested calls are looked up in the same source and counted toward the same total.
         *
         * @param scope the document the sub-suite with cases, or the call with cases, stands in
         * @param instance the one sub-suite, named, its case's keys merged, and its positions relative to the
         *        list
         * @return the sub-suite with what it holds expanded, and its positions
         * @throws BratException as {@link #expand} says for what the sub-suite holds, and at a case's
         *         {@code args} or a set's call in it as {@link #expand} says for a template's list
         */
        private TemplateSubstituter.Substituted walkedSuite(Scope scope, TemplateSubstituter.Substituted instance) {
            return expandedIn(scope.chain(), instance, SuiteKeys.SUB_SUITES, true);
        }

        /** What one item of a list of the kind {@code list} is called in a message. */
        private static String itemOf(String list) {
            return switch (list) {
                case SuiteKeys.ASSERTIONS -> "assertion";
                case SuiteKeys.SUB_SUITES -> "sub-suite";
                default -> "request";
            };
        }

        /** The discriminated positions of an item of a list of the kind {@code list}. */
        private static Set<String> unionsOf(String list) {
            return SuiteKeys.ASSERTIONS.equals(list) ? Set.of() : TAG_UNIONS;
        }

        private static Map<String, String> discriminatorsOf(String list) {
            return switch (list) {
                case SuiteKeys.ASSERTIONS -> ASSERTION_DISCRIMINATORS;
                case SuiteKeys.SUB_SUITES -> SUITE_DISCRIMINATORS;
                default -> REQUEST_DISCRIMINATORS;
            };
        }

        /**
         * Adds {@code values} to the total produced so far.
         *
         * @param scope the document the call or case producing them stands in
         * @param values how many values a substitution has just produced
         * @param pointer where the call or case producing them is, where passing the limit is reported
         * @throws BratException if the total passes {@link #MAX_VALUES}
         */
        private void count(Scope scope, int values, String pointer) {
            producedValues += values;
            if (producedValues > MAX_VALUES) {
                throw at(
                        scope,
                        pointer,
                        "The suite document expands into more than the " + MAX_VALUES + " permitted template values");
            }
        }

        /**
         * The args {@code call} gives, checked against what {@code template} declares.
         *
         * @return each given arg's value by name, in the order the call wrote them
         */
        private Map<String, Object> givenArgs(
                Scope scope, Template template, String name, Map<?, ?> call, String callPointer) {
            return givenArgs(scope, template, name, call, callPointer, true);
        }

        /**
         * The args {@code call} gives, checked against what {@code template} declares; whether each required
         * one is given only when {@code complete}, since a case may give the rest.
         *
         * @return each given arg's value by name, in the order the call wrote them
         */
        private Map<String, Object> givenArgs(
                Scope scope, Template template, String name, Map<?, ?> call, String callPointer, boolean complete) {
            var argsPointer = callPointer + "/" + SuiteKeys.ARGS;
            var result = new LinkedHashMap<String, Object>();
            if (call.containsKey(SuiteKeys.ARGS)) {
                if (!(call.get(SuiteKeys.ARGS) instanceof Map<?, ?> args)) {
                    throw at(scope, argsPointer, ARGS_NOT_A_MAPPING);
                }
                for (var entry : args.entrySet()) {
                    var arg = String.valueOf(entry.getKey());
                    var pointer = argsPointer + "/" + JacksonUtils.pointerToken(arg);
                    if (!template.args().containsKey(arg)) {
                        throw at(scope, pointer, notAnArg(arg, name, template));
                    }
                    checkArgValue(scope, entry.getValue(), pointer);
                    result.put(arg, entry.getValue());
                }
            }
            if (!complete) {
                return result;
            }
            var missing = missingRequired(template, result);
            if (!missing.isEmpty()) {
                throw at(
                        scope,
                        callPointer + "/" + SuiteKeys.TEMPLATE,
                        "'" + name + "' requires " + String.join(", ", missing) + ", which the call does not give");
            }
            return result;
        }

        /** The message for {@code arg}, given to the template {@code name}, which does not declare it. */
        private static String notAnArg(String arg, String name, Template template) {
            return "'" + arg + "' is not an arg of '" + name + "', which declares "
                    + (template.args().isEmpty()
                            ? "none"
                            : String.join(", ", template.args().keySet()));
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
                composed = YamlComposer.compose(source.content(), YamlLimits.TEMPLATE, source.origin(), includes);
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
            var listPointer = "/" + kind;
            if (!(root.get(kind) instanceof List<?> items)) {
                throw LoaderErrors.at(origin, inTemplate, listPointer, "'" + kind + "' in a template must be a list");
            }
            if (SuiteKeys.CASES.equals(kind)) {
                checkSet(items, inTemplate);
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

        /**
         * Checks the list of a shared case set for the keys {@link #expand} allows: {@code name} and
         * {@code args} on a case, {@code template} and {@code args} on a call. An item that is no mapping is
         * left for the rules for cases, once spliced.
         *
         * @param items the set's list
         * @param inTemplate the set's document, its positions placed
         * @throws BratException at the first other key, naming it, as {@link #expand} says
         */
        private void checkSet(List<?> items, YamlDocument inTemplate) {
            for (var k = 0; k < items.size(); k++) {
                if (!(items.get(k) instanceof Map<?, ?> item)) {
                    continue;
                }
                var isCall = item.containsKey(SuiteKeys.TEMPLATE);
                for (var key : item.keySet()) {
                    var named = String.valueOf(key);
                    var allowed = isCall
                            ? SuiteKeys.TEMPLATE.equals(named) || SuiteKeys.ARGS.equals(named)
                            : SuiteKeys.NAME.equals(named) || SuiteKeys.ARGS.equals(named);
                    if (!allowed) {
                        throw LoaderErrors.at(
                                origin,
                                inTemplate,
                                "/" + SuiteKeys.CASES + "/" + k + "/" + JacksonUtils.pointerToken(named),
                                isCall
                                        ? besideSetCall(named)
                                        : "A case in a shared case set holds '" + SuiteKeys.NAME + "' and '"
                                                + SuiteKeys.ARGS + "' only: an override like '" + named
                                                + "' fits one request's shape, so it belongs on that request's own"
                                                + " cases");
                    }
                }
            }
        }

        /** The message for {@code key} beside {@code template} in a {@code cases} list. */
        private static String besideSetCall(String key) {
            return "'" + key + "' beside '" + SuiteKeys.TEMPLATE + "' in a cases list: a shared case set takes '"
                    + SuiteKeys.ARGS + "' only, as there is no one case to change";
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

        /** The message for an arg written as a {@code ${…}} token rather than a placeholder. */
        private static String writtenAsToken(String arg) {
            return "'" + arg + "' is written as a ${…} token: template args are written {{" + arg + "}}";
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
                    throw LoaderErrors.at(origin, inTemplate, string.pointer(), writtenAsToken(token.get()));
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
     * {@code position}, in the template at {@code templateOrigin} or in the file it names, used at {@code call}:
     * one step {@value #USED} at the call itself, then the steps of the call's own chain, so a call that stands in
     * a template adds each call around it, innermost first.
     */
    static SourcePosition placed(SourcePosition position, String templateOrigin, Optional<SourcePosition> call) {
        return placed(position, templateOrigin, USED, call);
    }

    /**
     * {@code position}, in the template at {@code templateOrigin}, taken to {@code call} by a step
     * {@code relation}: as {@link #placed(SourcePosition, String, Optional)}, with that step in place of
     * {@value #USED}.
     */
    static SourcePosition placed(
            SourcePosition position, String templateOrigin, String relation, Optional<SourcePosition> call) {
        var inFile = position.file() == null ? position.inFile(templateOrigin) : position;
        if (call.isEmpty()) {
            return inFile;
        }
        var at = call.get();
        var result = inFile.via(relation, alone(at));
        for (var step : at.via()) {
            result = result.via(step.relation(), step.position());
        }
        return result;
    }

    /** {@code position} without its chain. */
    private static SourcePosition alone(SourcePosition position) {
        return new SourcePosition(position.file(), position.line(), position.column(), List.of());
    }

    /** {@code position} with one step first in its chain, to {@code to} alone. */
    private static SourcePosition withFirstStep(SourcePosition position, String relation, SourcePosition to) {
        var chain = new ArrayList<SourcePosition.Via>();
        chain.add(new SourcePosition.Via(relation, alone(to)));
        chain.addAll(position.via());
        return new SourcePosition(position.file(), position.line(), position.column(), chain);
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
     * Whether {@code items}, a list of the kind {@code list}, holds something to expand: a call among its
     * items; for {@code requests} a call in one of its requests' {@code assertions} or a request with
     * {@code cases}; for {@code subSuites} a sub-suite with {@code cases}, or one holding something to expand.
     */
    private static boolean holdsCall(List<?> items, String list) {
        for (var item : items) {
            if (isCall(item)
                    || SuiteKeys.REQUESTS.equals(list) && (assertionsCallTemplate(item) || holdsCases(item))
                    || SuiteKeys.SUB_SUITES.equals(list) && (holdsCases(item) || callsTemplate(item))) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code item} of a list of requests or sub-suites is an item, not a call, holding {@code cases}. */
    private static boolean holdsCases(Object item) {
        return item instanceof Map<?, ?> map && map.containsKey(SuiteKeys.CASES) && !isCall(item);
    }

    /** Whether {@code request} holds a template call in its {@code responseActions.assertions}. */
    private static boolean assertionsCallTemplate(Object request) {
        return request instanceof Map<?, ?> map
                && map.get(SuiteKeys.RESPONSE_ACTIONS) instanceof Map<?, ?> actions
                && actions.get(SuiteKeys.ASSERTIONS) instanceof List<?> assertions
                && assertions.stream().anyMatch(TemplateExpander::isCall);
    }

    /**
     * Whether a suite, or a suite under it, holds a template call in its {@code requests}, in the
     * {@code assertions} of one of them or in its {@code subSuites}, or a request or a sub-suite with
     * {@code cases}.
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
                if (isCall(request) || assertionsCallTemplate(request) || holdsCases(request)) {
                    return true;
                }
            }
        }
        if (map.get(SuiteKeys.SUB_SUITES) instanceof List<?> subSuites) {
            for (var subSuite : subSuites) {
                if (isCall(subSuite) || holdsCases(subSuite) || callsTemplate(subSuite)) {
                    return true;
                }
            }
        }
        return false;
    }
}
