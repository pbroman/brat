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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;
import dev.pbroman.brat.core.util.Require;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Compose;
import org.snakeyaml.engine.v2.common.FlowStyle;
import org.snakeyaml.engine.v2.common.ScalarStyle;
import org.snakeyaml.engine.v2.exceptions.Mark;
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;
import org.snakeyaml.engine.v2.nodes.*;
import org.snakeyaml.engine.v2.resolver.ScalarResolver;
import org.snakeyaml.engine.v2.schema.CoreSchema;

/**
 * Turns YAML text into plain values — maps, lists, text, numbers, booleans and nulls — that Jackson
 * can bind, with anchors, aliases and merge keys resolved and the document read within
 * {@link YamlLimits}.
 * <p>
 * This is the half of the loader that knows snakeyaml exists, and it exists because Jackson cannot
 * read anchors, aliases or merge keys — and does not fail on them, it reads {@code alias: *base} as
 * the string {@code "base"} and a {@code <<:} merge key as a literal property. Those are the ordinary
 * way suites are written, so snakeyaml resolves them first and Jackson is handed a tree with nothing
 * left to resolve.
 * <p>
 * Two things come from converting the composed node tree here rather than letting snakeyaml construct
 * it. <strong>Positions</strong>: only the compose step keeps source marks, so an error can say which
 * line — Jackson binds a synthesized in-memory tree and its own reported locations point at something
 * the author never wrote. And the <strong>duplicate-key check</strong>, which snakeyaml performs in
 * the construct step a compose-only path skips, so this does it while inserting.
 */
public final class YamlComposer {

    /** How YAML 1.2's core schema reads a plain scalar with no tag, as the documents are composed. */
    private static final ScalarResolver RESOLVER = new CoreSchema().getScalarResolver();

    private YamlComposer() {
        // utility class
    }

    /**
     * Composes {@code yaml} and converts it, indexing positions and rejecting duplicate keys.
     * <p>
     * Anchors, aliases and merge keys are already resolved by the compose step, so a {@code <<:}
     * merged mapping arrives flattened and an alias arrives as the value it points at. Merging then
     * overriding is therefore <em>not</em> a duplicate key: the merge is flattened with the explicit
     * key winning before this sees it, and the duplicate check runs on the result.
     * <p>
     * The document is read within {@code limits}, and a document that exceeds one is reported in
     * BRAT's words rather than as a raw engine failure — {@code <documentName> exceeds the <n> MB
     * limit}, {@code <documentName> uses more than the <n> permitted aliases} — since a large generated
     * document is a plausible accident and an unexplained parser error is not a useful thing to hand
     * its author. Recursive keys are never allowed.
     * <p>
     * <strong>{@code !remove}</strong>, the suite grammar's one tag, becomes {@link RemoveMarker} wherever
     * it is written with nothing after it ({@code key: !remove}). Whether it is allowed there is for the
     * merges that consume it to decide; this only recognises it.
     * <p>
     * <strong>Every other tag is refused</strong>, on a value or a key, a scalar, a mapping or a list: a local
     * tag ({@code !remvoe}, {@code !secret x}), and a core tag that changes what the value is ({@code !!str 5},
     * {@code !!bool maybe}, {@code !!int abc}). A core tag naming what YAML gives the value untagged anyway
     * ({@code !!str "x"}, {@code !!int 5}, {@code !!map {a: 1}}) cannot be told from no tag, and is accepted.
     * {@code !remove} is refused on a key: it removes a value, and a key is none.
     * <p>
     * <strong>An unquoted placeholder</strong> written as a value — {@code b: {{status}}}, which YAML reads
     * as a mapping whose one key is a mapping — becomes an {@link UnquotedPlaceholder} holding what was
     * written between the braces, trimmed ({@code status}; {@code ""} for <code>{{}}</code>). Precisely: a flow
     * mapping holding one entry with no value, whose key is a flow mapping holding at most one entry, a
     * plain scalar with no value. Whether it is an error, and which, is for the loader to decide, since it
     * depends on whether the value stands in a template.
     * <p>
     * <strong>Nulls written out.</strong> The returned document's {@link YamlDocument#writtenNulls()} holds the
     * pointer of every value written as a null — {@code null}, {@code ~} or another spelling the core
     * schema reads as one — and not of a value left empty ({@code key:}), though both convert to
     * {@code null}.
     *
     * @param yaml the document content
     * @param limits the limits to read it within, and its name in messages; must not be {@code null}
     * @return the converted document and its position index
     * @throws BratException if the document is empty ({@code <documentName> is empty}); if it is not
     *         valid YAML ({@code <documentName> is not valid YAML: <the engine's reason> at line L, column
     *         C} — the reason only, never a quoted part of the document, which may hold secrets); if one
     *         mapping holds the same key twice, naming the key and where the second one sat; if it
     *         exceeds a limit, naming which limit and its value; or if anything is written after
     *         {@code !remove} — a value, even {@code ""}, a mapping or a list — saying that it takes no
     *         value, and where it sat; or if a key is a mapping or a list, where it sat — for an unquoted
     *         placeholder ({@code {{user}}: …}) saying it must be quoted to be a key in a template and
     *         that a suite takes no placeholders, otherwise that a key must be text; or at a tag other than
     *         {@code !remove}, naming the tag as written and where it sat, saying {@code !remove} is the only
     *         tag a suite or a template takes and that a value is made text by quoting it; or at {@code !remove} on a
     *         key, saying it is written after the key
     */
    static YamlDocument compose(String yaml, YamlLimits limits) {
        return compose(yaml, limits, true);
    }

