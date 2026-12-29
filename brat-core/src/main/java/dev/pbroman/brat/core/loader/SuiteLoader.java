/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.auth.ApiKeyAuthHandler;
import dev.pbroman.brat.core.auth.BasicAuthHandler;
import dev.pbroman.brat.core.auth.BearerAuthHandler;
import dev.pbroman.brat.core.auth.NoneAuthHandler;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;
import dev.pbroman.brat.core.util.Require;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import static dev.pbroman.brat.core.util.Constants.HTTP;

/**
 * Turns a suite document into a {@link Suite}, or says why it cannot in words its author can act
 * on.
 * <p>
 * The line this draws, and the one the rest of the design draws with it: <strong>the loader
 * guarantees structure, execution consumes content</strong>. Everything about the shape of the
 * document is settled here, before any request runs; nothing about the <em>values</em> is, because a
 * value may hold {@code ${...}} and is not knowable until the request that uses it.
 * <p>
 * Content is the primary input. A future UI editing a suite in memory has no file to point at, so
 * {@link #load(String, String, TemplateSource, IncludeSource)} is the real entry point and anything
 * file-shaped is a wrapper over it. The templates a suite uses and the files it includes are content too, got
 * through the {@link TemplateSource} and the {@link IncludeSource} the caller passes.
 * <p>
 * Seven steps. The first five are the expansion stage, {@link SuiteExpander}, which yields the tree
 * binding sees; the first two of those are {@link YamlComposer}'s — Jackson cannot resolve anchors and does
 * not complain about them, so snakeyaml resolves them before Jackson sees anything:
 * <ol>
 *   <li><strong>compose</strong> the text with snakeyaml, keeping the source marks;</li>
 *   <li><strong>convert</strong> that node tree into plain maps and lists, indexing where each value
 *       sat, rejecting a key written twice — both of which are only possible here — and putting each file
 *       {@code !include} names in its place;</li>
 *   <li><strong>expand templates</strong>, splicing each template a {@code requests} or {@code assertions}
 *       list calls in where it is called, after substituting the args the call gives for the template's
 *       placeholders, expanding the calls inside it, and merging the call's other keys over it; the index
 *       places each of its values in the template's file;</li>
 *   <li><strong>apply {@code defaults:}</strong>, merging each block into the request definitions it
 *       covers and removing it, the index placing each inherited value where it was written;</li>
 *   <li><strong>reject an unconsumed {@code !remove}</strong> — one no merge found a key for — and an
 *       unquoted placeholder left in the suite, put each short assertion
 *       (<code>${response.statusCode}: 201</code>) in its long form, and check that each pattern stands in the
 *       {@code b} of {@value ShapePattern#MATCHES_SHAPE} and holds what its kind takes;</li>
 *   <li><strong>bind</strong> the tree to {@link Suite} with Jackson, rejecting a key it does not
 *       know and a value of the wrong shape;</li>
 *   <li><strong>check addressability</strong> — names, uniqueness, and the rules a path depends on —
 *       and that every {@code auth} names a type this loader knows.</li>
 * </ol>
 * An error from any step names its key and its position, the position coming from the index built in
 * step 2 and carried through steps 3 and 4. A value written in a template names the template's file, then
 * where it was used.
 */
public final class SuiteLoader {

    private final ObjectMapper mapper;
    private final Set<String> protocols;
    private final Set<String> authTypes;

