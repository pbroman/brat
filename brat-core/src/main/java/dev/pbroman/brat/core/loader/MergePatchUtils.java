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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.util.JacksonUtils;

/**
 * The one merge rule of a suite document: how keys written at one place are laid over a tree that came
 * from another — {@code defaults:} under a request's own definition, and the keys of a template call
 * site or a case over what they expand to.
 * <p>
 * It is JSON Merge Patch (RFC 7386) with four departures, each stated on {@link #merge}: {@code null}
 * is a value rather than a deletion, deletion is {@link RemoveMarker} and may wait for a later merge, an
 * object at a position the caller names as discriminated is replaced whole when the patch names its
 * discriminator, and a list at a position the caller names as a union gains the patch's elements rather
 * than being replaced.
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
     * Where one value of a merged tree was taken from.
     *
     * @param side the input it was taken from
     * @param pointer its JSON Pointer in that input, relative to the input's root. The same as its pointer
     *        in the result, since a merge keeps the shape of the tree — except for an element a union
     *        appended, which sits at a later index in the result than in the patch
     */
    record Origin(Side side, String pointer) {}

    /**
     * A merged tree, with where each of its values came from.
     *
     * @param value the merged tree; may be {@code null} when the patch was {@code null}
     * @param origins where every value in {@code value} was taken from, keyed by its JSON Pointer in
     *        {@code value}, {@code ""} for the root; never {@code null}
     */
    record Merged(Object value, Map<String, Origin> origins) {}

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
     *   <li><strong>a map over anything else</strong> — no value, {@code null}, a scalar, a list or a pattern — is
     *       the patch merged over an empty map: the patch as it stands, any marker in it kept;</li>
     *   <li><strong>anything but a map</strong> — a scalar, a list, {@code null}, a marker, a
     *       {@link ShapePattern} — replaces the target whole, so a pattern is never merged into.
     *       A list is never merged item by item, and {@code null} is a value, never a deletion;</li>
     *   <li><strong>at a discriminated position</strong> — a pointer among {@code discriminators}'
     *       keys — a patch map that holds the key named for that position, with any value but a
     *       {@link RemoveMarker}, replaces the target whole, as a scalar would; one that does not merges
     *       by key as usual, so a marker there deletes the discriminator like any other key. So an
     *       {@code auth} patch naming a {@code type} brings none of the target's {@code args} with it,
     *       while one giving only {@code args} changes those args of the target's own type;</li>
     *   <li><strong>at a union position</strong> — a pointer in {@code unions} — a patch list over a target
     *       list is their union: the target's elements in their order, then each of the patch's elements the
     *       target does not hold, in the patch's order — a scalar counting as held when one with the same
     *       text is, so {@code 1} and {@code "1"} are one element. Two equal elements of the patch both stay, so a
     *       duplicate the author wrote is still there for a later check to find. Anything else at a union
     *       position merges by the rules above: a patch list over no list, or anything but a list over a
     *       list, replaces it, and a marker deletes it.</li>
     * </ul>
     * Whether an object is replaced or merged is decided by the patch and the position alone, never by
     * the target.
     * <p>
     * <strong>Origins.</strong> Every value in the result has one: a value taken whole from one input has
     * that input's side and its pointer there; a map built from both has the patch's side, since the patch is
     * what was written at the place the result describes, and so does a list a union built. An element a
     * union took from the patch has the pointer it had in the patch.
     * <p>
     * Neither input is modified, and the result shares no map or list with either.
     *
     * @param target the tree merged into, or {@code null} for no value
     * @param patch the keys laid over it, or {@code null}
     * @param discriminators the discriminated positions: a JSON Pointer relative to the root of this merge
     *        ({@code ""} for the root itself, {@code /auth}) mapped to the key that discriminates the object
     *        there ({@code type}, {@code func}); must not be {@code null}, may be empty
     * @param unions the union positions, as JSON Pointers relative to the root of this merge
     *        ({@code /tags}); must not be {@code null}, may be empty
     * @return the merged tree and the origin of each of its values; never {@code null}
     */
    static Merged merge(Object target, Object patch, Map<String, String> discriminators, Set<String> unions) {
        var origins = new LinkedHashMap<String, Origin>();
        var value = merge(target, patch, new Positions(discriminators, unions), "", origins);
        return new Merged(value, origins);
    }

    /** The positions a caller names for one merge: the discriminated ones, and the unions. */
    private record Positions(Map<String, String> discriminators, Set<String> unions) {}

    /**
     * Merges one level, as {@link #merge(Object, Object, Map, Set)} describes, recording origins.
     *
     * @param target the target's value here, or {@code null}
     * @param patch the patch's value here
     * @param positions the discriminated and the union positions
     * @param pointer the JSON Pointer of this level, the same in the result and in either input
     * @param origins the origins being recorded, added to
     * @return the merged value
     */
    private static Object merge(
            Object target, Object patch, Positions positions, String pointer, Map<String, Origin> origins) {
        if (positions.unions().contains(pointer)
                && target instanceof List<?> targetList
                && patch instanceof List<?> patchList) {
            return union(targetList, patchList, pointer, origins);
        }
        if (!(patch instanceof Map<?, ?> patchMap)
                || namesItsDiscriminator(patchMap, positions.discriminators().get(pointer))) {
            return copy(patch, pointer, pointer, Side.PATCH, origins);
        }
        origins.put(pointer, new Origin(Side.PATCH, pointer));
        var targetMap = target instanceof Map<?, ?> map ? map : Map.of();
        var result = new LinkedHashMap<String, Object>();
        for (var entry : targetMap.entrySet()) {
            var key = String.valueOf(entry.getKey());
            var child = pointer + "/" + JacksonUtils.pointerToken(key);
            if (!patchMap.containsKey(key)) {
                result.put(key, copy(entry.getValue(), child, child, Side.TARGET, origins));
            } else if (patchMap.get(key) != RemoveMarker.INSTANCE) {
                result.put(key, merge(entry.getValue(), patchMap.get(key), positions, child, origins));
            }
        }
        for (var entry : patchMap.entrySet()) {
            var key = String.valueOf(entry.getKey());
            if (!targetMap.containsKey(key)) {
                var child = pointer + "/" + JacksonUtils.pointerToken(key);
                result.put(key, merge(null, entry.getValue(), positions, child, origins));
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
     * The union of two lists at a union position: the target's elements in their order, then each of the
     * patch's elements the target does not hold, in the patch's order. Equal elements within the patch are
     * all kept. Two scalars are the same element when their text is, so {@code 1} and {@code "1"} are one:
     * they bind to the same text.
     * <p>
     * Records an origin for the list and for each element of the result. The list's is the patch's, at
     * {@code pointer}. An element's is the input it was taken from, at the index it had in that input,
     * which for an element taken from the patch is usually not its index in the result: target
     * {@code [a, b]} and patch {@code [b, c]} give {@code [a, b, c]}, and {@code c}, at {@code pointer/2}
     * in the result, is recorded as the patch's {@code pointer/1}.
     *
     * @param target the target's list
     * @param patch the patch's list
     * @param pointer the JSON Pointer of the list, the same in the result and in either input
     * @param origins the origins being recorded, added to
     * @return the union, a new list
     */
    private static List<Object> union(List<?> target, List<?> patch, String pointer, Map<String, Origin> origins) {
        origins.put(pointer, new Origin(Side.PATCH, pointer));
        var result = new ArrayList<>();
        for (var i = 0; i < target.size(); i++) {
            result.add(copy(target.get(i), pointer + "/" + result.size(), pointer + "/" + i, Side.TARGET, origins));
        }
        for (var i = 0; i < patch.size(); i++) {
            var element = patch.get(i);
            if (target.stream().noneMatch(held -> sameElement(held, element))) {
                result.add(copy(element, pointer + "/" + result.size(), pointer + "/" + i, Side.PATCH, origins));
            }
        }
        return result;
    }

    /**
     * Whether a union treats two elements as one: equal, or both scalars with the same text.
     *
     * @param one an element, or {@code null}
     * @param other an element, or {@code null}
     * @return whether they are one element
     */
    private static boolean sameElement(Object one, Object other) {
        if (Objects.equals(one, other)) {
            return true;
        }
        return isScalar(one) && isScalar(other) && String.valueOf(one).equals(String.valueOf(other));
    }

    private static boolean isScalar(Object value) {
        return value != null && !(value instanceof Map<?, ?>) && !(value instanceof List<?>);
    }

    /**
     * A copy of {@code value} sharing no map or list with it, recording every value in it as taken from
     * {@code side} at {@code source}, the pointer it had there.
     *
     * @param value the value to copy, or {@code null}
     * @param pointer its JSON Pointer in the result
     * @param source its JSON Pointer in the input it is taken from
     * @param side the input it is taken from
     * @param origins the origins being recorded, added to
     * @return the copy
     */
    private static Object copy(Object value, String pointer, String source, Side side, Map<String, Origin> origins) {
        origins.put(pointer, new Origin(side, source));
        if (value instanceof ShapePattern pattern) {
            return pattern.withContent(copy(pattern.content(), pointer, source, side, origins));
        }
        if (value instanceof Map<?, ?> map) {
            var copied = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                var token = "/" + JacksonUtils.pointerToken(String.valueOf(entry.getKey()));
                copied.put(
                        String.valueOf(entry.getKey()),
                        copy(entry.getValue(), pointer + token, source + token, side, origins));
            }
            return copied;
        }
        if (value instanceof List<?> list) {
            var copied = new ArrayList<>();
            for (var i = 0; i < list.size(); i++) {
                copied.add(copy(list.get(i), pointer + "/" + i, source + "/" + i, side, origins));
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
        return YamlTreeUtils.first(tree, value -> value == RemoveMarker.INSTANCE)
                .map(YamlTreeUtils.Match::pointer);
    }
}
