/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.util.JacksonUtils;
import org.apache.commons.lang3.StringUtils;
import org.snakeyaml.engine.v2.nodes.Tag;
import org.snakeyaml.engine.v2.resolver.ScalarResolver;
import org.snakeyaml.engine.v2.schema.CoreSchema;

/**
 * Prints an expanded suite document as YAML a suite author can read, save and load again: the tree in block
 * style, with a comment above each value that came from somewhere other than the value holding it.
 */
final class ExpandedSuitePrinter {

    /** What the header line says after the document's origin. */
    static final String HEADER = "expanded: templates, cases and defaults applied";

    private ExpandedSuitePrinter() {
        // static helpers only
    }

    /**
     * Returns {@code document}'s tree printed as YAML.
     * <p>
     * <strong>The header.</strong> The first line is a comment naming the document:
     * {@code # <origin>, expanded: templates, cases and defaults applied}, or {@code # expanded: …} alone when
     * {@code origin} is {@code null}.
     * <p>
     * <strong>Layout.</strong> Block style, indented two spaces per level, each mapping's keys in their order.
     * An entry whose value is a mapping or a list that is not empty has the value on the lines after its key,
     * a list's items indented two spaces under the key. A list item that is a mapping or a list that is not
     * empty begins on the item's own line: {@code - name: create}, {@code - - a}. An empty mapping is written
     * {@code {}} and an empty list {@code []}, the only flow style used. No anchors or aliases, and no
     * tags but the patterns'.
     * <p>
     * <strong>Patterns.</strong> A {@link ShapePattern} is written as its tag, after the key's colon or the item's
     * dash, then what it holds, laid out as an entry's value is: {@code id: !is uuid} and {@code - !is uuid} on one
     * line, a mapping or a list that is not empty on the lines after, indented two spaces under the key or the
     * dash, and nothing for a pattern holding nothing ({@code id: !any}). It gets no comment of its own beside its
     * content's, the two being one value to the index.
     * <p>
     * <strong>Values.</strong> Each written so that YAML reads it back as the same value:
     * <ul>
     *   <li>a string plain where YAML reads the plain text back as that same string, on one line; a string
     *       holding a line break as a literal block ({@code |}), with the indicators it needs, where one reads
     *       back exactly; any other string double-quoted, with escapes. A key is a string written the same
     *       way, never as a block;</li>
     *   <li>a number in plain notation, its scale kept: {@code 9.90} as {@code 9.90}, {@code 1E+3} as
     *       {@code 1000};</li>
     *   <li>a boolean as {@code true} or {@code false}, and a {@code null} as {@code null}.</li>
     * </ul>
     * <p>
     * <strong>Comments.</strong> Each value is compared with the value holding it — its parent, and for the
     * root the suite's own values — by where it came from: its position's file, and its chain of steps
     * ({@value TemplateExpander#USED}, {@value TemplateExpander#IN_CASE}, {@value SuiteDefaults#INHERITED_BY}),
     * each with its relation and position; lines and columns of the value's own position do not count. A
     * value whose index has no position compares as its parent does. A value that differs gets a comment
     * line {@code # <position>}, its position rendered as a loader error renders it, the file left out when it
     * is {@code origin}, a line break in it written as a space:
     * {@code # file:/…/temp-user.brat-template.yaml line 2, column 5, used at line 3, column 5}. So the
     * suite's own values get none, the first value of a template's or a case's request gets one and the
     * values inside it none, and a call-site key, a case key or an inherited default inside such a request
     * gets its own. A comment is a line of its own, indented as the line it stands above: the line the value
     * begins on — an entry's key line, a list item's {@code - } line. Where several values begin on one line
     * (a list item and the first key of the mapping it holds), their comments stand above it in that order,
     * outermost first.
     * <p>
     * <strong>Reading it back.</strong> The text, composed by {@link YamlComposer} within limits its size
     * fits, gives {@code document}'s tree: the same mappings with their keys in the same order, the same
     * lists, strings, booleans, {@code null}s and patterns, and numbers of the same value. It ends with a line break.
     * {@code document} is not modified.
     *
     * @param document an expanded suite document, as {@link SuiteExpander#expand} returns one: its root a
     *        mapping, its tree made of mappings with string keys, lists, strings, numbers, booleans,
     *        {@code null}s and patterns {@link ShapePatternChecks} accepts; must not be {@code null}
     * @param origin what to call the document in the header and in its positions, or {@code null}
     * @return the YAML; never {@code null}
     */
    static String print(YamlDocument document, String origin) {
        var printer = new Printer(document.positions(), origin);
        printer.line("# " + (origin == null ? HEADER : origin + ", " + HEADER));
        printer.root((Map<?, ?>) document.root());
        return printer.text.toString();
    }

    /**
     * Where a value came from, as the comments compare it: its file and its chain of steps.
     *
     * @param file the value's file, the document's origin for its own values
     * @param via the chain of steps
     */
    private record Provenance(String file, List<SourcePosition.Via> via) {}

    /** One printing of one document: the index it reads and the text it builds. */
    private static final class Printer {