    /**
     * Constructs a loader for documents that may declare any of the given protocols and auth types.
     * <p>
     * <strong>The map is the wiring's, not the loader's.</strong> It comes from the registered
     * request handlers — each declaring the class its protocol's blocks bind to — which is what makes
     * "you can author exactly what you can execute" true by construction. {@code Brat.loader()} is the
     * path that guarantees it; building one by hand is for a consumer with its own protocol set, and
     * that consumer owns keeping the two in step. The auth types are the same agreement, with the
     * registered auth handlers.
     *
     * @param protocols the definition class per protocol name; must not be {@code null}, and a copy is kept
     * @param authTypes the auth types a document may name, matched exactly; must not be {@code null},
     *        and a copy is kept
     * @throws BratException if {@code protocols} or {@code authTypes} is {@code null}
     */
    public SuiteLoader(Map<String, Class<? extends RequestDefinition>> protocols, Set<String> authTypes) {
        Require.nonNull(protocols, "The protocols a loader can bind must not be null");
        Require.nonNull(authTypes, "The auth types a loader accepts must not be null");
        this.protocols = Set.copyOf(protocols.keySet());
        this.authTypes = Set.copyOf(authTypes);
        // Unknown keys fail rather than binding nothing, and enum values match whatever case an
        // author wrote - the published documents use both.
        this.mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
                .addModule(new SimpleModule()
                        .addDeserializer(
                                RequestDefinition.class, new RequestDefinitionDeserializer(Map.copyOf(protocols)))
                        .addSerializer(ShapePattern.class, new EmbeddedPattern()))
                .build();
    }

    /**
     * A loader for documents that use HTTP and core's auth types and nothing else.
     * <p>
     * Named rather than offered as a no-argument constructor, so that a loader knowing one protocol
     * says so at the call site. A suite it loads that declares any other protocol fails, naming
     * {@code http} as all it knows — which is the right answer for a runner wired the same way, and a
     * misleading one for a runner that has more. The same holds for auth: it accepts {@code none},
     * {@code basic}, {@code bearer} and {@code apikey}, and no type a plugin adds. Prefer
     * {@code Brat.loader()} wherever a runner exists.
     *
     * @return a loader that binds every {@code requestDefinition:} as HTTP and knows core's auth types
     */
    public static SuiteLoader httpOnly() {
        return new SuiteLoader(
                Map.of(HTTP, HttpRequestDefinition.class),
                Set.of(NoneAuthHandler.TYPE, BasicAuthHandler.TYPE, BearerAuthHandler.TYPE, ApiKeyAuthHandler.TYPE));
    }

    /**
     * Loads a suite that includes no files: as {@link #load(String, String, TemplateSource, IncludeSource)} with
     * {@link IncludeSource#NONE}.
     *
     * @param yaml the document content
     * @param origin what to call this document in an error, or {@code null}
     * @param templates where the templates the document uses are found; must not be {@code null}
     * @return as the longer form returns
     * @throws BratException in every case the longer form does, and at any {@code !include} in the document or a
     *         template it uses
     */
    public Suite load(String yaml, String origin, TemplateSource templates) {
        return load(yaml, origin, templates, IncludeSource.NONE);
    }

