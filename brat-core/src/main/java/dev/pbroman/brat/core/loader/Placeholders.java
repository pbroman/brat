/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import dev.pbroman.brat.core.interpolation.TokenScanner;
import org.apache.commons.lang3.StringUtils;

/**
 * The grammar of a template placeholder, {@code {{name}}}, on one string: finding placeholders, telling a
 * string that is one, and replacing them with text.
 * <p>
 * A placeholder is <code>{{</code>, then any text holding neither <code>{</code> nor <code>}</code>, then
 * <code>}}</code>. What is between the braces, trimmed, is its <em>content</em>, and the placeholder is
 * <em>named</em> when the content matches {@link #NAME}: {@code {{user}}} and {@code {{ user }}} name
 * {@code user}, while <code>{{}}</code>, {@code {{ a b }}} and {@code {{1x}}} are placeholders naming nothing.
 */
final class Placeholders {

    /** What a placeholder's content must match to name an arg: {@code [A-Za-z_][A-Za-z0-9_-]*}. */
    static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");

    /** What a placeholder opens with. */
    static final String OPENING = "{{";

    /** What a placeholder closes with. */
    static final String CLOSING = "}}";

    /** A placeholder: <code>{{</code>, text holding no brace, <code>}}</code>; group 1 is the content. */
    private static final Pattern PLACEHOLDER =
            Pattern.compile(Pattern.quote(OPENING) + "([^{}]*)" + Pattern.quote(CLOSING));

    private static final String DOLLAR = "$";

    /** What makes a {@code $} before it part of an escape: a token opener, escaped or not. */
    private static final Pattern OPENER_AHEAD = Pattern.compile("\\$+\\{");

    private Placeholders() {
        // static helpers only
    }

    /**
     * One placeholder in a string.
     *
     * @param content what was written between the braces, trimmed; never {@code null}
     * @param start the index of its first <code>{</code> in the string
     * @param end the index after its last <code>}</code>
     * @param inToken whether it stands inside a {@code ${…}} token of the string, as
     *        {@link TokenScanner#tokensIn(String)} finds them: its start lies within a token's span. So a
     *        token opener nothing closes holds no placeholder, and a literal brace inside a token counts as
     *        the interpolation engine counts it
     */
    record Placeholder(String content, int start, int end, boolean inToken) {

        /**
         * Whether the content names an arg.
         *
         * @return whether {@code content} matches {@link #NAME}
         */
        boolean named() {
            return NAME.matcher(content).matches();
        }

        /**
         * The placeholder as it reads in a message.
         *
         * @return {@code {{content}}}, whatever spacing it was written with
         */
        String written() {
            return OPENING + content + CLOSING;
        }
    }

    /**
     * Finds every placeholder in {@code text}, named or not.
     * <p>
     * Placeholders are found left to right and do not overlap; in {@code {{{x}}}} the placeholder is the
     * {@code {{x}}} starting at index 1. A <code>{{</code> with no <code>}}</code> after it, before the next brace,
     * starts no placeholder.
     *
     * @param text the string to scan; must not be {@code null}
     * @return the placeholders in the order they appear; empty when there is none; never {@code null}
     */
    static List<Placeholder> scan(String text) {
        var tokens = TokenScanner.tokensIn(text);
        var result = new ArrayList<Placeholder>();
        var matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            var start = matcher.start();
            var inToken = tokens.stream().anyMatch(token -> token.start() <= start && start < token.end());
            result.add(new Placeholder(matcher.group(1).strip(), start, matcher.end(), inToken));
        }
        return result;
    }

    /**
     * The name of the placeholder {@code text} consists of, when it consists of exactly one named
     * placeholder and nothing else — not even spaces outside the braces.
     *
     * @param text the string; must not be {@code null}
     * @return the name, or empty when {@code text} is anything else
     */
    static Optional<String> whole(String text) {
        var placeholders = scan(text);
        if (placeholders.size() == 1) {
            var first = placeholders.getFirst();
            if (first.start() == 0 && first.end() == text.length() && first.named()) {
                return Optional.of(first.content());
            }
        }
        return Optional.empty();
    }

    /**
     * Replaces each named placeholder in {@code text} whose name {@code values} holds with that value.
     * <p>
     * A placeholder naming nothing, or a name {@code values} does not hold, stays as written. Replaced text
     * is not scanned again, so a value holding {@code {{x}}} is inserted as it is.
     * <p>
     * <strong>A {@code $} a value ends in stays a literal {@code $}</strong>: directly before a {@code $} that
     * leads to an opening brace, each is written twice, as {@link TokenScanner} reads a literal one. So with
     * {@code $} for {@code currency}, {@code {{currency}}${vars.price}} becomes {@code $$${vars.price}}, a dollar
     * sign and the price, rather than an escaped token.
     *
     * @param text the string; must not be {@code null}
     * @param values the text for each name; must not be {@code null}
     * @return the string with those placeholders replaced; equal to {@code text} when nothing was replaced
     */
    static String replace(String text, Map<String, String> values) {
        var replaced = new StringBuilder();
        var endingInDollar = new ArrayDeque<Inserted>();
        var index = 0;
        for (var placeholder : scan(text)) {
            if (placeholder.named() && values.containsKey(placeholder.content())) {
                var value = values.get(placeholder.content());
                replaced.append(text, index, placeholder.start()).append(value);
                if (value.endsWith(DOLLAR)) {
                    endingInDollar.push(new Inserted(value, replaced.length()));
                }
                index = placeholder.end();
            }
        }
        replaced.append(text.substring(index));
        // Last first, so that doubling one moves none of those still to come.
        for (var inserted : endingInDollar) {
            if (OPENER_AHEAD
                    .matcher(replaced)
                    .region(inserted.end(), replaced.length())
                    .lookingAt()) {
                var dollars = inserted.value().length()
                        - StringUtils.stripEnd(inserted.value(), DOLLAR).length();
                replaced.insert(inserted.end(), DOLLAR.repeat(dollars));
            }
        }
        return replaced.toString();
    }

    /**
     * A value put in place of a placeholder.
     *
     * @param value the value
     * @param end the index after its last character in the text it was put into
     */
    private record Inserted(String value, int end) {}
}