        private static final ScalarResolver RESOLVER = new CoreSchema().getScalarResolver();
        private static final String INDICATORS = "-?:,[]{}#&*!|>'\"%@`";
        private static final int STEP = 2;

        private final SourceIndex positions;
        private final String origin;
        private final StringBuilder text = new StringBuilder();

        Printer(SourceIndex positions, String origin) {
            this.positions = positions;
            this.origin = origin;
        }

        void root(Map<?, ?> root) {
            if (root.isEmpty()) {
                line("{}");
            } else {
                mapping(root, "", new Provenance(origin, List.of()), 0, null, 0, List.of());
            }
        }

        /**
         * Writes a mapping that is not empty, its entries at {@code indent}.
         *
         * @param map the mapping
         * @param pointer its pointer
         * @param provenance where it came from
         * @param indent the indentation of its entries
         * @param firstPrefix what the first entry's line begins with, or {@code null} for the indentation
         * @param commentIndent the indentation of the comments above the first entry's line
         * @param pending comments of the values beginning on the first entry's line, outermost first
         */
        private void mapping(
                Map<?, ?> map,
                String pointer,
                Provenance provenance,
                int indent,
                String firstPrefix,
                int commentIndent,
                List<String> pending) {
            var first = true;
            for (var entry : map.entrySet()) {
                var key = String.valueOf(entry.getKey());
                var childPointer = pointer + "/" + JacksonUtils.pointerToken(key);
                var child = provenanceOf(childPointer, provenance);
                var comments = commentsOn(first ? pending : List.of(), childPointer, child, provenance);
                comments(comments, first ? commentIndent : indent);
                var prefix = first && firstPrefix != null ? firstPrefix : spaces(indent);
                entryValue(entry.getValue(), childPointer, child, indent, prefix + key(key) + ":");
                first = false;
            }
        }

        /**
         * Writes the value of a mapping entry whose key is written as {@code head}.
         *
         * @param value the value
         * @param pointer its pointer
         * @param provenance where it came from
         * @param indent the indentation of the entry
         * @param head the entry's line up to and including the colon
         */
        private void entryValue(Object value, String pointer, Provenance provenance, int indent, String head) {
            if (value instanceof ShapePattern pattern) {
                pattern(pattern, pointer, provenance, indent, head);
            } else if (value instanceof Map<?, ?> map && !map.isEmpty()) {
                line(head);
                mapping(map, pointer, provenance, indent + STEP, null, indent + STEP, List.of());
            } else if (value instanceof List<?> list && !list.isEmpty()) {
                line(head);
                sequence(list, pointer, provenance, indent + STEP, null, indent + STEP, List.of());
            } else if (value instanceof String string && isLiteralBlock(string)) {
                literalBlock(string, head + " ", indent + STEP);
            } else {
                line(head + " " + inline(value));
            }
        }

        /**
         * Writes a pattern, its tag on the line {@code head} begins and what it holds after that.
         *
         * @param pattern the pattern
         * @param pointer its pointer, and its content's
         * @param provenance where it came from
         * @param indent the indentation of the entry or the item it is the value of
         * @param head the line up to and including the entry's colon or the item's dash
         */
        private void pattern(ShapePattern pattern, String pointer, Provenance provenance, int indent, String head) {
            var tagged = head + " " + pattern.kind().tag();
            if (pattern.content() == null) {
                line(tagged);
            } else {
                entryValue(pattern.content(), pointer, provenance, indent, tagged);
            }
        }

        /**
         * Writes a list that is not empty, its items' dashes at {@code indent}.
         *
         * @param list the list
         * @param pointer its pointer
         * @param provenance where it came from
         * @param indent the indentation of its items
         * @param firstPrefix what the first item's line begins with, or {@code null} for the indentation
         * @param commentIndent the indentation of the comments above the first item's line
         * @param pending comments of the values beginning on the first item's line, outermost first
         */
        private void sequence(
                List<?> list,
                String pointer,
                Provenance provenance,
                int indent,
                String firstPrefix,
                int commentIndent,
                List<String> pending) {
            for (var i = 0; i < list.size(); i++) {
                var first = i == 0;
                var item = list.get(i);
                var childPointer = pointer + "/" + i;
                var child = provenanceOf(childPointer, provenance);
                var comments = commentsOn(first ? pending : List.of(), childPointer, child, provenance);
                var itemCommentIndent = first ? commentIndent : indent;
                var prefix = (first && firstPrefix != null ? firstPrefix : spaces(indent)) + "- ";
                if (item instanceof Map<?, ?> map && !map.isEmpty()) {
                    mapping(map, childPointer, child, indent + STEP, prefix, itemCommentIndent, comments);
                } else if (item instanceof List<?> nested && !nested.isEmpty()) {
                    sequence(nested, childPointer, child, indent + STEP, prefix, itemCommentIndent, comments);
                } else {
                    comments(comments, itemCommentIndent);
                    if (item instanceof ShapePattern pattern) {
                        pattern(pattern, childPointer, child, indent, prefix.stripTrailing());
                    } else if (item instanceof String string && isLiteralBlock(string)) {
                        literalBlock(string, prefix, indent + STEP);
                    } else {
                        line(prefix + inline(item));
                    }
                }
            }
        }

