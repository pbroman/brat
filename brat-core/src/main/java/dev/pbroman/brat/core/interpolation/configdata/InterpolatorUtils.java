/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.configdata;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.ConfigData;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Require;
import dev.pbroman.brat.core.util.ResourceReader;

/**
 * Helper methods shared by {@code ConfigDataInterpolator} implementations.
 */
public final class InterpolatorUtils {

    /**
     * Outcomes for the func's arguments are keyed by dotted path, so an argument never collides with
     * a field outcome of the enclosing type.
     */
    /** The prefix of an {@code args} entry's outcome key, followed by the entry's name. */
    static final String ARGS_PREFIX = "args.";

    private InterpolatorUtils() {
        // utility class
    }

    /**
     * Checks that {@code target} is present and not already an interpolated copy.
     * <p>
     * The null check is a backstop, not the intended report: it cannot name what was null, since
     * {@code getClass()} on the argument is the very dereference it exists to prevent. A caller that
     * knows the field's name should say so itself — {@code RepeatUntilInterpolator} rejects a null
     * condition by name for exactly that reason. What this guarantees is only that a null never
     * leaves an interpolator as a {@code NullPointerException}, which the single-exception convention
     * does not admit.
     *
     * @param target the object to check
     * @throws BratException if {@code target} is {@code null}, or if
     *         {@code target.isInterpolated()} is {@code true}
     */
    public static void checkNotInterpolated(ConfigData target) {
        Require.nonNull(target, "Cannot interpolate a null ConfigData");
        if (target.isInterpolated()) {
            throw new BratException(String.format(
                    "This %s (%s) is already an interpolated copy",
                    target.getClass().getSimpleName(), target));
        }
    }

    /**
     * Interpolates every value in {@code map}, keeping each entry's full
     * {@link InterpolationOutcome} rather than just its resolved value.
     *
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param map the map whose values are to be interpolated, or {@code null}
     * @return a new map, same keys, each value replaced by its {@link InterpolationOutcome}; an
     *         empty map if {@code map} is {@code null}
     */
    public static Map<String, InterpolationOutcome> interpolateMapWithOutcomes(
            Interpolation interpolation, RuntimeData runtimeData, Map<String, String> map) {
        var result = new LinkedHashMap<String, InterpolationOutcome>();
        if (map == null) {
            return result;
        }
        for (var entry : map.entrySet()) {
            result.put(entry.getKey(), interpolation.outcome(entry.getValue(), runtimeData));
        }
        return result;
    }

    /**
     * Interpolates {@code value} and records it in {@code outcomes} under {@code field}, unless
     * {@code value} is {@code null}.
     *
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the map to record the outcome in, keyed by {@code field}
     * @param field the key to record the outcome under
     * @param value the value to interpolate, or {@code null}
     * @return the outcome, or {@code null} if {@code value} was {@code null}
     */
    public static InterpolationOutcome interpolateIfPresent(
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes,
            String field,
            String value) {
        if (value == null) {
            return null;
        }
        var outcome = interpolation.outcome(value, runtimeData);
        outcomes.put(field, outcome);
        return outcome;
    }

    /**
     * Interpolates a text field that exists only to be shown, such as an assertion's {@code message},
     * and records its outcome in {@code outcomes} under {@code field} unless {@code value} is
     * {@code null}.
     * <p>
     * What is returned is what the field will display, so it never holds a secret: when any token in
     * {@code value} resolved to a secret, the authored text is returned unchanged — its
     * {@code ${…}} expressions name the secret without revealing it — and every other token in it
     * stays unresolved too. Otherwise the resolved text is returned. The recorded outcome is the
     * interpolation's own either way, with its masked {@code reportingString}.
     *
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the map to record the outcome in — <strong>mutated</strong>: one entry is added
     *        under {@code field} when {@code value} is not {@code null}
     * @param field the key to record the outcome under
     * @param value the authored text, or {@code null}
     * @return the resolved text, or {@code value} itself if a token in it resolved to a secret;
     *         {@code null} if {@code value} was {@code null}
     * @throws BratException if the text resolved to a {@code null} value
     */
    public static String interpolateDisplayText(
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes,
            String field,
            String value) {
        var outcome = interpolateIfPresent(interpolation, runtimeData, outcomes, field, value);
        if (outcome != null && outcome.containsSecret()) {
            return value;
        }
        return asStringOrNull(outcome);
    }

