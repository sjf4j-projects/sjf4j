package org.sjf4j.processor.schema;

import org.sjf4j.JsonObject;
import org.sjf4j.schema.SchemaException;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.ObjectSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaUtil;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.type.TypeMirror;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Coordinates schema references and dispatches supported JSON value kinds.
 * Concrete keyword compilation is delegated to type-focused compilers.
 */
final class SchemaCompiler {
    private final CompilationContext context;
    private final CompiledMetadata metadata;
    private final ObjectCompiler objects;
    private final ScalarCompiler scalars;
    private final ArrayCompiler arrays;
    private final OneOfCompiler oneOf;
    private final Map<String, SchemaCheck.ReferenceCheck> boundReferences = new HashMap<String, SchemaCheck.ReferenceCheck>();
    private String fallbackReason;
    private int activeReferences;
    // Only present during annotation processing. Never emitted into runtime code.
    private final LinkedHashMap<String, SchemaPlan> scope =
            new LinkedHashMap<String, SchemaPlan>();
    private final Set<String> specializedReferences = new HashSet<String>();
    private boolean dynamicScopeEnabled;
    private static final int MAX_SPECIALIZED_REFERENCES = 256;

    private String enterScope(SchemaPlan plan) {
        if (!dynamicScopeEnabled || plan == null) return null;
        String resource = resourceUri(plan.schemaUri().toString()).toString();
        if (scope.containsKey(resource)) return null;
        // Subschemas share their resource's dynamic-anchor index.
        scope.put(resource, plan);
        return resource;
    }

    private void leaveScope(String entered) {
        if (entered == null) return;
        scope.remove(entered);
    }

    private String scopeKey() {
        StringBuilder key = new StringBuilder();
        for (String resource : scope.keySet()) {
            key.append(resource.length()).append(':').append(resource);
        }
        return key.toString();
    }


    /** First semantic obstacle seen while compiling a schema tree. */
    String fallbackReason() {
        return fallbackReason == null ? "unsupported schema construct or Java value projection" : fallbackReason;
    }

    // Prevent a failed statically known external projection from silently
    // becoming a generic Nodes projection during POJO access optimization.
    private int externalFallbacks;

    private void unsupported(String reason) {
        if (fallbackReason == null) fallbackReason = reason;
    }

    SchemaCompiler(CompilationContext context, CompiledMetadata metadata) {
        this.context = context;
        this.metadata = metadata;
        this.objects = new ObjectCompiler(context, this);
        this.scalars = new ScalarCompiler(this::unsupported);
        this.arrays = new ArrayCompiler(this);
        this.oneOf = new OneOfCompiler(context, this);
    }

    SchemaValue schemaValue(TypeMirror type) {
        return SchemaValue.of(context, type);
    }

    /** Compiles a non-object root, including a root oneOf or selected JSON Pointer fragment. */
    SchemaCheck compileRoot(TypeMirror type, SchemaResourceResolver.Snapshot snapshot) {
        SchemaPlan selected = snapshot.resolvePlan(snapshot.selectedUri);
        if (selected == null) return null;
        if (selected.schema() instanceof BooleanSchema) {
            return ((BooleanSchema) selected.schema()).booleanValue()
                    ? new SchemaCheck.Pass()
                    : new SchemaCheck.Reject(schemaDiagnostic(selected.schemaUri().toString(), "false"));
        }
        // A custom meta-schema can redefine vocabularies, including the
        // semantics of an otherwise empty or ref-only schema. Never emit
        // direct predicates under an unknown dialect.
        if (snapshot.customDialect) {
            unsupported("custom $schema / $vocabulary at " + snapshot.selectedUri
                    + " requires runtime vocabulary interpretation");
            return null;
        }
        dynamicScopeEnabled = snapshot.hasDynamicRef;
        SchemaCheck compiled = compileValue(snapshot, selected, schemaValue(type), 0);
        if ((compiled == null || compiled.hasFallback()) && fallbackReason == null) {
            unsupported("schema at " + snapshot.selectedUri
                    + " requires runtime validation: no complete direct predicate is available");
        }
        return compiled;
    }

    /**
     * Temporary structural bridge: A.4 will supply child plans directly.
     * Boolean coverage placeholders are not actual registered subschemas.
     */
    SchemaCheck compileValue(SchemaResourceResolver.Snapshot snapshot,
                             Object rawSchema, SchemaValue value, String uri, int depth) {
        if (rawSchema instanceof Boolean || rawSchema instanceof BooleanSchema) {
            return booleanCheck(rawSchema, uri);
        }
        SchemaPlan plan = resolvePlan(snapshot, uri);
        return plan == null ? null : compileValue(snapshot, plan, value, depth);
    }

