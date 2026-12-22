/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import dev.pbroman.brat.core.data.Auth;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Constants;
import org.apache.commons.lang3.StringUtils;

import static dev.pbroman.brat.core.util.Constants.PATH_DELIMITER;
import static dev.pbroman.brat.core.util.Constants.TAG_PATTERN;
import static dev.pbroman.brat.core.util.Constants.TOKEN_PREFIX;

/**
 * The rules a bound suite must satisfy that binding itself cannot express.
 * <p>
 * Jackson can reject a key it does not know and a value of the wrong shape. It cannot say that two
 * siblings share a name, that an id is claimed twice, that {@code constants} belong only to the
 * root, or that an auth type is one something can apply — those are properties of the document as a
 * whole, or of what the runner knows, and this is where they live. Split out of
 * {@code SuiteLoader} because the rule set grows and is what a maintainer comes back to, while
 * composing and binding do not change.
 * <p>
 * ⚠ <strong>Not a validation pass</strong>, which this project deliberately does not have. The
 * difference is real rather than verbal: a validation pass inspects data it could otherwise have used,
 * while these reject data that cannot be coherently represented at all — two nodes sharing one address
 * are indistinguishable at every later point of use, so there is no later point at which to fail.
 */
final class SuiteChecks {

    private static final Pattern TAG = Pattern.compile(TAG_PATTERN);

    private SuiteChecks() {
        // utility class
    }

    /**
     * Applies every rule to a bound suite, throwing on the first that fails.
     *
     * @param suite the bound root suite
     * @param document the converted document, for positions
     * @param origin what to call the document in an error
     * @param authTypes the auth types a token-free {@code type} may name
     * @throws BratException on the first rule a node breaks: a missing
     *         name, a {@code /} inside one, two siblings sharing one, two requests sharing an
     *         {@code id}, {@code constants} below the root, a {@code repeatUntil} with no
     *         {@code condition}, an {@code auth} breaking {@link #checkAuth}'s rules, or {@code tags}
     *         breaking {@link #checkTags}'s. Two siblings sharing
     *         a name and two requests sharing an id are reported at the second, the message naming where the
     *         first is, and — when both values were written at one place and copied by the loader — saying
     *         how to tell them apart: for a value copied into each case of a request, an {@code id} set on
     *         each case; for a value a template gives at each use, one built from an arg, or for a name, a
     *         {@code name:} beside {@code template:}
     */
    static void check(TestSuite suite, YamlDocument document, String origin, Set<String> authTypes) {
        var ids = new HashMap<String, String>();
        checkSuite(suite, "", true, ids, document, origin, authTypes);
    }