    /**
     * Returns the outcome as string, or {@code null} if there is no outcome at all.
     * <p>
     * The {@code null} it answers for is the <em>outcome</em>'s, meaning the field was not authored.
     * An outcome that exists but holds a {@code null} <em>value</em> is a different thing and is not
     * absorbed here: it throws, because every caller of this method is populating a field that has to
     * be text.
     *
     * @param outcome an outcome, or {@code null}
     * @return {@link InterpolationOutcome#asString()}, or {@code null} if {@code outcome} is
     *         {@code null}
     * @throws BratException if {@code outcome} is present and its
     *         value is {@code null}
     */
    public static String asStringOrNull(InterpolationOutcome outcome) {
        return outcome == null ? null : outcome.asString();
    }

    /**
     * Interpolates an operand of any shape: resolves the {@code ${…}} tokens in its strings, and leaves
     * everything else as the author wrote it.
     * <p>
     * A number or a boolean cannot hold a token, so {@code 200} stays the number and {@code true} the boolean.
     * A string that is a single token becomes the value it resolves to, with that value's type; a token inside
     * other text yields a string. A mapping or a sequence is walked and rebuilt with its structure and its keys
     * intact, so a structured operand stays comparable as a structure rather than as its text form.
     * A {@link ShapePattern} is rebuilt as the same pattern around its interpolated content, which has the
     * pattern's own path.
     * <p>
     * <strong>What is recorded</strong> depends on where a value stands:
     * <ul>
     *   <li>an operand that is itself a scalar always gets an outcome, under {@code path}. For a number or a
     *       boolean, its reporting string is the value written out;</li>
     *   <li>inside a mapping, a sequence or a pattern, a string gets one only if interpolation made something of it
     *       — its value changed, its reporting string differs from the string, or a secret was involved — keyed by
     *       dotted path ({@code b.address.street}, {@code b[0].id}). Every other value in there is as the
     *       author wrote it, and gets none.</li>
     * </ul>
     *
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the map to record outcomes in, mutated
     * @param path the path of this value, used as the outcome key for a scalar
     * @param value the value to interpolate, of any shape, or {@code null}
     * @return the interpolated value, structure preserved; {@code null} if {@code value} was
     *         {@code null}
     * @throws BratException if a string in {@code value} cannot be interpolated
     */
    public static Object interpolateStructure(
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes,
            String path,
            Object value) {
        return switch (value) {
            case null -> null;
            case String text ->
                interpolateIfPresent(interpolation, runtimeData, outcomes, path, text)
                        .value();
            case Map<?, ?> map -> walked(interpolation, runtimeData, outcomes, path, map);
            case List<?> list -> walked(interpolation, runtimeData, outcomes, path, list);
            case ShapePattern pattern -> walked(interpolation, runtimeData, outcomes, path, pattern);
            default -> literalOperand(outcomes, path, value);
        };
    }

    /**
     * Records an operand that is a number or a boolean, and returns it as it is.
     */
    private static Object literalOperand(Map<String, InterpolationOutcome> outcomes, String path, Object value) {
        outcomes.put(path, new InterpolationOutcome(value, String.valueOf(value)));
        return value;
    }

    /**
     * Interpolates a value inside a structured operand, as {@link #interpolateStructure} documents it.
     */
    private static Object walked(
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes,
            String path,
            Object value) {
        return switch (value) {
            case Map<?, ?> map -> {
                var interpolated = new LinkedHashMap<Object, Object>();
                for (var entry : map.entrySet()) {
                    var child = path + "." + entry.getKey();
                    interpolated.put(
                            entry.getKey(), walked(interpolation, runtimeData, outcomes, child, entry.getValue()));
                }
                yield interpolated;
            }
            case List<?> list -> {
                var interpolated = new ArrayList<>();
                for (var i = 0; i < list.size(); i++) {
                    var child = path + "[" + i + "]";
                    interpolated.add(walked(interpolation, runtimeData, outcomes, child, list.get(i)));
                }
                yield interpolated;
            }
            case ShapePattern pattern ->
                pattern.withContent(walked(interpolation, runtimeData, outcomes, path, pattern.content()));
            case String text -> nestedString(interpolation, runtimeData, outcomes, path, text);
            case null, default -> value;
        };
    }

    /**
     * Interpolates a string inside a structured operand, recording it only if interpolation made something of it.
     */
    private static Object nestedString(
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes,
            String path,
            String text) {
        var outcome = interpolation.outcome(text, runtimeData);
        var untouched = new InterpolationOutcome(text, text);
        if (!outcome.equals(untouched)) {
            outcomes.put(path, outcome);
        }
        return outcome.value();
    }