    SchemaCheck compileValue(SchemaResourceResolver.Snapshot snapshot,
                             SchemaPlan plan, SchemaValue value, int depth) {
        String uri = plan.schemaUri().toString();
        if (plan.schema() instanceof BooleanSchema) return booleanCheck(plan.schema(), uri);
        String entered = enterScope(plan);
        try {
            SchemaCheck compiled = value.shape == SchemaValue.Shape.OPTIONAL
                    ? compileOptional(snapshot, plan, value, uri, depth)
                    : compileContent(snapshot, plan, value, uri, depth);
            if (compiled == null && fallbackReason == null) {
                unsupported(explainFailure(snapshot, plan.schema(), uri));
            }
            return compiled;
        } finally {
            leaveScope(entered);
        }
    }

    private SchemaPlan resolvePlan(SchemaResourceResolver.Snapshot snapshot, String uri) {
        try {
            SchemaPlan plan = snapshot.resolvePlan(uri);
            if (plan != null) return plan;
        } catch (IllegalArgumentException | SchemaException unresolved) {
            // Structural bridge locations must refer to registered subschemas.
        }
        unsupported("no planned schema at " + uri);
        return null;
    }

    private static SchemaCheck booleanCheck(Object schema, String uri) {
        boolean allowed = schema instanceof BooleanSchema
                ? ((BooleanSchema) schema).booleanValue() : Boolean.TRUE.equals(schema);
        return allowed ? new SchemaCheck.Pass()
                : new SchemaCheck.Reject(schemaDiagnostic(uri, "false"));
    }

    /**
     * Compiles a non-wrapper representation in the current schema scope.
     * A representation change does not enter a new resource or instance location.
     */
    private SchemaCheck compileContent(SchemaResourceResolver.Snapshot snapshot, SchemaPlan schema,
                                       SchemaValue value, String uri, int depth) {
        SchemaCodec codec = SchemaCodec.resolve(context, metadata, value.type, null, null);
        // Preserve the specialized allocation-free UUID/URI predicates.
        SchemaCheck compiled = codec == null || value.uuidType || value.uriType
                ? compileSchema(snapshot, schema, value, uri, depth)
                : compileEncoded(snapshot, schema, codec, uri, depth);
        if (value.externalAdapter != null && (compiled == null || compiled.hasFallback())) {
            externalFallbacks++;
        }
        return compiled;
    }

    /** Compiles the same schema against nullable content, without adding schema depth. */
    private SchemaCheck compileOptional(SchemaResourceResolver.Snapshot snapshot, SchemaPlan schema,
                                        SchemaValue value, String uri, int depth) {
        List<CompiledNodeKind> wrappers = new ArrayList<>();
        List<SchemaValue> contents = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        while (value.shape == SchemaValue.Shape.OPTIONAL) {
            if (!visited.add(value.type.toString())) {
                unsupported("recursive Optional content type: " + value.type);
                return null;
            }
            wrappers.add(context.types.nodeKind(value.type));
            value = schemaValue(value.childType);
            contents.add(value);
        }
        SchemaCheck child = compileContent(snapshot, schema, value, uri, depth);
        if (child == null || child.kind == SchemaCheck.Kind.PASS || child.kind == SchemaCheck.Kind.REJECT) {
            return child;
        }
        for (int i = wrappers.size() - 1; i >= 0; i--) {
            child = new SchemaCheck.Unwrapped(wrappers.get(i), contents.get(i), child);
        }
        return child;
    }

    SchemaCheck compilePropertyCodec(SchemaResourceResolver.Snapshot snapshot, Object schema,
                                     TypeMirror domain, String format, String pattern,
                                     String schemaUri, int depth) {
        SchemaCodec codec = SchemaCodec.resolve(context, metadata, domain, format, pattern);
        if (codec == null) return null;
        // Preserve lexical schema scope, but compile against the selected raw shape.
        if (schema instanceof Boolean || schema instanceof BooleanSchema) return booleanCheck(schema, schemaUri);
        SchemaPlan plan = resolvePlan(snapshot, schemaUri);
        if (plan == null) return null;
        String entered = enterScope(plan);
        try {
            return compileEncoded(snapshot, plan, codec, plan.schemaUri().toString(), depth);
        } finally {
            leaveScope(entered);
        }
    }

    private SchemaCheck compileEncoded(SchemaResourceResolver.Snapshot snapshot, SchemaPlan schema,
                                       SchemaCodec codec, String uri, int depth) {
        SchemaCheck child = compileSchema(snapshot, schema, codec.rawValue, uri, depth);
        if (child == null || child.hasFallback()) return null;
        if (child.kind == SchemaCheck.Kind.PASS || child.kind == SchemaCheck.Kind.REJECT) return child;
        return new SchemaCheck.Encoded(codec, child);
    }

