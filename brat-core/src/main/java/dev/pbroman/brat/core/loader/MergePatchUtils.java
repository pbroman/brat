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
import java.util.Optional;

import dev.pbroman.brat.core.util.JacksonUtils;

/**
 * The one merge rule of a suite document: how keys written at one place are laid over a tree that came
 * from another — {@code defaults:} under a request's own definition, and the keys of a template call
 * site or a case over what they expand to.
 * <p>
 * It is JSON Merge Patch (RFC 7386) with three departures, each stated on {@link #merge}: {@code null}
 * is a value rather than a deletion, deletion is {@link RemoveMarker} and may wait for a later merge, and
 * an object at a position the caller names as discriminated is replaced whole when the patch names its
 * discriminator.
 */
final class MergePatchUtils {

    private MergePatchUtils() {
        // static helpers only
    }

    /**
     * Which input a value in a merged tree was taken from.
     */
    enum Side {
        /** The tree merged into. */
        TARGET,
        /** The keys laid over it. */
        PATCH
    }

    /**
     * A merged tree, with where each of its values came from.
     *
     * @param value the merged tree; may be {@code null} when the patch was {@code null}
     * @param origins the input every value in {@code value} was taken from, keyed by its JSON Pointer,
     *        {@code ""} for the root — the same pointer in the result and in that input, since a merge
     *        keeps the shape of the tree; never {@code null}
     */
    record Merged(Object value, Map<String, Side> origins) {}

    /**
     * Lays {@code patch} over {@code target}.
     * <p>
     * <strong>The rule</strong>, applied at every level from the root down:
     * <ul>
     *   <li><strong>a map over a map</strong> merges key by key. The result holds the target's keys in
     *       the target's order, then the keys only the patch has, in the patch's order. For each key:
     *       <ul>
     *         <li>only in the target: kept as it is;</li>
     *         <li>{@link RemoveMarker} in the patch and the key in the target: the key is gone from the
     *             result;</li>
     *         <li>{@link RemoveMarker} in the patch and the key not in the target: the marker is kept in
     *             the result, under that key, for a later merge to consume — a merge never fails for a
     *             marker that finds nothing;</li>
     *         <li>any other value in the patch: merged over the target's value by this same rule, or
     *             simply taken when the target has no such key;</li>
     *       </ul></li>
     *   <li><strong>a map over anything else</strong> — no value, {@code null}, a scalar or a list — is
     *       the patch merged over an empty map: the patch as it stands, any marker in it kept;</li>
     *   <li><strong>anything but a map</strong> — a scalar, a list, {@code null}, a marker — replaces
     *       the target whole. A list is never merged item by item, and {@code null} is a value, never a
     *       deletion;</li>
     *   <li><strong>at a discriminated position</strong> — a pointer among {@code discriminators}'
     *       keys — a patch map that holds the key named for that position, with any value but a
     *       {@link RemoveMarker}, replaces the target whole, as a scalar would; one that does not merges
     *       by key as usual, so a marker there deletes the discriminator like any other key. So an
     *       {@code auth} patch naming a {@code type} brings none of the target's {@code args} with it,
     *       while one giving only {@code args} changes those args of the target's own type.</li>
     * </ul>
     * Whether an object is replaced or merged is decided by the patch and the position alone, never by
     * the target.
     * <p>
     * <strong>Origins.</strong> Every value in the result has one: a value taken whole from one input has
     * that input's side; a map built from both has the patch's side, since the patch is what was written at
     * the place the result describes.
     * <p>
     * Neither input is modified, and the result shares no map or list with either.
     *
     * @param target the tree merged into, or {@code null} for no value
     * @param patch the keys laid over it, or {@code null}
     * @param discriminators the discriminated positions: a JSON Pointer relative to the root of this merge
     *        ({@code ""} for the root itself, {@code /auth}) mapped to the key that discriminates the object
     *        there ({@code type}, {@code func}); must not be {@code null}, may be empty
     * @return the merged tree and the origin of each of its values; never {@code null}
     */
    static Merged merge(Object target, Object patch, Map<String, String> discriminators) {
        var origins = new LinkedHashMap<String, Side>();
        var value = merge(target, patch, discriminators, "", origins);
        return new Merged(value, origins);
    }