    /**
     * Interpolates an {@code args} bag, recording one outcome per entry.
     * <p>
     * Every discriminated type carrying an {@code args} bag interpolates it identically — same
     * outcome-key prefix, same rejection of a valueless argument — so this lives here rather than in
     * each interpolator. Both {@code Condition} and {@code ChainedCondition} use it.
     * <p>
     * An argument's value is always interpolated as a scalar, never walked as a structure: an
     * {@code args} bag is {@code Map<String, String>} by declaration, so there is nothing to walk.
     *
     * @param args the bag to interpolate; an empty map is valid and contributes nothing
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @param outcomes the map to record outcomes in — <strong>mutated</strong>: one entry is added
     *        per argument, keyed {@code args.<name>}, so an argument can never collide with a field
     *        outcome of the enclosing type
     * @return a new, mutable map of argument name to interpolated value, in the iteration order of
     *         {@code args}. Never {@code null}, and holds no {@code null} value; empty when
     *         {@code args} is empty
     * @throws BratException if an {@code args} entry has a
     *         {@code null} value. This is deliberate rather than treating it as absent: a key the
     *         author wrote with nothing after it is a mistake, and an unread argument would otherwise
     *         never reach a point of use
     */
    public static Map<String, String> interpolateArgs(
            Map<String, String> args,
            Interpolation interpolation,
            RuntimeData runtimeData,
            Map<String, InterpolationOutcome> outcomes) {
        var argsValues = new LinkedHashMap<String, String>();
        for (var arg : args.entrySet()) {
            Require.nonNull(arg.getValue(), "The argument '" + arg.getKey() + "' has no value");
            var outcome = interpolateIfPresent(
                    interpolation, runtimeData, outcomes, ARGS_PREFIX + arg.getKey(), arg.getValue());
            argsValues.put(arg.getKey(), outcome.asString());
        }
        return argsValues;
    }

    /**
     * Reads the body file at {@code location} and interpolates its content.
     * <p>
     * This is the whole of what a {@code body: {file: …}} entry becomes: the caller has already
     * interpolated the <em>path</em>, and this resolves it against the suite, reads it, and
     * interpolates the <em>content</em> — so a body file may hold {@code ${…}} tokens exactly as an
     * inline body may. The read happens here rather than in a request handler because this is the
     * only component holding both the resolved path and an {@link Interpolation}.
     * <p>
     * <strong>The outcome names the path, never the content.</strong> {@link InterpolationOutcome#value()}
     * carries the interpolated content, while {@link InterpolationOutcome#reportingString()} carries
     * {@code <resolved location> → <size>} — for example
     * {@code file:bodies/create-order.json → 2.1 kB}. A body file is exactly the kind of file that
     * holds a credential, and a reporting string travels into logs and reports.
     *
     * @param location the {@code file} entry's value, already interpolated; must not be {@code null} or
     *        blank
     * @param interpolation the interpolation implementation, applied to the file's content
     * @param runtimeData the runtime data, read for the suite's own location so that a bare
     *        {@code location} resolves relative to the suite file
     * @return an outcome whose value is the file's interpolated content and whose reporting string
     *         names the resolved location and the content's size. Never {@code null}; an empty file
     *         yields an outcome with empty content rather than {@code null}
     * @throws BratException if {@code location} is {@code null} or
     *         blank; if it is bare and the runtime data carries no suite location; if no resource
     *         exists there or it cannot be read; or if interpolating the content fails. Every message
     *         names the location and none quotes the content
     */
    public static InterpolationOutcome interpolatedBodyFile(
            String location, Interpolation interpolation, RuntimeData runtimeData) {
        Require.nonBlank(location, "A body file's location may not be blank");
        var resolved = ResourceReader.resolve(location, runtimeData.getSuiteLocation());
        var outcome = interpolation.outcome(ResourceReader.readFileToString(resolved), runtimeData);
        // The path and the size, never the content: this string travels into logs and reports, and a
        // body file is exactly the kind that holds a credential.
        return new InterpolationOutcome(
                outcome.value(), resolved + " → " + sizeOf(outcome.asString()), outcome.containsSecret());
    }

    /**
     * Renders a payload's size for a reporting string.
     *
     * @param content the payload
     * @return the size of {@code content} in UTF-8 bytes, in bytes below a kilobyte and in kB above
     */
    private static String sizeOf(String content) {
        var bytes = content.getBytes(StandardCharsets.UTF_8).length;
        return bytes < 1000 ? bytes + " B" : String.format(Locale.ROOT, "%.1f kB", bytes / 1000.0);
    }
}