    /**
     * Loads a suite from document content, finding the templates it uses in {@code templates}.
     *
     * @param yaml the document content
     * @param origin what to call this document in an error — a file path, or something like
     *        {@code <string>} for content with no file behind it. May be {@code null}, in which case
     *        errors carry a position but no name
     * @param templates where the templates the document uses are found; must not be {@code null}.
     *        {@link TemplateSource#NONE} for a document that may use none
     * @param includes what reads the files the document and its templates include; must not be {@code null}.
     *        {@link IncludeSource#NONE} for a document that may include none
     * @return the bound suite, guaranteed <em>addressable</em>: every node has a name, sibling names
     *         are unique, no name holds a {@code /}, and no two requests share an authored {@code id}.
     *         Every {@code auth} has a type, and one without {@code ${...}} is a type this loader knows
     * @throws BratException for anything that makes the document unusable, each naming the offending
     *         key and where it sat — see {@link YamlComposer} for what the document itself must be,
     *         and {@link SuiteChecks} for the rules a bound suite must satisfy. A value of the wrong
     *         shape for its field is rejected here, between the two, and its message names the key
     *         under the nearest enclosing key ({@code 'body' under 'headers' is not a String}), list
     *         positions skipped; a list entry of the wrong shape is {@code An entry under 'requests'};
     *         a key at the top of the document is named alone. A key made only of digits is a key, not a
     *         list position. A constructor that rejects a value with a {@code BratException} has its
     *         message shown as it stands; with any other exception it is reported as
     *         {@code ... is not a <type>}, and its own message is not shown. A field holding several values is called
     *         a {@code list} or a {@code mapping} there. A binding error whose value
     *         includes one inherited from {@code defaults:} says so after its position, naming where one
     *         such value was written. For {@code defaults:} itself: a value that is not a mapping, a
     *         key that is not a protocol this loader knows (the message lists those it does), or a value
     *         under a protocol that is not a mapping. For {@code !remove}: one written with a value, and
     *         one that no merge found a key to delete for — written at a template call's site or
     *         under a request's own {@code requestDefinition} with no such key inherited, or anywhere no merge
     *         reaches. For a template call ({@code - template: <name>} in a {@code requests} or
     *         {@code assertions} list), each case {@link TemplateExpander#expand} rejects: the call, its
     *         {@code args} and its other keys, the template document, its {@code args} declaration and its
     *         placeholders, a template that uses itself, and a document expanding into too many items; and
     *         anything the template source throws.
     *         An error about a value written in a template names the template's file, then where it was
     *         used. An unquoted placeholder ({@code b: {{status}}}) left in the suite, outside any template,
     *         saying the file is not a template. An {@code !include} without a path, or with <code>${</code> or
     *         <code>{{</code> in it; one whose file {@code includes} cannot read; and a file that is not valid
     *         YAML, is empty, too large or holds a tag other than a pattern's, naming the file and where it was
     *         included. A pattern ({@code !is}, {@code !any}, {@code !each}, {@code !oneOf}) anywhere but in the
     *         {@code b} of {@value ShapePattern#MATCHES_SHAPE}, or holding what its kind does not take. An assertion
     *         with two keys that hold <code>${</code>, one beside {@code a}, {@code func} or {@code b}, or one whose
     *         value is {@code null} or left out. Also if
     *         {@code templates} or {@code includes} is {@code null}
     */
    public Suite load(String yaml, String origin, TemplateSource templates, IncludeSource includes) {
        Require.nonNull(includes, "The source of included files must not be null");
        Require.nonNull(templates, "The template source must not be null");
        var document = SuiteExpander.expand(yaml, origin, templates, includes, protocols);
        var suite = bind(document, origin);
        SuiteChecks.check(suite, document, origin, authTypes);
        return suite;
    }

    /**
     * Expands and prints a suite that includes no files: as {@link #expand(String, String, TemplateSource,
     * IncludeSource)} with {@link IncludeSource#NONE}.
     *
     * @param yaml the document content
     * @param origin what to call this document in an error, or {@code null}
     * @param templates where the templates the document uses are found; must not be {@code null}
     * @return as the longer form returns
     * @throws BratException in every case the longer form does, and at any {@code !include} in the document or a
     *         template it uses
     */
    public String expand(String yaml, String origin, TemplateSource templates) {
        return expand(yaml, origin, templates, IncludeSource.NONE);
    }