    private SchemaCheck compileSchema(SchemaResourceResolver.Snapshot snapshot,
                                      SchemaPlan semanticPlan, SchemaValue value,
                                      String schemaUri, int depth) {
        JsonObject schema = schemaObject(semanticPlan.schema());
        SchemaDialect dialect = semanticPlan.dialect();
        Evaluator.RefEvaluator ref = null;
        Evaluator.DynamicRefEvaluator dynamicRef = null;
        Evaluator.OneOfEvaluator one = null;
        Evaluator.IfThenElseEvaluator conditional = null;
        Evaluator.AllOfEvaluator all = null;
        Evaluator.AnyOfEvaluator any = null;
        Evaluator.NotEvaluator not = null;
        for (Evaluator evaluator : semanticPlan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) ref = (Evaluator.RefEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.DynamicRefEvaluator) dynamicRef = (Evaluator.DynamicRefEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.OneOfEvaluator) one = (Evaluator.OneOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.IfThenElseEvaluator) conditional = (Evaluator.IfThenElseEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.AllOfEvaluator) all = (Evaluator.AllOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.AnyOfEvaluator) any = (Evaluator.AnyOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.NotEvaluator) not = (Evaluator.NotEvaluator) evaluator;
        }
        // Draft-07 planning has already discarded every sibling of $ref.
        if (ref != null && dialect == SchemaDialect.DRAFT_07) {
            return compileReference(snapshot, ref.target(), value, schemaUri, "$ref", depth);
        }
        // Older drafts do not assign assertion semantics to newer keywords.
        // Remove only known-inapplicable keywords, never arbitrary unknown ones.
        if (dialect != SchemaDialect.DRAFT_2020_12) {
            JsonObject applicable = new JsonObject();
            for (String keyword : schema.keySet()) {
                if (dialect.supportsKeyword(keyword)) applicable.put(keyword, schema.getNode(keyword));
            }
            schema = applicable;
        }
        // When every allOf branch has a statically known coverage footprint,
        // project it into the local unevaluated* check. The original branches
        // remain assertions, so failed branches still reject the instance.
        boolean staticAllOfCoverage = false;
        if (depth == 0 && all != null) {
            JsonObject projected = StaticAllOfCoverage.project(schema);
            if (projected != null) {
                schema = projected;
                staticAllOfCoverage = true;
            }
        }
        // Static local coverage is safe only for the selected root schema,
        // with no applicator/reference or dependent-schema annotation exchange.
        // Child schemas are compiled normally but cannot claim their parent's
        // evaluated locations.
        boolean unevaluatedObject = schema.containsKey("unevaluatedProperties");
        boolean unevaluatedArray = schema.containsKey("unevaluatedItems");
        if (unevaluatedObject || unevaluatedArray) {
            String keyword = unevaluatedObject ? "unevaluatedProperties" : "unevaluatedItems";
            // Schema-form dependencies can export evaluated property names.
            // Until that coverage is tracked, delegate the entire schema to runtime.
            String interfering = unevaluatedObject && hasSchemaDependencies(schema)
                    ? "dependencies" : null;
            for (String key : new String[]{"allOf", "anyOf", "oneOf", "if", "then",
                    "else", "$ref", "$dynamicRef", "$recursiveRef",
                    "dependentSchemas", "contains"}) {
                if (interfering != null) break;
                if (schema.containsKey(key) && (!"allOf".equals(key)
                        || !(staticAllOfCoverage || isTrivialTrueAllOf(all)))) {
                    interfering = key;
                    break;
                }
            }
            // Same-schema additionalProperties evaluates every property not matched
            // by properties/patternProperties. If that assertion succeeds, no
            // unevaluated property remains; if it fails, the schema already fails.
            // In a single schema object, successful 'items' covers all remaining
            // indices after prefixItems; unevaluatedItems has no unvisited index.
            // Its assertion still runs normally, so failure cannot be hidden.
            if (interfering == null && unevaluatedObject && unevaluatedArray)
                interfering = "unevaluatedItems";
            if (depth != 0 || interfering != null) {
                String parent = interfering == null ? enclosingKeyword(schemaUri) : interfering;
                if (parent == null && activeReferences > 0) parent = "$ref";
                unsupported(parent == null
                        ? keyword + " in a nested schema requires runtime fallback: cross-schema evaluated-location tracking is not supported by CompiledValidator at "
                                + keywordUri(schemaUri, keyword)
                        : parent + " + " + keyword + " requires runtime fallback: cross-schema evaluated-location tracking is not supported by CompiledValidator at "
                                + keywordUri(schemaUri, keyword));
                return null;
            }
        }
        // Keep the current adjacent-reference fallback boundary until
        // evaluated-location and diagnostic composition are migrated.
        if (ref != null && dynamicRef != null) {
            String keyword = dynamicRef.keyword();
            unsupported("$ref + " + keyword + " at " + keywordUri(schemaUri, keyword)
                    + " requires runtime fallback: adjacent reference assertions");
            return null;
        }
        List<SchemaCheck> checks = new ArrayList<>();
        int localDepth = depth;
        if (ref != null || dynamicRef != null) {
            SchemaCheck referenced;
            if (ref != null) {
                referenced = compileReference(snapshot, ref.target(), value, schemaUri, "$ref", depth);
            } else {
                if (!dynamicScopeEnabled) {
                    unsupported(dynamicRef.keyword() + " at " + keywordUri(schemaUri, dynamicRef.keyword())
                            + " requires runtime fallback: incomplete compilation scope");
                    return null;
                }
                referenced = compileReference(snapshot, dynamicRef.target(scope.values().iterator()),
                        value, schemaUri, dynamicRef.keyword(), depth);
            }
            if (referenced == null || referenced.hasFallback()) return null;
            checks.add(referenced);
            localDepth++;
        }
        boolean hasApplicators = one != null || conditional != null || all != null || any != null || not != null;
        boolean localCoverage = staticAllOfCoverage
                || (unevaluatedObject || unevaluatedArray)
                && any == null && one == null && conditional == null
                && (all == null || isTrivialTrueAllOf(all));
        int keywordDepth = hasApplicators && !localCoverage ? localDepth + 1 : localDepth;
        SchemaCheck siblings = compileKeywords(snapshot, semanticPlan, schema, value, schemaUri, keywordDepth);
        if (siblings == null || siblings.hasFallback()) return null;
        checks.add(siblings);
        if (one != null) {
            SchemaCheck check = oneOf.compile(snapshot, one.plans(), value, schemaUri, localDepth);
            if (check == null || check.hasFallback()) return null;
            checks.add(check);
        }
        if (conditional != null && conditional.ifPlan() != null
                && (conditional.thenPlan() != null || conditional.elsePlan() != null)) {
            SchemaCheck check = compileConditional(snapshot, conditional, value, localDepth);
            if (check == null || check.hasFallback()) return null;
            checks.add(check);
        }
        if (all != null && !isTrivialTrueAllOf(all)) {
            SchemaCheck check = compileBranches(snapshot, all.plans(), SchemaCheck.Kind.ALL_OF, value, schemaUri, localDepth);
            if (check == null) return null;
            checks.add(check);
        }
        if (any != null) {
            SchemaCheck check = compileBranches(snapshot, any.plans(), SchemaCheck.Kind.ANY_OF, value, schemaUri, localDepth);
            if (check == null) return null;
            checks.add(check);
        }
        if (not != null) {
            SchemaCheck child = compileValue(snapshot, not.plan(), value, localDepth + 1);
            if (child == null || child.hasFallback()) return null;
            checks.add(child.kind == SchemaCheck.Kind.PASS
                    ? new SchemaCheck.Reject(diagnostic(schemaUri, "not"))
                    : child.kind == SchemaCheck.Kind.REJECT ? new SchemaCheck.Pass()
                    : new SchemaCheck.ApplicatorCheck(SchemaCheck.Kind.NOT, diagnostic(schemaUri, "not"),
                            java.util.Collections.singletonList(child)));
        }
        checks.removeIf(check -> check.kind == SchemaCheck.Kind.PASS);
        if (checks.isEmpty()) return new SchemaCheck.Pass();
        return checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    private SchemaCheck compileReference(SchemaResourceResolver.Snapshot snapshot,
                                         SchemaPlan target, SchemaValue value,
                                         String sourceUri, String keyword, int depth) {
        if (target == null) return null;
        String targetUri = target.schemaUri().toString();
        String referenceKey = targetUri + "\\u0000"
                + (value.type == null ? "Object" : value.type.toString())
                + "\\u0000" + value.shape
                + (dynamicScopeEnabled ? "\\u0000" + scopeKey() : "");
        SchemaCheck.ReferenceCheck reference = boundReferences.get(referenceKey);
        if (reference != null) {
            if (reference.binding) reference.recursive = true;
            return reference;
        }
        if (dynamicScopeEnabled && specializedReferences.add(referenceKey)
                && specializedReferences.size() > MAX_SPECIALIZED_REFERENCES) {
            unsupported("$dynamicRef specialization exceeds "
                    + MAX_SPECIALIZED_REFERENCES + " distinct schema contexts");
            return null;
        }
        reference = new SchemaCheck.ReferenceCheck(targetUri, diagnostic(sourceUri, keyword));
        boundReferences.put(referenceKey, reference);
        try {
            activeReferences++;
            reference.target = compileValue(snapshot, target, value, depth + 1);
        } finally {
            activeReferences--;
            reference.binding = false;
            // Only active bindings are shared; preserve reference-site diagnostics.
            boundReferences.remove(referenceKey);
        }
        if (reference.target == null || reference.target.hasFallback()) return null;
        return reference.recursive ? reference : reference.target;
    }