    /**
     * Checks one suite and recurses, collecting authored ids as it goes.
     *
     * @param suite the suite to check
     * @param pointer the suite's JSON Pointer
     * @param isRoot whether this is the document's root suite
     * @param ids the authored ids seen so far, each with the pointer of the request that claimed it; added to
     * @param document the converted document
     * @param origin what to call the document
     * @param authTypes the auth types a token-free {@code type} may name
     */
    private static void checkSuite(
            TestSuite suite,
            String pointer,
            boolean isRoot,
            Map<String, String> ids,
            YamlDocument document,
            String origin,
            Set<String> authTypes) {
        checkName(suite.name(), pointer, document, origin);
        checkAuth(suite.auth(), pointer + "/auth", authTypes, document, origin);
        if (!suite.tags().isEmpty()) {
            checkTags(suite.tags(), Phase.MAIN, pointer, document, origin);
        }
        if (!isRoot && !suite.constants().isEmpty()) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    pointer + "/constants",
                    "Only the root suite may declare 'constants'. A nested one would stay visible to "
                            + "every later sibling, which is not what the word promises");
        }

        var siblings = new LinkedHashMap<String, String>();
        var requests = suite.requests();
        for (var i = 0; i < requests.size(); i++) {
            var request = requests.get(i);
            var requestPointer = pointer + "/" + SuiteKeys.REQUESTS + "/" + i;
            checkName(request.name(), requestPointer, document, origin);
            claimSibling(siblings, request.name(), requestPointer, document, origin);
            claimId(ids, request, requestPointer, document, origin);
            checkRequired(request, requestPointer, document, origin);
            checkAuth(request.auth(), requestPointer + "/auth", authTypes, document, origin);
            if (!request.tags().isEmpty()) {
                checkTags(request.tags(), request.phase(), requestPointer, document, origin);
            }
        }

        var subSuites = suite.subSuites();
        for (var i = 0; i < subSuites.size(); i++) {
            var subPointer = pointer + "/" + SuiteKeys.SUB_SUITES + "/" + i;
            claimSibling(siblings, subSuites.get(i).name(), subPointer, document, origin);
            checkSuite(subSuites.get(i), subPointer, false, ids, document, origin, authTypes);
        }
    }

    /**
     * Requires the nested values a request cannot run without.
     * <p>
     * The interpolator rejects a conditionless {@code repeatUntil} too, but only here is there a
     * position to report it against.
     *
     * @param request the request to check
     * @param pointer the request's JSON Pointer
     * @param document the converted document
     * @param origin what to call the document
     */
    private static void checkRequired(Request request, String pointer, YamlDocument document, String origin) {
        var flowControl = request.flowControl();
        if (flowControl != null
                && flowControl.getRepeatUntil() != null
                && flowControl.getRepeatUntil().getCondition() == null) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    pointer + "/flowControl/repeatUntil",
                    "A 'repeatUntil' needs a 'condition'. Repeating until nothing is not a shorter way "
                            + "of writing 'repeat N times'");
        }
    }

    /**
     * Requires an {@code auth} block's type to be one something can apply.
     * <p>
     * Only a <strong>token-free</strong> type is checked, meaning one in which <code>${</code> does not
     * occur: that is the only kind whose value is known before the run. A type holding a token,
     * wholly or in part, is left for execution, where a type nothing is registered for fails that one
     * request.
     *
     * @param auth the node's auth block, or {@code null} where it declares none, which passes
     * @param pointer the auth block's JSON Pointer
     * @param authTypes the auth types a token-free type may name, matched exactly — {@code Bearer} is
     *        not {@code bearer}
     * @param document the converted document
     * @param origin what to call the document
     * @throws BratException if the block has no {@code type}, or a blank
     *         one, saying an {@code auth} block needs one, at the block's position; or if a token-free
     *         type is not in {@code authTypes}, at the type's position, naming the type and every type
     *         in {@code authTypes}, sorted
     */
    private static void checkAuth(
            Auth auth, String pointer, Set<String> authTypes, YamlDocument document, String origin) {
        if (auth == null) {
            return;
        }
        var type = auth.getType();
        if (StringUtils.isBlank(type)) {
            throw LoaderErrors.at(origin, document, pointer, "An auth must have a non-blank type");
        }
        if (!type.contains(TOKEN_PREFIX) && !authTypes.contains(type)) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    pointer + "/type",
                    String.format(
                            "The auth type '%s' is unknown. Known types: %s",
                            type, String.join(", ", authTypes.stream().sorted().toList())));
        }
    }

    /**
     * Requires a node's tags to be tags a selection can read.
     * <p>
     * The rules, checked in this order, each error placed at the offending value:
     * <ol>
     *   <li>a <strong>setup or teardown request</strong> takes no tags at all — it runs with its suite, so
     *       no selection reads them. Placed at the request's {@code tags}, and saying so;</li>
     *   <li>then each tag in turn, in declaration order:
     *     <ul>
     *       <li>{@code null} is refused, saying a tag needs a value;</li>
     *       <li>one in which <code>${</code> occurs is refused, saying a tag is not interpolated, since a
     *           selection resolved per environment would make which requests run depend on the
     *           environment. A {@code {{…}}} placeholder never reaches this check: templates are expanded
     *           before it, so a tag built from a template's arg is checked as the value it became;</li>
     *       <li>one that does not wholly match {@link Constants#TAG_PATTERN} is
     *           refused, quoting the tag and stating the alphabet in words;</li>
     *       <li>one equal to an earlier tag of the same list is refused at the later one, quoting it.
     *           Only the node's own list is compared: a tag a suite gives and a request beneath it repeats
     *           is not a duplicate.</li>
     *     </ul></li>
     * </ol>
     *
     * @param tags the node's own tags, after template expansion; not empty
     * @param phase the request's phase, or {@link Phase#MAIN} for a suite
     * @param pointer the node's JSON Pointer; the tags are at {@code pointer + "/tags"}, the i-th at
     *        {@code pointer + "/tags/" + i}
     * @param document the converted document
     * @param origin what to call the document
     * @throws BratException on the first rule above the tags break, made by {@code LoaderErrors.at} at
     *         that rule's pointer, so its message names the line and column
     */
    private static void checkTags(
            List<String> tags, Phase phase, String pointer, YamlDocument document, String origin) {
        if (phase != Phase.MAIN) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    pointer + "/tags",
                    "A setup or teardown request takes no tags: it runs whenever a request of its suite does");
        }
        var seen = new HashSet<String>();
        for (var i = 0; i < tags.size(); i++) {
            var tag = tags.get(i);
            var tagPointer = pointer + "/tags/" + i;
            if (tag == null) {
                throw LoaderErrors.at(origin, document, tagPointer, "A tag needs a value");
            }
            if (tag.contains(TOKEN_PREFIX)) {
                throw LoaderErrors.at(
                        origin,
                        document,
                        tagPointer,
                        String.format(
                                "The tag '%s' holds a '%s', but tags are not interpolated: which requests a run"
                                        + " selects may not depend on the environment",
                                tag, TOKEN_PREFIX));
            }
            if (!TAG.matcher(tag).matches()) {
                throw LoaderErrors.at(
                        origin,
                        document,
                        tagPointer,
                        String.format(
                                "The tag '%s' is not a tag: use lower-case letters, digits, '-', '_', '.' and"
                                        + " ':', starting with a letter or a digit",
                                tag));
            }
            if (!seen.add(tag)) {
                throw LoaderErrors.at(origin, document, tagPointer, String.format("The tag '%s' is listed twice", tag));
            }
        }
    }

    /**
     * Requires a usable name.
     *
     * @param name the node's name
     * @param pointer the node's JSON Pointer
     * @param document the converted document
     * @param origin what to call the document
     */
    private static void checkName(String name, String pointer, YamlDocument document, String origin) {
        if (StringUtils.isBlank(name)) {
            throw LoaderErrors.at(origin, document, pointer, "Every suite and request needs a 'name'");
        }
        if (name.contains(PATH_DELIMITER)) {
            throw LoaderErrors.at(
                    origin,
                    document,
                    pointer + "/name",
                    "A name may not contain '" + PATH_DELIMITER + "', which separates the segments of a path");
        }
    }

    /**
     * Claims a name among its siblings — requests and subSuites share one namespace, since both
     * contribute a path segment.
     *
     * @param siblings the names claimed so far under this parent, each with the pointer of its node
     * @param name the name to claim
     * @param pointer the node's JSON Pointer
     * @param document the converted document
     * @param origin what to call the document
     */
    private static void claimSibling(
            Map<String, String> siblings, String name, String pointer, YamlDocument document, String origin) {
        var first = siblings.putIfAbsent(name, pointer);
        if (first != null) {
            throw duplicate(
                    "Two siblings are named '" + name + "'. They would share one address",
                    first + "/" + SuiteKeys.NAME,
                    pointer + "/" + SuiteKeys.NAME,
                    true,
                    document,
                    origin);
        }
    }

    /**
     * Claims a request's authored id across the whole document.
     *
     * @param ids the ids claimed so far, each with the pointer of the request that claimed it
     * @param request the request
     * @param pointer the request's JSON Pointer
     * @param document the converted document
     * @param origin what to call the document
     */
    private static void claimId(
            Map<String, String> ids, Request request, String pointer, YamlDocument document, String origin) {
        if (request.id() == null) {
            return;
        }
        var first = ids.putIfAbsent(request.id(), pointer);
        if (first != null) {
            throw duplicate(
                    "Two requests declare the id '" + request.id() + "'. An id correlates one request "
                            + "across runs, so it must name one",
                    first + "/id",
                    pointer + "/id",
                    false,
                    document,
                    origin);
        }
    }

    /**
     * The error for a value two nodes share, placed at the second, naming where the first is and, when both
     * were copied from one place, how to tell them apart — as {@link #check} says.
     *
     * @param message what is wrong
     * @param firstPointer the pointer of the first node's value
     * @param secondPointer the pointer of the second node's value
     * @param isName whether the value is a name, rather than an id
     * @param document the converted document
     * @param origin what to call the document
     * @return the exception to throw
     */
    private static BratException duplicate(
            String message,
            String firstPointer,
            String secondPointer,
            boolean isName,
            YamlDocument document,
            String origin) {
        var second = document.positions().at(secondPointer);
        var first = document.positions().at(firstPointer);
        var lead = second.map(found -> found.fileOr(origin)).orElse(origin);
        var where = first.map(found -> " (the first at " + found.render(origin, lead) + ")")
                .orElse("");
        var hint = first.isPresent() && second.isPresent() ? hint(first.get(), second.get(), isName) : "";
        return LoaderErrors.at(origin, document, secondPointer, message + where + hint);
    }

    /**
     * How to tell two values apart that were written at one place and copied by template expansion, which
     * copies a value in one of two ways: into each case of a request, or by a template at each use. The way
     * is the first step at which the two values' chains part.
     *
     * @param first where the first value sits
     * @param second where the second sits
     * @param isName whether the values are names
     * @return the hint, led by {@code "; "}; {@code ""} for two values written apart
     */
    private static String hint(SourcePosition first, SourcePosition second, boolean isName) {
        var sameSpot = Objects.equals(first.file(), second.file())
                && first.line() == second.line()
                && first.column() == second.column();
        var steps = Math.min(first.via().size(), second.via().size());
        for (var i = 0; sameSpot && i < steps; i++) {
            var step = first.via().get(i);
            if (!step.equals(second.via().get(i))) {
                return step.relation().startsWith(TemplateExpander.IN_CASE)
                        ? "; it is copied into each case: set 'id:' on each case instead"
                        : "; a template gives it at each use: build it from an arg"
                                + (isName ? ", or set 'name:' beside 'template:'" : "");
            }
        }
        return "";
    }
}