    /**
     * Expands a suite document — its templates, its cases and its {@code defaults:} — and prints the result
     * as YAML, without binding it.
     * <p>
     * The expansion is the one {@link #load(String, String, TemplateSource, IncludeSource)} binds: the same
     * templates found in {@code templates}, the same values, the same errors up to binding. Nothing is bound and no
     * rule of a bound suite is checked, so a document that expands but would not load is printed. The text is YAML
     * a suite author can read and save: a header comment naming the document, then the expanded tree in block
     * style, with a comment line above each value that came from somewhere other than the value holding it — a
     * template, a case, a {@code defaults:} block — saying where it was written, as a load error would. Loaded with
     * no template source and no include source, the text gives the same suite; expanded again, the same values.
     *
     * @param yaml the document content
     * @param origin what to call this document in the header and in an error, or {@code null}
     * @param templates where the templates the document uses are found; must not be {@code null}.
     *        {@link TemplateSource#NONE} for a document that may use none
     * @param includes what reads the files the document and its templates include; must not be {@code null}.
     *        {@link IncludeSource#NONE} for a document that may include none
     * @return the expanded document as YAML; never {@code null}
     * @throws BratException for everything {@link #load(String, String, TemplateSource, IncludeSource)} rejects before
     *         binding: the document itself, {@code defaults:}, {@code !remove}, a template call and the
     *         template it uses, cases, an unquoted placeholder left in the suite, and anything the template
     *         source throws, each as described there. An {@code !include} without a path, or with <code>${</code>
     *         or <code>{{</code> in it; one whose file {@code includes} cannot read; and a file that is not valid
     *         YAML, is empty, too large or holds a tag other than a pattern's, naming the file and where it was
     *         included. A pattern that is misplaced, or holds what its kind does not take, and a short assertion that
     *         cannot be put in its long form, as described there. Also
     *         if {@code templates} or {@code includes} is {@code null}
     */
    public String expand(String yaml, String origin, TemplateSource templates, IncludeSource includes) {
        Require.nonNull(includes, "The source of included files must not be null");
        Require.nonNull(templates, "The template source must not be null");
        return ExpandedSuitePrinter.print(SuiteExpander.expand(yaml, origin, templates, includes, protocols), origin);
    }

    /** Hands a pattern through binding as the object it is, which would otherwise arrive as a mapping. */
    private static final class EmbeddedPattern extends ValueSerializer<ShapePattern> {

        @Override
        public void serialize(ShapePattern pattern, JsonGenerator generator, SerializationContext context) {
            generator.writeEmbeddedObject(pattern);
        }
    }

    /**
     * Binds the converted tree, turning a binding failure into a positioned message.
     *
     * @param document the converted document
     * @param origin what to call it in an error
     * @return the bound suite
     */
    private Suite bind(YamlDocument document, String origin) {
        try {
            return mapper.convertValue(document.root(), Suite.class);
        } catch (UnrecognizedPropertyException e) {
            throw LoaderErrors.at(origin, document, pointerOf(e), "Unknown key '" + e.getPropertyName() + "'");
        } catch (JacksonException e) {
            throw withCarried(document, origin, pointerOf(e), describe(e));
        }
    }

    /**
     * The binding error at {@code pointer}, telling the author when the value that failed includes one
     * the loader carried there from elsewhere — a value inherited from {@code defaults:} — and the error's
     * own position cannot show it: {@code <message> at line 12, column 7 (it includes a value written at
     * line 4, column 9, inherited by the request at line 10, column 5)}. Where there are several, one of them
     * is named.
     *
     * @param document the document being bound
     * @param origin what to call it in an error
     * @param pointer the JSON Pointer of the value that failed
     * @param message what is wrong
     * @return the exception to throw
     */
    private static BratException withCarried(YamlDocument document, String origin, String pointer, String message) {
        var error = LoaderErrors.at(origin, document, pointer, message);
        var ownIsCarried = document.positions()
                .at(pointer)
                .map(position -> !position.via().isEmpty())
                .orElse(false);
        var carried = document.positions().firstCarriedAtOrBelow(pointer);
        if (ownIsCarried || carried.isEmpty()) {
            return error;
        }
        var lead = document.positions()
                .at(pointer)
                .map(position -> position.fileOr(origin))
                .orElse(origin);
        return new BratException(error.getMessage() + " (it includes a value written at "
                + carried.get().render(origin, lead) + ")");
    }

    /**
     * Builds a JSON Pointer from the path Jackson reports, which is why the index is keyed that way.
     * <p>
     * The last reference is the failing property itself, so nothing is appended — Jackson names it
     * both in {@code getPropertyName()} and at the end of the path, and appending would produce a
     * pointer the index cannot hold.
     *
     * @param e the binding failure
     * @return the pointer
     */
    private static String pointerOf(JacksonException e) {
        var pointer = new StringBuilder();
        for (var reference : e.getPath()) {
            if (reference.getPropertyName() != null) {
                pointer.append('/').append(JacksonUtils.pointerToken(reference.getPropertyName()));
            } else if (reference.getIndex() >= 0) {
                pointer.append('/').append(reference.getIndex());
            }
        }
        return pointer.toString();
    }