    private static YamlDocument compose(String yaml, YamlLimits limits, boolean suiteGrammar) {
        var node = composeNode(yaml, limits);
        var context = new Context(new LinkedHashMap<>(), new LinkedHashSet<>(), suiteGrammar);
        var root = convert(node, "", context);
        return new YamlDocument(root, new SourceIndex(context.positions()), Set.copyOf(context.writtenNulls()));
    }

    /**
     * What one conversion builds and how it reads the document.
     *
     * @param positions the index being built, added to
     * @param writtenNulls the pointers of the nulls written out, added to
     * @param suiteGrammar whether the suite grammar — {@code !remove}, unquoted placeholders — is recognised
     */
    private record Context(Map<String, SourcePosition> positions, Set<String> writtenNulls, boolean suiteGrammar) {

        /** A context for converting a key: what it records is thrown away, and no grammar is recognised. */
        static Context forKey() {
            return new Context(new LinkedHashMap<>(), new LinkedHashSet<>(), false);
        }
    }

    /**
     * Composes {@code yaml} and converts it, as {@link #compose(String, YamlLimits)} does, returning
     * only the value: for a reader that needs the document but not where each part of it sat.
     * <p>
     * It is for documents that are not suites, so {@code !remove} means nothing here: like any local tag
     * ({@code !x}), it is ignored, and the scalar it is written on converts as it would without it. Nor is
     * an unquoted placeholder recognised: written as a value, it is a mapping whose key is a mapping, refused
     * as any such key is.
     *
     * @param yaml the document content
     * @param limits the limits to read it within, and its name in messages; must not be {@code null}
     * @return the document's root value: a {@code Map<String, Object>} for a mapping, a {@code List}
     *         for a list, or the scalar; {@code null} only for a document that is a lone null
     * @throws BratException in every case {@link #compose(String, YamlLimits)} does, its tags aside
     */
    public static Object tree(String yaml, YamlLimits limits) {
        return compose(yaml, limits, false).root();
    }

    /**
     * Composes the text, translating the engine's own failures into {@link BratException}.
     *
     * @param yaml the document content
     * @param limits the limits to read it within
     * @return the composed root node
     */
    private static Node composeNode(String yaml, YamlLimits limits) {
        Require.nonNull(limits, "YAML limits must not be null");
        Require.nonBlank(yaml, limits.documentName() + " is empty");
        try {
            // Duplicate keys already rejected, marks kept, no recursive keys, the two limits set
            // explicitly so the numbers in a message are BRAT's. Global tags stay off - YAML 1.2.
            //
            // The schema is NOT the default, and this is the line that makes `<<: *anchor` work. Only
            // CoreSchema's resolver maps `<<` to Tag.MERGE, and the composer flattens a merge only when
            // that tag is present - under the default schema a merge key survives as a literal `<<`
            // property and binding fails on it. Core is still YAML 1.2, so `no` stays a string: its
            // BOOL is true|True|TRUE|false|False|FALSE, with no yes/no/on/off.
            return new Compose(LoadSettings.builder()
                            .setSchema(new CoreSchema())
                            .setCodePointLimit(limits.maxMegabytes() * 1024 * 1024)
                            .setMaxAliasesForCollections(limits.maxAliases())
                            // Let a mapping or list as key through to the conversion, which refuses it in
                            // its own words, and first recognises an unquoted placeholder written as a value.
                            .setAllowNonScalarKeys(true)
                            .build())
                    .composeString(yaml)
                    .orElseThrow(() -> new BratException(limits.documentName() + " is empty"));
        } catch (YamlEngineException e) {
            throw new BratException(limitAware(e, limits), e);
        }
    }