        /**
         * The comments of the values beginning on one line: {@code pending}, then the one of the value at
         * {@code pointer} if it differs from its parent.
         */
        private List<String> commentsOn(
                List<String> pending, String pointer, Provenance provenance, Provenance parent) {
            var position = positions.at(pointer);
            if (position.isEmpty() || provenance.equals(parent)) {
                return pending;
            }
            var comments = new ArrayList<>(pending);
            comments.add("# " + position.get().render(origin, origin).replaceAll("[\\r\\n]", " "));
            return comments;
        }

        private Provenance provenanceOf(String pointer, Provenance parent) {
            return positions
                    .at(pointer)
                    .map(position -> new Provenance(position.fileOr(origin), position.via()))
                    .orElse(parent);
        }

        private void comments(List<String> comments, int indent) {
            for (var comment : comments) {
                line(spaces(indent) + comment);
            }
        }

        /**
         * Writes {@code value} as a literal block: {@code head} and the block's header on one line, then its
         * lines at {@code contentIndent}, an empty line left empty.
         */
        private void literalBlock(String value, String head, int contentIndent) {
            var breaks = value.length() - StringUtils.stripEnd(value, "\n").length();
            var content = value.substring(0, value.length() - breaks);
            var lines = content.split("\n", -1);
            var firstLine =
                    Arrays.stream(lines).filter(l -> !l.isEmpty()).findFirst().orElse("");
            var header = new StringBuilder("|");
            if (firstLine.startsWith(" ") || firstLine.startsWith("\t")) {
                header.append(STEP);
            }
            header.append(breaks == 0 ? "-" : breaks == 1 ? "" : "+");
            line(head + header);
            for (var contentLine : lines) {
                line(contentLine.isEmpty() ? "" : spaces(contentIndent) + contentLine);
            }
            for (var i = 1; i < breaks; i++) {
                line("");
            }
        }

        private static String key(String key) {
            return isPlain(key) ? key : doubleQuoted(key);
        }

        /** A scalar or an empty collection on one line. */
        private static String inline(Object value) {
            return switch (value) {
                case null -> "null";
                case Map<?, ?> map -> "{}";
                case List<?> list -> "[]";
                case Boolean bool -> bool.toString();
                case BigDecimal number -> number.toPlainString();
                case Number number -> number.toString();
                default -> {
                    var string = String.valueOf(value);
                    yield isPlain(string) ? string : doubleQuoted(string);
                }
            };
        }

        /** Whether YAML reads {@code value}, written plain on one line, back as that same string. */
        private static boolean isPlain(String value) {
            return !(value.isEmpty()
                    || INDICATORS.indexOf(value.charAt(0)) >= 0
                    || Character.isWhitespace(value.charAt(0))
                    || Character.isWhitespace(value.charAt(value.length() - 1))
                    || value.startsWith("...")
                    || value.endsWith(":")
                    || value.contains(": ")
                    || value.contains(" #")
                    || !value.codePoints().allMatch(c -> c != '\t' && isPrintable(c))
                    || !Tag.STR.equals(RESOLVER.resolve(value, true)));
        }

        /** Whether {@code value} holds a line break and reads back exactly as a literal block. */
        private static boolean isLiteralBlock(String value) {
            if (value.indexOf('\n') < 0
                    || !value.codePoints().allMatch(c -> c == '\n' || c == '\t' || isPrintable(c))) {
                return false;
            }
            var lines = value.split("\n", -1);
            return Arrays.stream(lines).anyMatch(l -> !l.isEmpty())
                    && Arrays.stream(lines).noneMatch(l -> !l.isEmpty() && l.isBlank());
        }

        /** Whether {@code c} may stand in YAML as itself, line breaks of any kind excluded. */
        private static boolean isPrintable(int c) {
            return (c >= 0x20 && c <= 0x7E)
                    || (c >= 0xA0 && c <= 0xD7FF && c != 0x2028 && c != 0x2029)
                    || (c >= 0xE000 && c <= 0xFFFD && c != 0xFEFF)
                    || c >= 0x10000;
        }

        private static String doubleQuoted(String value) {
            var quoted = new StringBuilder("\"");
            value.codePoints().forEach(c -> quoted.append(escaped(c)));
            return quoted.append('"').toString();
        }

        private static String escaped(int c) {
            return switch (c) {
                case '"' -> "\\\"";
                case '\\' -> "\\\\";
                case '\n' -> "\\n";
                case '\t' -> "\\t";
                case '\r' -> "\\r";
                default -> {
                    if (isPrintable(c)) {
                        yield Character.toString(c);
                    }
                    yield c > 0xFFFF ? String.format("\\U%08X", c) : String.format("\\u%04X", c);
                }
            };
        }

        private static String spaces(int count) {
            return " ".repeat(count);
        }

        private void line(String line) {
            text.append(line).append('\n');
        }
    }
}
