/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition;

import dev.pbroman.brat.core.exception.BratException;
import org.apache.commons.lang3.Strings;

import static dev.pbroman.brat.core.util.Constants.IS_PREFIX;
import static dev.pbroman.brat.core.util.Constants.NEGATION_PATTERN;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * A condition func's name in the form spellings are compared in: lower case, its negation read off, and one
 * optional leading {@code is} stripped.
 *
 * @param normalised the name to compare by, such as {@code equalto} for {@code isNotEqualTo}; not the canonical
 *        spelling a rule registers, which is {@code isEqualTo}; never {@code null}
 * @param unstripped the same before {@code is} was stripped, for a name whose leading {@code is} is part of
 *        it; never {@code null}
 * @param negated whether the spelling negates the func
 */
public record FuncName(String normalised, String unstripped, boolean negated) {

    private static final String IS_NOT_PREFIX = IS_PREFIX + "not";

    /**
     * Reads a func name in any spelling.
     * <p>
     * The name is lowercased and trimmed. The negation is read first: a leading {@code isNot} stands for
     * {@code is} negated, a leading {@code not} or {@code !} for what follows it negated. Then one leading
     * {@code is} is stripped from what remains. Only one negation is read, so {@code !isNotEqualTo} is the
     * negation of a func called {@code isNotEqualTo}.
     *
     * @param spelling the name as it was written; must not be {@code null}
     * @return the name read
     * @throws BratException if {@code spelling} is {@code null}
     */
    public static FuncName parse(String spelling) {
        nonNull(spelling, "The name of a func must not be null");
        var unstripped = spelling.toLowerCase().trim();
        var negated = false;
        // Read before stripping 'is': isNotIsoDateTime is isIsoDateTime negated, and stripping on both
        // sides of the negation would make it 'odatetime'.
        if (unstripped.startsWith(IS_NOT_PREFIX)) {
            unstripped = IS_PREFIX + unstripped.substring(IS_NOT_PREFIX.length());
            negated = true;
        } else {
            var matcher = NEGATION_PATTERN.matcher(unstripped);
            if (matcher.find()) {
                unstripped = matcher.group(2);
                negated = true;
            }
        }
        return new FuncName(Strings.CS.removeStart(unstripped, IS_PREFIX), unstripped, negated);
    }

    /**
     * Whether this spelling reaches the func registered as {@code canonical}, negated or not.
     *
     * @param canonical a func's canonical spelling, such as {@code isEqualTo}; must not be {@code null}
     * @return whether the two name the same func
     * @throws BratException if {@code canonical} is {@code null}
     */
    public boolean names(String canonical) {
        var key = parse(canonical).normalised();
        return key.equals(normalised) || key.equals(unstripped);
    }
}