    /**
     * Restates an engine failure in BRAT's own words where it is a limit rather than a syntax error.
     *
     * @param failure the engine's failure
     * @param limits the limits the document was read within
     * @return what to report
     */
    private static String limitAware(YamlEngineException failure, YamlLimits limits) {
        var text = reasonOf(failure);
        // "The incoming YAML document exceeds the limit: 3145728 code points." — matched on the engine's
        // own wording, so a test asserting BRAT's words is what keeps this honest if the wording moves.
        if (text.contains("code points")) {
            return limits.documentName() + " exceeds the " + limits.maxMegabytes() + " MB limit: " + text;
        }
        if (text.contains("aliases for non-scalar")) {
            return limits.documentName() + " uses more than the " + limits.maxAliases() + " permitted aliases: " + text;
        }
        return limits.documentName() + " is not valid YAML: " + text;
    }

    /**
     * The engine's reason for a failure, without the excerpt of the document a marked failure quotes
     * beneath it.
     * <ul>
     *   <li>a failure with a mark and a problem: the problem, then {@code " at line L, column C"} where
     *       the problem has a mark;</li>
     *   <li>a failure with a mark and no problem: its context, positioned the same way by the context's
     *       mark; {@code "no reason given"} when it has no context either;</li>
     *   <li>a failure without a mark, which quotes nothing: its message, or the empty string when it
     *       has none.</li>
     * </ul>
     * Whatever the failure, the result never holds any of the document's text.
     *
     * @param failure the engine's failure; must not be {@code null}
     * @return the reason; never {@code null}
     */
    static String reasonOf(YamlEngineException failure) {
        if (failure instanceof MarkedYamlEngineException marked) {
            if (marked.getProblem() != null) {
                return marked.getProblem().strip() + positioned(marked.getProblemMark());
            }
            if (marked.getContext() != null) {
                return marked.getContext().strip() + positioned(marked.getContextMark());
            }
            return "no reason given";
        }
        return failure.getMessage() == null ? "" : failure.getMessage();
    }

    private static String positioned(Optional<Mark> mark) {
        return mark.map(m -> " at " + positionOf(m)).orElse("");
    }

    /**
     * Converts one node, recording where it sat and recursing into its children.
     *
     * @param node the node to convert
     * @param pointer this node's JSON Pointer
     * @param context what is built, and how the document is read
     * @return the plain value
     */
    private static Object convert(Node node, String pointer, Context context) {
        node.getStartMark()
                .map(YamlComposer::positionOf)
                .ifPresent(p -> context.positions().put(pointer, p));
        if (context.suiteGrammar() && RemoveMarker.TAG.equals(node.getTag().getValue())) {
            return convertRemoveTag(node);
        }
        if (context.suiteGrammar()) {
            rejectTag(node);
        }
        if (context.suiteGrammar() && node instanceof MappingNode mapping && keyedByAMapping(mapping)) {
            var placeholder = unquotedPlaceholder(mapping);
            if (placeholder.isPresent()) {
                return placeholder.get();
            }
        }
        if (node instanceof ScalarNode scalar
                && Tag.NULL.equals(scalar.getTag())
                && !scalar.getValue().isEmpty()) {
            context.writtenNulls().add(pointer);
        }
        return switch (node) {
            case MappingNode mapping -> convertMapping(mapping, pointer, context);
            case SequenceNode sequence -> convertSequence(sequence, pointer, context);
            case ScalarNode scalar -> convertScalar(scalar);
            // Unreachable: composing yields only these three, and the fourth concrete Node type
            // (AnchorNode) is built solely by the representer, which is the dumping side. The arm
            // exists because Node is not sealed, so the switch needs one.
            default -> throw new BratException("Unsupported YAML node type " + node.getNodeType());
        };
    }