    /**
     * Compile each assertion family independently, then conjunct the results.
     * A type keyword is just another independent assertion: it neither enables
     * nor disables string, numeric, array, or object keywords.
     *
     * A few object/array keywords share a semantic evaluation scope (e.g.
     * additionalProperties needs the local properties coverage). The family
     * compilers preserve that scope; they do not depend on a type assertion.
     */
    private SchemaCheck compileKeywords(SchemaResourceResolver.Snapshot snapshot,
                                        SchemaPlan semanticPlan, JsonObject schema,
                                        SchemaValue value, String uri, int depth) {
        JsonObject array = new JsonObject();
        JsonObject object = new JsonObject();

        for (String keyword : schema.keySet()) {
            if (isAnnotation(keyword)) continue;
            // In the standard Draft 2020-12 Content vocabulary these keywords
            // are annotations, not validation assertions. Never assume that
            // semantic role for an unverified custom dialect/vocabulary.
            if (keyword.equals("contentEncoding") || keyword.equals("contentMediaType")
                    || keyword.equals("contentSchema")) {
                if (snapshot.dialect(uri) == SchemaDialect.DRAFT_07) {
                    unsupported("Draft-07 content assertion at " + keywordUri(uri, keyword)
                            + " requires runtime evaluation");
                    return null;
                }
                if (!canCompileStandardDialect(snapshot)) return null;
                continue;
            }
            switch (keyword) {
                case "$ref": case "$dynamicRef": case "$recursiveRef":
                case "oneOf": case "allOf": case "anyOf": case "not":
                case "if": case "then": case "else":
                case "type": case "const": case "enum":
                case "minLength": case "maxLength": case "pattern": case "format":
                case "minimum": case "maximum": case "exclusiveMinimum":
                case "exclusiveMaximum": case "multipleOf":
                    // Scalar semantics come exclusively from the planned node.
                    break;
                case "items": case "additionalItems": case "unevaluatedItems": case "prefixItems": case "uniqueItems":
                case "minItems": case "maxItems":
                case "contains": case "minContains": case "maxContains":
                    array.put(keyword, schema.getNode(keyword));
                    break;
                case "properties": case "unevaluatedProperties": case "patternProperties": case "propertyNames":
                case "required": case "additionalProperties": case "minProperties":
                case "maxProperties": case "dependentRequired": case "dependentSchemas":
                case "dependencies":
                    object.put(keyword, schema.getNode(keyword));
                    break;
                default:
                    // Never omit an unsupported keyword while compiling others.
                    if ("$dynamicRef".equals(keyword) || "$recursiveRef".equals(keyword)) {
                        unsupported(keyword + " at " + keywordUri(uri, keyword)
                                + " requires runtime dynamic-scope resolution");
                    } else if ("$vocabulary".equals(keyword)) {
                        unsupported(dialectFallbackReason(snapshot, uri));
                    } else {
                        unsupported("unsupported keyword '" + keyword + "' at " + keywordUri(uri, keyword)
                                + " requires runtime evaluation");
                    }
                    return null;
            }
        }
        List<SchemaCheck> checks = scalars.compile(semanticPlan, value);
        if (checks == null) return null;
        if (checks.isEmpty() && array.isEmpty() && object.isEmpty()) {
            return new SchemaCheck.Pass();
        }

        // Custom vocabularies can redefine whether a keyword is an assertion.
        // A syntactically compilable keyword is not necessarily active.
        if (!canCompileStandardDialect(snapshot)) {
            unsupported(dialectFallbackReason(snapshot, uri));
            return null;
        }

        if (checks.size() == 1 && checks.get(0).kind == SchemaCheck.Kind.REJECT) {
            return checks.get(0);
        }
        if (!array.isEmpty()) {
            if (value.externalAdapter != null && Boolean.TRUE.equals(array.getNode("uniqueItems"))) {
                unsupported("uniqueItems on a local ExternalNode at " + keywordUri(uri, "uniqueItems")
                        + " requires runtime JSON equality");
                return null;
            }
            SchemaValue arrayValue = value.externalAdapter != null || value.isArrayLike()
                    ? value : SchemaValue.dynamic();
            SchemaCheck check = arrays.compile(snapshot, array, arrayValue, uri, depth);
            if (check == null) return null;
            checks.add(new SchemaCheck.ShapeGuard("ARRAY", arrayValue, check));
        }
        if (!object.isEmpty() && value.externalAdapter != null) {
            SchemaCheck check = objects.compileNested(value.type, snapshot, object, uri, depth);
            if (check == null) return null;
            checks.add(new SchemaCheck.ShapeGuard("OBJECT", value, check));
        } else if (!object.isEmpty()) {
            // Analyze the entire object-keyword scope with a representation-
            // neutral value first. A final POJO's missing or constant property
            // must not hide a schema feature that the compiler cannot handle.
            SchemaCheck semantic = objects.compileNested(null, snapshot, object, uri, depth);
            if (semantic == null) return null;
            SchemaCheck check = semantic;
            if (value.type != null && value.shape == SchemaValue.Shape.OBJECT) {
                // Only after schema coverage succeeds may we select faster
                // static POJO access. If it is unsafe, retain Nodes traversal.
                int previousExternalFallbacks = externalFallbacks;
                SchemaCheck optimized = objects.compileNested(value.type, snapshot, object, uri, depth);
                if (externalFallbacks != previousExternalFallbacks) return null;
                // A localized fallback is still a compiled semantic check.
                // Keep it when selecting direct POJO getters; never erase
                // unsupported child constraints because of representation.
                if (optimized != null && optimized.hasFallback() == semantic.hasFallback()) {
                    check = optimized;
                }
            }
            checks.add(new SchemaCheck.ShapeGuard("OBJECT", value, check));
        }
        if (checks.isEmpty()) return new SchemaCheck.Pass();
        return checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    /** Array-form dependencies do not export evaluated locations. */
    private static boolean hasSchemaDependencies(JsonObject schema) {
        Object raw = schema.getNode("dependencies");
        if (JsonType.of(raw) != JsonType.OBJECT) return false;
        for (Map.Entry<String, Object> entry : Nodes.entrySetInObject(raw)) {
            JsonType type = JsonType.of(entry.getValue());
            if (type == JsonType.OBJECT || type == JsonType.BOOLEAN) return true;
        }
        return false;
    }

    /** Literal true branches have no evaluated locations or assertions. */
    private static boolean isTrivialTrueAllOf(Evaluator.AllOfEvaluator all) {
        if (all == null || all.plans().isEmpty()) return false;
        for (SchemaPlan branch : all.plans()) {
            if (!(branch.schema() instanceof BooleanSchema)
                    || !((BooleanSchema) branch.schema()).booleanValue()) return false;
        }
        return true;
    }

    private SchemaCheck compileConditional(SchemaResourceResolver.Snapshot snapshot,
                                           Evaluator.IfThenElseEvaluator conditional,
                                           SchemaValue value, int depth) {
        SchemaCheck condition = compileValue(snapshot, conditional.ifPlan(), value, depth + 1);
        if (condition == null || condition.hasFallback()) return null;
        if (condition.kind == SchemaCheck.Kind.PASS || condition.kind == SchemaCheck.Kind.REJECT) {
            SchemaPlan selected = condition.kind == SchemaCheck.Kind.PASS
                    ? conditional.thenPlan() : conditional.elsePlan();
            return selected == null ? new SchemaCheck.Pass() : compileValue(snapshot, selected, value, depth + 1);
        }
        SchemaCheck thenCheck = null;
        SchemaCheck elseCheck = null;
        if (conditional.thenPlan() != null) {
            thenCheck = compileValue(snapshot, conditional.thenPlan(), value, depth + 1);
            if (thenCheck == null || thenCheck.hasFallback()) return null;
        }
        if (conditional.elsePlan() != null) {
            elseCheck = compileValue(snapshot, conditional.elsePlan(), value, depth + 1);
            if (elseCheck == null || elseCheck.hasFallback()) return null;
        }
        return new SchemaCheck.ConditionalCheck(condition, thenCheck, elseCheck);
    }

    private SchemaCheck compileBranches(SchemaResourceResolver.Snapshot snapshot,
                                        List<SchemaPlan> plans, SchemaCheck.Kind kind,
                                        SchemaValue value, String uri, int depth) {
        if (plans.isEmpty()) return null;
        List<SchemaCheck> branches = new ArrayList<>(plans.size());
        for (SchemaPlan plan : plans) {
            SchemaCheck child = compileValue(snapshot, plan, value, depth + 1);
            if (child == null || child.hasFallback()) return null;
            branches.add(child);
        }
        if (kind == SchemaCheck.Kind.ALL_OF) {
            // Preserve every failing branch for diagnostic emission.
            branches.removeIf(branch -> branch.kind == SchemaCheck.Kind.PASS);
            return branches.isEmpty() ? new SchemaCheck.Pass()
                    : new SchemaCheck.ApplicatorCheck(kind, diagnostic(uri, "allOf"), branches);
        }
        for (SchemaCheck branch : branches) {
            if (branch.kind == SchemaCheck.Kind.PASS) return new SchemaCheck.Pass();
        }
        branches.removeIf(branch -> branch.kind == SchemaCheck.Kind.REJECT);
        return branches.isEmpty() ? new SchemaCheck.Reject(diagnostic(uri, "anyOf"))
                : new SchemaCheck.ApplicatorCheck(kind, diagnostic(uri, "anyOf"), branches);
    }

    /**
     * Explain the first unsupported schema location, not simply the root where
     * compilation eventually returned null. Never invent a keyword pair: a
     * single dynamic reference or unsupported dialect is also a valid reason.
     */
    private static String explainFailure(SchemaResourceResolver.Snapshot snapshot,
                                         Object rawSchema, String uri) {
        if (JsonType.of(rawSchema) != JsonType.OBJECT)
            return "schema at " + uri + " has no supported direct representation";
        JsonObject schema = schemaObject(rawSchema);
        if (schema.containsKey("$dynamicRef") || schema.containsKey("$recursiveRef")) {
            String keyword = schema.containsKey("$dynamicRef") ? "$dynamicRef" : "$recursiveRef";
            return keyword + " at " + keywordUri(uri, keyword)
                    + " requires runtime dynamic-scope resolution";
        }
        if (!canCompileStandardDialect(snapshot)) return dialectFallbackReason(snapshot, uri);
        String[] ordered = {"unevaluatedProperties", "unevaluatedItems", "$ref", "oneOf",
                "anyOf", "allOf", "not", "if", "then", "else", "contains",
                "dependentSchemas", "properties", "patternProperties", "additionalProperties",
                "prefixItems", "items", "const", "enum", "type", "format", "pattern",
                "multipleOf", "required", "dependentRequired", "propertyNames"};
        String first = null;
        for (String keyword : ordered) {
            if (!schema.containsKey(keyword)) continue;
            if (first == null) first = keyword;
            String enclosing = enclosingKeyword(uri);
            if (enclosing != null && ("unevaluatedProperties".equals(keyword)
                    || "unevaluatedItems".equals(keyword))) {
                return enclosing + " + " + keyword
                        + " requires runtime fallback: cross-schema evaluated-location tracking is not supported by CompiledValidator at " + keywordUri(uri, keyword);
            }
            if ("$ref".equals(keyword)) {
                return "$ref at " + keywordUri(uri, keyword)
                        + " cannot be fully resolved or directly compiled";
            }
        }
        if (first != null) {
            return "schema keyword '" + first + "' at " + keywordUri(uri, first)
                    + " cannot be fully compiled with this schema and Java value projection";
        }
        return "schema at " + uri + " cannot be fully compiled with this Java value projection";
    }

    private static String dialectFallbackReason(SchemaResourceResolver.Snapshot snapshot, String uri) {
        for (int i = 0; i < snapshot.documents.length; i++) {
            String document = snapshot.documents[i];
            if (document.contains("\"$vocabulary\"")) {
                return "$vocabulary at " + snapshot.uris[i]
                        + " requires runtime vocabulary interpretation";
            }
            if (document.contains("\"format-assertion\"")) {
                return "format-assertion vocabulary at " + snapshot.uris[i]
                        + " requires runtime dialect interpretation";
            }
        }
        return "custom $schema at " + uri + " requires runtime vocabulary interpretation";
    }

    /** Nearest enclosing applicator or structural keyword in a JSON Pointer. */
    private static String enclosingKeyword(String uri) {
        int hash = uri.indexOf('#');
        if (hash < 0) return null;
        String pointer = decodeUriFragment(uri.substring(hash + 1));
        String[] keywords = {"allOf", "anyOf", "oneOf", "not", "if", "then",
                "else", "contains", "dependentSchemas", "properties",
                "patternProperties", "items", "prefixItems"};
        String enclosing = null;
        int nearest = -1;
        for (String keyword : keywords) {
            int at = pointer.lastIndexOf("/" + keyword + "/");
            if (at > nearest) {
                nearest = at;
                enclosing = keyword;
            }
            if (pointer.endsWith("/" + keyword) && pointer.length() - keyword.length() - 1 > nearest) {
                nearest = pointer.length() - keyword.length() - 1;
                enclosing = keyword;
            }
        }
        return enclosing;
    }

    /**
     * Applies a nested resource identifier before deriving keyword locations.
     * A changed $id starts a new schema resource, so its keyword pointer resets
     * to that resource's root just as it does in SchemaPlanner.
     */
    static String effectiveSchemaUri(String schemaUri, JsonObject schema) {
        Object rawId = schema.getNode("$id");
        if (!(rawId instanceof String)) return schemaUri;
        String id = SchemaUtil.stripFragment((String) rawId);
        if (id.isEmpty()) return schemaUri;
        URI base = resourceUri(schemaUri);
        URI resolved = SchemaUtil.resolveUri(base, URI.create(id));
        return resolved.equals(base) ? schemaUri : resolved.toString();
    }

    /**
     * Creates source metadata for a JSON Schema keyword at the current schema URI.
     * The URI may include a JSON Pointer fragment identifying a nested schema.
     */
    static SchemaCheck.Diagnostic diagnostic(String schemaUri, String keyword) {
        return createDiagnostic(schemaUri, keyword, true);
    }

    /** Creates source metadata for a boolean false schema, which has no keyword token. */
    static SchemaCheck.Diagnostic schemaDiagnostic(String schemaUri, String keyword) {
        return createDiagnostic(schemaUri, keyword, false);
    }

    private static SchemaCheck.Diagnostic createDiagnostic(String schemaUri, String keyword,
                                                            boolean appendKeyword) {
        int hash = schemaUri.indexOf('#');
        String fragment = hash < 0 ? null : schemaUri.substring(hash + 1);
        String pointer = fragment == null || fragment.isEmpty()
                ? "" : decodeUriFragment(fragment);
        if (!pointer.isEmpty() && !pointer.startsWith("/")) return null;
        if (appendKeyword) {
            pointer += "/" + keyword.replace("~", "~0").replace("/", "~1");
        }
        return new SchemaCheck.Diagnostic(keyword, resourceUri(schemaUri).toString(), pointer);
    }

    /** Returns the resource part without asking URI to parse a possibly raw JSON Pointer fragment. */
    private static URI resourceUri(String schemaUri) {
        int hash = schemaUri.indexOf('#');
        return URI.create(hash < 0 ? schemaUri : schemaUri.substring(0, hash));
    }

    /** Decodes percent-encoded UTF-8 bytes without treating '+' as a space. */
    private static String decodeUriFragment(String fragment) {
        StringBuilder decoded = new StringBuilder(fragment.length());
        for (int i = 0; i < fragment.length();) {
            if (fragment.charAt(i) != '%' || i + 2 >= fragment.length()
                    || Character.digit(fragment.charAt(i + 1), 16) < 0
                    || Character.digit(fragment.charAt(i + 2), 16) < 0) {
                decoded.append(fragment.charAt(i++));
                continue;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            while (i + 2 < fragment.length() && fragment.charAt(i) == '%'
                    && Character.digit(fragment.charAt(i + 1), 16) >= 0
                    && Character.digit(fragment.charAt(i + 2), 16) >= 0) {
                int value = Character.digit(fragment.charAt(i + 1), 16) * 16
                        + Character.digit(fragment.charAt(i + 2), 16);
                bytes.write(value);
                i += 3;
            }
            decoded.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        }
        return decoded.toString();
    }

    static String keywordUri(String base, String keyword) {
        return base + (base.contains("#") ? "/" : "#/") + keyword;
    }

    /** The supported Draft 2020-12 always defines dependentRequired. */
    static Boolean supportsDependentRequired(SchemaResourceResolver.Snapshot snapshot,
                                              String schemaUri, JsonObject schema) {
        return canCompileStandardDialect(snapshot) && !schema.containsKey("$vocabulary")
                ? Boolean.TRUE : null;
    }

    /** Unknown vocabularies can change assertion semantics, so remain fallback. */
    private static boolean canCompileStandardDialect(SchemaResourceResolver.Snapshot snapshot) {
        if (snapshot.customDialect) return false;
        for (String source : snapshot.documents) {
            if (source.contains("\"format-assertion\"") || source.contains("\"$vocabulary\""))
                return false;
        }
        return true;
    }

    static String childUri(String base, String keyword, int index) {
        return base + (base.contains("#") ? "/" : "#/") + keyword + "/" + index;
    }

    /** Only JSON Schema annotation / definition keywords may be skipped. */
    static boolean isAnnotation(String key) {
        return key.equals("$schema") || key.equals("$id") || key.equals("title")
                || key.equals("description") || key.equals("default") || key.equals("examples")
                || key.equals("$comment") || key.equals("deprecated") || key.equals("readOnly")
                || key.equals("writeOnly") || key.equals("definitions") || key.equals("$defs")
                || key.equals("$anchor") || key.equals("$dynamicAnchor")
                || key.equals("$recursiveAnchor");
    }

    /** JOJO metadata is not part of the JSON Schema keyword object. */
    static JsonObject schemaObject(Object rawSchema) {
        return rawSchema instanceof ObjectSchema
                ? new JsonObject(((ObjectSchema) rawSchema).dynamicMembers())
                : Nodes.toJsonObject(rawSchema);
    }

}