    /**
     * Says what is wrong with a bound value in words that name the key and not the value.
     * <p>
     * Jackson's own message cannot be passed through: it quotes the offending value back
     * ({@code from String "s3cr3t-token"}), which is exactly what {@link LoaderErrors} forbids. A
     * data type that rejects its own arguments has already said it in BRAT's words, so that message
     * is used as it stands.
     *
     * @param e the binding failure
     * @return the message to report
     */
    private static String describe(JacksonException e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof BratException) {
            return cause.getMessage();
        }
        var subject = subjectOf(e);
        var target = e instanceof MismatchedInputException mismatch ? mismatch.getTargetType() : null;
        if (target != null && target.isEnum()) {
            return subject + " is not one of " + Arrays.toString(target.getEnumConstants());
        }
        // Every failure binding a converted tree has reported a target type, a throwing constructor
        // and a class with no usable creator included; this covers a Jackson failure that does not.
        return target == null ? subject + " cannot be bound to its field" : subject + " is not a " + shapeOf(target);
    }

    /**
     * What to call the type a value should have had.
     *
     * @param target the type
     * @return {@code list} or {@code mapping} for a collection, else the type's simple name
     */
    private static String shapeOf(Class<?> target) {
        if (Collection.class.isAssignableFrom(target)) {
            return "list";
        }
        return Map.class.isAssignableFrom(target) ? "mapping" : target.getSimpleName();
    }

    /**
     * Names what a binding failure points at, in the words a message opens with.
     * <p>
     * The parent is what places a mis-indented key: {@code body} nested one level too deep is bound
     * as a header, and {@code 'body' is not a String} alone reads as advice about the body. Mapping:
     * <ul>
     *   <li>a key with an enclosing key — {@code 'body' under 'headers'}; list positions between the
     *       two are skipped, so {@code requests[0].phase} is {@code 'phase' under 'requests'};</li>
     *   <li>a key at the top of the document — {@code 'name'}, alone;</li>
     *   <li>a list position — {@code An entry under 'requests'}, the position itself never printed,
     *       since the line and column already place it.</li>
     * </ul>
     * A key made only of digits, such as a header {@code 200}, is a key and not a list position. The
     * path always holds a key: {@code load} has already established that the root is a mapping, so a binding failure is
     * always inside one, and a list position always has a key above it.
     *
     * @param e the binding failure
     * @return the subject, e.g. {@code 'body' under 'headers'}
     */
    private static String subjectOf(JacksonException e) {
        var steps = e.getPath().stream()
                .filter(reference -> reference.getPropertyName() != null || reference.getIndex() >= 0)
                .toList();
        var keys = steps.stream()
                .map(JacksonException.Reference::getPropertyName)
                .filter(Objects::nonNull)
                .toList();
        if (steps.getLast().getPropertyName() == null) {
            return "An entry under '" + keys.getLast() + "'";
        }
        var key = "'" + keys.getLast() + "'";
        return keys.size() == 1 ? key : key + " under '" + keys.get(keys.size() - 2) + "'";
    }

    /**
     * Equivalent to {@link #load(String, String, TemplateSource, IncludeSource)} with {@link TemplateSource#NONE}: a
     * document that uses a template fails, saying it was loaded without a template source.
     *
     * @param yaml the document content
     * @param origin what to call this document in an error, or {@code null}
     * @return the bound suite
     */
    public Suite load(String yaml, String origin) {
        return load(yaml, origin, TemplateSource.NONE);
    }

    /**
     * Equivalent to {@link #load(String, String, TemplateSource, IncludeSource)} with no origin and
     * {@link TemplateSource#NONE}.
     *
     * @param yaml the document content
     * @return the bound suite
     */
    public Suite load(String yaml) {
        return load(yaml, null);
    }
}