    /**
     * Converts a mapping, rejecting a key written twice.
     *
     * @param mapping the mapping node
     * @param pointer the mapping's JSON Pointer
     * @param context what is built, and how the document is read
     * @return a map of converted entries, in document order
     */
    private static Map<String, Object> convertMapping(MappingNode mapping, String pointer, Context context) {
        var result = new LinkedHashMap<String, Object>();
        for (NodeTuple tuple : mapping.getValue()) {
            if (!(tuple.getKeyNode() instanceof ScalarNode)) {
                throw keyNotText(tuple.getKeyNode());
            }
            if (context.suiteGrammar()) {
                rejectKeyTag(tuple.getKeyNode());
            }
            // A key is converted into an index of its own: recorded under the mapping's pointer, each key
            // would overwrite where the mapping itself begins.
            var key = String.valueOf(convert(tuple.getKeyNode(), pointer, Context.forKey()));
            if (result.containsKey(key)) {
                throw new BratException(String.format(
                        "Duplicate key '%s'%s. A mapping may hold each key once", key, at(tuple.getKeyNode())));
            }
            var entryPointer = pointer + "/" + JacksonUtils.pointerToken(key);
            result.put(key, convert(tuple.getValueNode(), entryPointer, context));
            // An entry begins at its key, and that is where an author looks when told a key is
            // unknown, duplicated or missing. Recorded after the recursion so it wins over the value's
            // own position, which for a nested block is the line below.
            tuple.getKeyNode()
                    .getStartMark()
                    .map(YamlComposer::positionOf)
                    .ifPresent(position -> context.positions().put(entryPointer, position));
        }
        return result;
    }

    /**
     * Converts a sequence.
     *
     * @param sequence the sequence node
     * @param pointer the sequence's JSON Pointer
     * @param context what is built, and how the document is read
     * @return a list of converted entries
     */
    private static List<Object> convertSequence(SequenceNode sequence, String pointer, Context context) {
        var result = new ArrayList<>();
        var items = sequence.getValue();
        for (var i = 0; i < items.size(); i++) {
            result.add(convert(items.get(i), pointer + "/" + i, context));
        }
        return result;
    }

    /**
     * Rejects a node whose tag is not the one YAML gives it untagged, {@code !remove} aside: a tag written
     * on it that changes, or could change, what it is.
     *
     * @param node a node of a suite or a template document
     * @throws BratException naming the tag as written and where it sat
     */
    private static void rejectTag(Node node) {
        var tag = node.getTag();
        if (RemoveMarker.TAG.equals(tag.getValue()) || tag.equals(untagged(node))) {
            return;
        }
        var written = tag.getValue().startsWith(Tag.PREFIX)
                ? "!!" + tag.getValue().substring(Tag.PREFIX.length())
                : tag.getValue();
        throw new BratException("Unknown tag '" + written + "'" + at(node) + ". '" + RemoveMarker.TAG
                + "' is the only tag a suite or a template takes; to make a value text, quote it");
    }

    /**
     * Rejects a key holding any tag {@link #rejectTag} rejects, and {@code !remove} too: a key is not a value
     * that can be removed.
     *
     * @param key a key of a suite or a template document
     * @throws BratException naming the tag and where it sat
     */
    private static void rejectKeyTag(Node key) {
        if (RemoveMarker.TAG.equals(key.getTag().getValue())) {
            throw new BratException("'" + RemoveMarker.TAG + "' on a key" + at(key) + ". It removes a value: write it"
                    + " after the key, as in 'name: " + RemoveMarker.TAG + "'");
        }
        rejectTag(key);
    }

    /** The tag YAML gives {@code node} when nothing is written on it. */
    private static Tag untagged(Node node) {
        return switch (node) {
            case MappingNode mapping -> Tag.MAP;
            case SequenceNode sequence -> Tag.SEQ;
            case ScalarNode scalar ->
                scalar.getScalarStyle() == ScalarStyle.PLAIN ? RESOLVER.resolve(scalar.getValue(), true) : Tag.STR;
            // Unreachable, as in convert: composing yields only these three, and Node is not sealed.
            default -> node.getTag();
        };
    }

    /**
     * Whether {@code mapping} holds one entry whose key is a mapping: the shape an unquoted placeholder
     * gives, checked first so that only it reaches {@link #unquotedPlaceholder}.
     *
     * @param mapping a mapping node
     * @return whether its one key is a mapping
     */
    private static boolean keyedByAMapping(MappingNode mapping) {
        return mapping.getValue().size() == 1 && mapping.getValue().getFirst().getKeyNode() instanceof MappingNode;
    }