    /**
     * Merges one level, as {@link #merge(Object, Object, Map)} describes, recording origins.
     *
     * @param target the target's value here, or {@code null}
     * @param patch the patch's value here
     * @param discriminators the discriminated positions
     * @param pointer the JSON Pointer of this level, the same in the result and in either input
     * @param origins the origins being recorded, added to
     * @return the merged value
     */
    private static Object merge(
            Object target,
            Object patch,
            Map<String, String> discriminators,
            String pointer,
            Map<String, Side> origins) {
        if (!(patch instanceof Map<?, ?> patchMap) || namesItsDiscriminator(patchMap, discriminators.get(pointer))) {
            return copy(patch, pointer, Side.PATCH, origins);
        }
        origins.put(pointer, Side.PATCH);
        var targetMap = target instanceof Map<?, ?> map ? map : Map.of();
        var result = new LinkedHashMap<String, Object>();
        for (var entry : targetMap.entrySet()) {
            var key = String.valueOf(entry.getKey());
            var child = pointer + "/" + JacksonUtils.pointerToken(key);
            if (!patchMap.containsKey(key)) {
                result.put(key, copy(entry.getValue(), child, Side.TARGET, origins));
            } else if (patchMap.get(key) != RemoveMarker.INSTANCE) {
                result.put(key, merge(entry.getValue(), patchMap.get(key), discriminators, child, origins));
            }
        }
        for (var entry : patchMap.entrySet()) {
            var key = String.valueOf(entry.getKey());
            if (!targetMap.containsKey(key)) {
                var child = pointer + "/" + JacksonUtils.pointerToken(key);
                result.put(key, merge(null, entry.getValue(), discriminators, child, origins));
            }
        }
        return result;
    }

    /** Whether a patch map names the discriminator of its position, with anything but a marker. */
    private static boolean namesItsDiscriminator(Map<?, ?> patch, String discriminator) {
        return discriminator != null
                && patch.containsKey(discriminator)
                && patch.get(discriminator) != RemoveMarker.INSTANCE;
    }

    /**
     * A copy of {@code value} sharing no map or list with it, recording every value in it as taken from
     * {@code side} at the same pointer.
     *
     * @param value the value to copy, or {@code null}
     * @param pointer its JSON Pointer
     * @param side the input it is taken from
     * @param origins the origins being recorded, added to
     * @return the copy
     */
    private static Object copy(Object value, String pointer, Side side, Map<String, Side> origins) {
        origins.put(pointer, side);
        if (value instanceof Map<?, ?> map) {
            var copied = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                var key = String.valueOf(entry.getKey());
                copied.put(key, copy(entry.getValue(), pointer + "/" + JacksonUtils.pointerToken(key), side, origins));
            }
            return copied;
        }
        if (value instanceof List<?> list) {
            var copied = new ArrayList<>();
            for (var i = 0; i < list.size(); i++) {
                copied.add(copy(list.get(i), pointer + "/" + i, side, origins));
            }
            return copied;
        }
        return value;
    }

    /**
     * Finds the first {@link RemoveMarker} left in a tree, in document order — depth first, a map's keys
     * in their order, a list's items by index.
     *
     * @param tree the tree to search, or {@code null}
     * @return the JSON Pointer of the first marker, or empty when there is none
     */
    static Optional<String> firstRemove(Object tree) {
        return firstRemove(tree, "");
    }

    private static Optional<String> firstRemove(Object node, String pointer) {
        if (node == RemoveMarker.INSTANCE) {
            return Optional.of(pointer);
        }
        if (node instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                var found = firstRemove(
                        entry.getValue(), pointer + "/" + JacksonUtils.pointerToken(String.valueOf(entry.getKey())));
                if (found.isPresent()) {
                    return found;
                }
            }
        } else if (node instanceof List<?> list) {
            for (var i = 0; i < list.size(); i++) {
                var found = firstRemove(list.get(i), pointer + "/" + i);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }
}