    /**
     * Recognises an unquoted placeholder: YAML reads {@code {{status}}} as a flow mapping whose one key is
     * another flow mapping, {@code {status}}. If {@code mapping} has exactly that shape — the outer key a
     * flow mapping holding at most one entry, that entry's key a plain scalar, and no value anywhere — it
     * is turned back into the placeholder that was written.
     *
     * @param mapping a mapping holding one entry whose key is a mapping
     * @return the placeholder, holding the inner key's text, trimmed ({@code status}; {@code ""} for
     *         <code>{{}}</code>); empty when {@code mapping} has any other shape
     */
    private static Optional<UnquotedPlaceholder> unquotedPlaceholder(MappingNode mapping) {
        var outer = mapping.getValue().getFirst();
        if (mapping.getFlowStyle() != FlowStyle.FLOW
                || !isEmpty(outer.getValueNode())
                || !(outer.getKeyNode() instanceof MappingNode inner)
                || inner.getFlowStyle() != FlowStyle.FLOW
                || inner.getValue().size() > 1) {
            return Optional.empty();
        }
        if (inner.getValue().isEmpty()) {
            return Optional.of(new UnquotedPlaceholder(""));
        }
        var entry = inner.getValue().getFirst();
        if (entry.getKeyNode() instanceof ScalarNode name
                && name.getScalarStyle() == ScalarStyle.PLAIN
                && isEmpty(entry.getValueNode())) {
            return Optional.of(new UnquotedPlaceholder(name.getValue().strip()));
        }
        return Optional.empty();
    }

    /**
     * Whether {@code node} is a value left empty: a plain scalar with no text.
     *
     * @param node a node
     * @return whether nothing was written there
     */
    private static boolean isEmpty(Node node) {
        return node instanceof ScalarNode scalar
                && scalar.getScalarStyle() == ScalarStyle.PLAIN
                && scalar.getValue().isEmpty();
    }

    /**
     * The error for a key that is a mapping or a list.
     *
     * @param key the key node
     * @return for an unquoted placeholder, that it must be quoted to be a key in a template and that a
     *         suite takes no placeholders; otherwise that a key must be text — each with where it sat
     */
    private static BratException keyNotText(Node key) {
        if (key instanceof MappingNode mapping && keyedByAMapping(mapping)) {
            var placeholder = unquotedPlaceholder(mapping);
            if (placeholder.isPresent()) {
                return new BratException("'" + placeholder.get() + "' must be quoted to be a key: write \""
                        + placeholder.get() + "\" in a template; a suite takes no placeholders" + at(key));
            }
        }
        return new BratException("A key must be text, not a mapping or a list" + at(key));
    }

    /**
     * Converts a node tagged {@code !remove} into the {@link RemoveMarker} it stands for.
     *
     * @param node the node tagged {@code !remove}
     * @return {@link RemoveMarker#INSTANCE}
     * @throws BratException if anything is written after {@code !remove} — a value, even {@code ""}, a
     *         mapping or a list — saying that it takes no value, and where it sat
     */
    private static RemoveMarker convertRemoveTag(Node node) {
        if (node instanceof ScalarNode scalar
                && scalar.getValue().isEmpty()
                && scalar.getScalarStyle() == ScalarStyle.PLAIN) {
            return RemoveMarker.INSTANCE;
        }
        throw new BratException("'" + RemoveMarker.TAG + "' takes no value" + at(node)
                + ". It deletes the key it is written under: write nothing after it");
    }

    /**
     * Converts a scalar using the tag the resolver assigned it, so a value binds as the type it was
     * written as — the same view Jackson's own YAML parser would have produced.
     *
     * @param scalar the scalar node
     * @return the typed value, or {@code null}
     */
    private static Object convertScalar(ScalarNode scalar) {
        var text = scalar.getValue();
        var tag = scalar.getTag();
        if (Tag.NULL.equals(tag)) {
            return null;
        }
        if (Tag.BOOL.equals(tag)) {
            return Boolean.parseBoolean(text);
        }
        if (Tag.INT.equals(tag) || Tag.FLOAT.equals(tag)) {
            // BigDecimal rather than Long/Double for the same reason the number rule uses it: every
            // value reaches BRAT as text, so there is no precision to gain and some to lose.
            return new BigDecimal(text);
        }
        return text;
    }

    /**
     * Converts a mark to a 1-based position, since the engine counts from zero and authors do not.
     *
     * @param mark the engine's mark
     * @return the position
     */
    private static SourcePosition positionOf(Mark mark) {
        return new SourcePosition(mark.getLine() + 1, mark.getColumn() + 1);
    }

    /**
     * Renders a node's position for an error message.
     *
     * @param node the node
     * @return {@code " at line L, column C"}, or the empty string when the engine kept no mark
     */
    private static String at(Node node) {
        return node.getStartMark().map(mark -> " at " + positionOf(mark)).orElse("");
    }
}
