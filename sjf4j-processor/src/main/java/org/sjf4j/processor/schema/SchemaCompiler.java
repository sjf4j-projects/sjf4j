package org.sjf4j.processor.schema;

import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaNullability;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.type.TypeMirror;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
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
    private final Map<String, SchemaCheck> completedReferences = new HashMap<>();
    private String fallbackReason;
    private int activeReferences;
    // Tracks the outer-to-inner resource scope during compilation.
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

    private final boolean input;
    private final boolean localCoverageFallback;
    private final boolean reuseReferences;
    private final boolean guardedCoverage;

    SchemaCompiler(CompilationContext context, CompiledMetadata metadata,
                   boolean input, boolean localCoverageFallback, boolean reuseReferences, boolean defaultRegex) {
        this.input = input;
        this.reuseReferences = reuseReferences;
        this.guardedCoverage = reuseReferences && defaultRegex;
        this.localCoverageFallback = localCoverageFallback;
        this.context = context;
        this.metadata = metadata;
        this.objects = new ObjectCompiler(context, this);
        this.scalars = new ScalarCompiler(this::unsupported);
        this.arrays = new ArrayCompiler(this, input);
        this.oneOf = new OneOfCompiler(context, this);
    }

    SchemaValue schemaValue(TypeMirror type) {
        return SchemaValue.of(context, type);
    }

    /** Compiles a non-object root, including a root oneOf or selected JSON Pointer fragment. */
    SchemaCheck compileRoot(TypeMirror type, SchemaResourceResolver.Snapshot snapshot) {
        SchemaPlan selected = snapshot.selectedPlan;
        if (selected == null) {
            unsupported("unresolved selected schema at " + snapshot.selectedUri);
            return null;
        }
        if (selected.schema() instanceof BooleanSchema) {
            return booleanCheck(selected.schema(), selected.schemaUri().toString());
        }
        // A custom meta-schema can redefine vocabularies, including the
        // semantics of an otherwise empty or ref-only schema. Never emit
        // direct predicates under an unknown dialect.
        if (snapshot.vocabularyFallback != null) {
            unsupported(snapshot.vocabularyFallback);
            return null;
        }
        dynamicScopeEnabled = snapshot.hasDynamicRef;
        projectionScope = input ? null : SchemaNullability.Scope.of(selected);
        try {
            SchemaCheck result = compileValue(selected, schemaValue(type), 0);
            return projectionUnsupported ? null : result;
        } finally {
            projectionScope = null;
        }
    }

    private SchemaNullability.Scope projectionScope;
    private boolean projectionUnsupported;
    private final Map<SchemaNullability.Scope, Integer> projectionScopes = new HashMap<>();
    private final Map<SchemaNullability.Scope, SchemaNullability.Projection> projectionRules = new HashMap<>();

    SchemaNullability.Projection propertyProjection(SchemaPlan local) {
        if (input) return null;
        SchemaNullability.Scope current = projectionScope == null ? SchemaNullability.Scope.of(local) : projectionScope;
        if (current.isUnknown()) {
            projectionUnsupported = true;
            unsupported("variable member or array index at " + local.schemaUri()
                    + " requires whole-method runtime projection");
            return null;
        }
        SchemaNullability.Projection rule = projectionRules.computeIfAbsent(current, SchemaNullability.Scope::projection);
        return rule.isEmpty() ? null : rule;
    }

    private String projectionScopeKey() {
        if (input || projectionScope == null) return "";
        return Integer.toString(projectionScopes.computeIfAbsent(projectionScope, ignored -> projectionScopes.size()));
    }

    private SchemaCheck compileAt(SchemaPlan plan, SchemaValue value, int depth, SchemaNullability.Scope next) {
        SchemaNullability.Scope previous = projectionScope;
        boolean previousUnsupported = projectionUnsupported;
        String previousReason = fallbackReason;
        int previousExternalFallbacks = externalFallbacks;
        projectionScope = next;
        projectionUnsupported = false;
        try {
            SchemaCheck check = compileValue(plan, value, depth);
            if ((projectionUnsupported || check == null || check.hasFallback())
                    && !input && reuseReferences && localCoverageFallback
                    && value.externalAdapter == null && externalFallbacks == previousExternalFallbacks
                    && next != null && !next.isUnknown()
                    && next.equals(SchemaNullability.Scope.of(plan))) {
                // Re-enter the local schema with the same unconditional
                // projection and dynamic resource scope as the enclosing
                // validator. The entire child is evaluated by Runtime, not
                // just the assertion whose projection could not be compiled.
                String reason = fallbackReason;
                String entered = enterScope(plan);
                try {
                    SchemaCheck local = runtimeSubtree(plan.schemaUri().toString(),
                            schemaDiagnostic(plan.schemaUri().toString(), "subschema"), reason);
                    projectionUnsupported = false;
                    fallbackReason = previousReason;
                    return local;
                } finally {
                    leaveScope(entered);
                }
            }
            return check;
        } finally {
            projectionScope = previous;
            projectionUnsupported |= previousUnsupported;
        }
    }

    SchemaCheck compileItem(SchemaPlan plan, SchemaValue value, int depth, int index, boolean suffix) {
        // Boolean schemas never inspect representation. Do not resolve a
        // selector through the compile-time placeholder of a custom engine.
        if (plan.schema() instanceof BooleanSchema) return booleanCheck(plan.schema(), plan.schemaUri().toString());
        return compileAt(plan, value, depth, input || projectionScope == null ? null
                : suffix ? projectionScope.itemsFrom(index) : projectionScope.item(index));
    }

    SchemaCheck compileMember(String name, SchemaPlan plan, SchemaValue value, int depth) {
        if (plan.schema() instanceof BooleanSchema) return booleanCheck(plan.schema(), plan.schemaUri().toString());
        return compileAt(plan, value, depth, input || projectionScope == null ? null : projectionScope.member(name));
    }

    /** Finite name splitting is limited to boolean Node predicates using
     * the default regex engine, whose literal anchor semantics are known. */
    boolean finitePatternNamesEnabled() {
        return !input && guardedCoverage;
    }

    boolean sameMemberProjection(List<String> names) {
        if (projectionScope == null || names.isEmpty()) return true;
        SchemaNullability.Scope first = projectionScope.member(names.get(0));
        if (first.isUnknown()) return false;
        for (int i = 1; i < names.size(); i++)
            if (!first.equals(projectionScope.member(names.get(i)))) return false;
        return true;
    }

    SchemaCheck compileDynamicMember(Evaluator.PropertiesEvaluator owner, SchemaPlan plan, SchemaValue value, int depth, boolean additional) {
        if (plan.schema() instanceof BooleanSchema) return booleanCheck(plan.schema(), plan.schemaUri().toString());
        return compileAt(plan, value, depth, input || projectionScope == null ? null
                : projectionScope.dynamicMember(owner, plan, additional));
    }

    SchemaCheck compileValue(SchemaPlan plan, SchemaValue value, int depth) {
        String uri = plan.schemaUri().toString();
        if (plan.schema() instanceof BooleanSchema) return booleanCheck(plan.schema(), uri);
        String entered = enterScope(plan);
        try {
            SchemaCheck compiled = value.shape == SchemaValue.Shape.OPTIONAL
                    ? compileOptional(plan, value, uri, depth)
                    : compileContent(plan, value, uri, depth);
            if ((compiled == null || compiled.hasFallback()) && fallbackReason == null) {
                unsupported("schema at " + uri + " cannot be fully compiled with this Java value projection");
            }
            return compiled;
        } finally {
            leaveScope(entered);
        }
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
    private SchemaCheck compileContent(SchemaPlan schema,
                                       SchemaValue value, String uri, int depth) {
        SchemaCodec codec = SchemaCodec.resolve(context, metadata, value.type, null, null);
        // Preserve the specialized allocation-free UUID/URI predicates.
        SchemaCheck compiled = codec == null || value.uuidType || value.uriType
                ? compileSchema(schema, value, uri, depth)
                : compileEncoded(schema, codec, uri, depth);
        if (value.externalAdapter != null && (compiled == null || compiled.hasFallback())) {
            externalFallbacks++;
        }
        return compiled;
    }

    /** Compiles the same schema against nullable content, without adding schema depth. */
    private SchemaCheck compileOptional(SchemaPlan schema,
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
        SchemaCheck child = compileContent(schema, value, uri, depth);
        if (child == null || child.kind == SchemaCheck.Kind.PASS || child.kind == SchemaCheck.Kind.REJECT) {
            return child;
        }
        for (int i = wrappers.size() - 1; i >= 0; i--) {
            child = new SchemaCheck.Unwrapped(wrappers.get(i), contents.get(i), child);
        }
        return child;
    }

    SchemaCheck compilePropertyCodec(SchemaPlan plan,
                                     TypeMirror domain, String format, String pattern, int depth) {
        SchemaCodec codec = SchemaCodec.resolve(context, metadata, domain, format, pattern);
        if (codec == null) return null;
        // Preserve lexical schema scope, but compile against the selected raw shape.
        if (plan.schema() instanceof BooleanSchema)
            return booleanCheck(plan.schema(), plan.schemaUri().toString());
        String entered = enterScope(plan);
        try {
            return compileEncoded(plan, codec, plan.schemaUri().toString(), depth);
        } finally {
            leaveScope(entered);
        }
    }

    private SchemaCheck compileEncoded(SchemaPlan schema,
                                       SchemaCodec codec, String uri, int depth) {
        SchemaCheck child = compileSchema(schema, codec.rawValue, uri, depth);
        if (child == null || child.hasFallback()) return null;
        if (child.kind == SchemaCheck.Kind.PASS || child.kind == SchemaCheck.Kind.REJECT) return child;
        return new SchemaCheck.Encoded(codec, child);
    }

    private SchemaCheck compileSchema(SchemaPlan semanticPlan, SchemaValue value,
                                      String schemaUri, int depth) {
        SchemaDialect dialect = semanticPlan.dialect();
        Evaluator.RefEvaluator ref = null;
        Evaluator.DynamicRefEvaluator dynamicRef = null;
        Evaluator.OneOfEvaluator one = null;
        Evaluator.IfThenElseEvaluator conditional = null;
        SchemaPlan[] all = null;
        Evaluator.AnyOfEvaluator any = null;
        Evaluator.NotEvaluator not = null;
        Evaluator.UnevaluatedEvaluator unevaluated = null;
        boolean schemaDependencies = false;
        boolean dependentSchemas = false;
        boolean contains = false;
        for (Evaluator evaluator : semanticPlan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) ref = (Evaluator.RefEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.DynamicRefEvaluator) dynamicRef = (Evaluator.DynamicRefEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.OneOfEvaluator) one = (Evaluator.OneOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.IfThenElseEvaluator) conditional = (Evaluator.IfThenElseEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.AllOfEvaluator) all = ((Evaluator.AllOfEvaluator) evaluator).plans();
            else if (evaluator instanceof Evaluator.AnyOfEvaluator) any = (Evaluator.AnyOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.NotEvaluator) not = (Evaluator.NotEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.DependenciesEvaluator)
                schemaDependencies = !((Evaluator.DependenciesEvaluator) evaluator).dependentPlans().isEmpty();
            else if (evaluator instanceof Evaluator.DependentSchemasEvaluator)
                dependentSchemas = !((Evaluator.DependentSchemasEvaluator) evaluator).dependentPlans().isEmpty();
            else if (evaluator instanceof Evaluator.ContainsEvaluator)
                contains = ((Evaluator.ContainsEvaluator) evaluator).containsPlan() != null;
            else if (evaluator instanceof Evaluator.ContentEvaluator) {
                Evaluator.ContentEvaluator content = (Evaluator.ContentEvaluator) evaluator;
                String keyword = content.contentEncoding() != null ? "contentEncoding" : "contentMediaType";
                unsupported("Draft-07 content assertion at " + keywordUri(schemaUri, keyword)
                        + " requires runtime evaluation");
                return null;
            } else if (!(evaluator instanceof Evaluator.TypeEvaluator
                    || evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator
                    || evaluator instanceof Evaluator.NumberEvaluator
                    || evaluator instanceof Evaluator.MultipleOfEvaluator
                    || evaluator instanceof Evaluator.StringEvaluator
                    || evaluator instanceof Evaluator.PatternEvaluator
                    || evaluator instanceof Evaluator.FormatEvaluator
                    || evaluator instanceof Evaluator.ObjectEvaluator
                    || evaluator instanceof Evaluator.PropertiesEvaluator
                    || evaluator instanceof Evaluator.RequiredEvaluator
                    || evaluator instanceof Evaluator.PropertyNamesEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator
                    || evaluator instanceof Evaluator.ItemsEvaluator)) {
                unsupported("unsupported evaluator " + evaluator.getClass().getName()
                        + " at " + schemaUri + " requires runtime evaluation");
                return null;
            }
        }
        // Draft-07 planning has already discarded every sibling of $ref.
        if (ref != null && dialect == SchemaDialect.DRAFT_07) {
            return compileReference(ref.target(), value, schemaUri, "$ref", depth);
        }
        // Project proven same-instance coverage into the local unevaluated*
        // check, retaining the original assertions. Object proofs are safe
        // at nested instance boundaries in both compiled modes.
        StaticCoverage coverage = unevaluated != null
                && (input || depth == 0 || unevaluated.unevaluatedPropertiesPlan() != null)
                ? StaticCoverage.project(semanticPlan, guardedCoverage && value.externalAdapter == null) : null;
        if (coverage != null && coverage.kind == StaticCoverage.Kind.DYNAMIC) coverage = null;
        // Unproved nested node coverage retains the whole-method fallback.
        boolean unevaluatedObject = unevaluated != null && unevaluated.unevaluatedPropertiesPlan() != null
                && !(coverage != null && coverage.object && coverage.kind == StaticCoverage.Kind.ALL);
        boolean unevaluatedArray = unevaluated != null && unevaluated.unevaluatedItemsPlan() != null
                && !(coverage != null && !coverage.object && coverage.kind == StaticCoverage.Kind.ALL);
        if (unevaluatedObject || unevaluatedArray) {
            String keyword = unevaluatedObject ? "unevaluatedProperties" : "unevaluatedItems";
            String interfering = null;
            boolean provenObject = unevaluatedObject && coverage != null && coverage.object;
            if (unevaluatedObject && schemaDependencies && !provenObject) interfering = "dependencies";
            else if (all != null && coverage == null && !isTrivialTrueAllOf(all)) interfering = "allOf";
            else if (any != null && !provenObject) interfering = "anyOf";
            else if (one != null && !provenObject) interfering = "oneOf";
            else if (conditional != null && conditional.ifPlan() != null && !provenObject) interfering = "if";
            else if (ref != null && coverage == null) interfering = "$ref";
            else if (dynamicRef != null) interfering = dynamicRef.keyword();
            else if (dependentSchemas && !provenObject) interfering = "dependentSchemas";
            else if (contains && !provenObject && !(input && unevaluatedArray && !unevaluatedObject)) interfering = "contains";
            else if (unevaluatedObject && unevaluatedArray) interfering = "unevaluatedItems";
            if ((!input && depth != 0 && !provenObject) || interfering != null) {
                // A predicate can delegate a complete subschema
                // without exporting evaluated locations. The enclosing
                // coverage proof rejects any unproved same-instance coverage.
                // Dynamic references require the original outer scope.
                if (localCoverageFallback && depth != 0) {
                    return runtimeSubtree(schemaUri, diagnostic(schemaUri, keyword),
                            "unproved evaluated-location coverage");
                }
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
        if (ref == null && dynamicRef == null && one == null && conditional == null
                && all == null && any == null && not == null) {
            return compileKeywords(semanticPlan, coverage, value, schemaUri, depth);
        }
        List<SchemaCheck> checks = new ArrayList<>();
        if (ref != null || dynamicRef != null) {
            SchemaCheck referenced;
            if (ref != null) {
                referenced = compileReference(ref.target(), value, schemaUri, "$ref", depth);
            } else {
                if (!dynamicScopeEnabled) {
                    unsupported(dynamicRef.keyword() + " at " + keywordUri(schemaUri, dynamicRef.keyword())
                            + " requires runtime fallback: incomplete compilation scope");
                    return null;
                }
                referenced = compileReference(dynamicRef.target(scope.values().iterator()),
                        value, schemaUri, dynamicRef.keyword(), depth);
            }
            if (referenced == null || referenced.hasFallback()) return null;
            checks.add(referenced);
        }
        // Siblings are assertions on the same schema node and same Java
        // projection; do not invent another scope or schema depth for them.
        SchemaCheck siblings = compileKeywords(semanticPlan, coverage, value, schemaUri, depth);
        if (siblings == null || siblings.hasFallback()) return null;
        checks.add(siblings);
        if (one != null) {
            SchemaCheck check = oneOf.compile(one.plans(), value, schemaUri, depth);
            if (check == null || check.hasFallback()) return null;
            checks.add(pruneObjectBranches(value, siblings, check));
        }
        if (conditional != null && conditional.ifPlan() != null
                && (conditional.thenPlan() != null || conditional.elsePlan() != null)) {
            SchemaCheck check = compileConditional(conditional, value, depth);
            if (check == null || check.hasFallback()) return null;
            checks.add(check);
        }
        if (all != null && !isTrivialTrueAllOf(all)) {
            SchemaCheck check = compileBranches(all, SchemaCheck.Kind.ALL_OF, value, schemaUri, depth);
            if (check == null) return null;
            checks.add(check);
        }
        if (any != null) {
            SchemaCheck check = compileBranches(any.plans(), SchemaCheck.Kind.ANY_OF, value, schemaUri, depth);
            if (check == null) return null;
            checks.add(pruneObjectBranches(value, siblings, check));
        }
        if (not != null) {
            SchemaCheck child = compileValue(not.plan(), value, depth + 1);
            if (child == null || child.hasFallback()) return null;
            checks.add(child.kind == SchemaCheck.Kind.PASS
                    ? new SchemaCheck.Reject(diagnostic(schemaUri, "not"))
                    : child.kind == SchemaCheck.Kind.REJECT ? new SchemaCheck.Pass()
                    : new SchemaCheck.ApplicatorCheck(SchemaCheck.Kind.NOT, diagnostic(schemaUri, "not"),
                            Collections.singletonList(child)));
        }
        checks.removeIf(check -> check.kind == SchemaCheck.Kind.PASS);
        if (checks.isEmpty()) return new SchemaCheck.Pass();
        return checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    private SchemaCheck runtimeSubtree(String uri, SchemaCheck.Diagnostic diagnostic, String reason) {
        List<String> outerScope = new ArrayList<>();
        if (scope.size() > 1) {
            for (SchemaPlan scoped : scope.values()) outerScope.add(scoped.schemaUri().toString());
        }
        return new SchemaCheck.RuntimeSubtree(uri, diagnostic, outerScope, reason);
    }

    private SchemaCheck pruneObjectBranches(SchemaValue value, SchemaCheck siblings, SchemaCheck choice) {
        // Keep throwing diagnostics, custom regex evaluation and typed
        // projections on their original paths.
        return guardedCoverage && value.shape == SchemaValue.Shape.DYNAMIC && value.externalAdapter == null
                ? ObjectBranchPruning.prune(siblings, choice) : choice;
    }

    private SchemaCheck compileReference(SchemaPlan target, SchemaValue value,
                                         String sourceUri, String keyword, int depth) {
        if (target == null) {
            unsupported("unresolved " + keyword + " at " + keywordUri(sourceUri, keyword));
            return null;
        }
        String targetUri = target.schemaUri().toString();
        String referenceKey = targetUri + "\\u0000"
                + (value.type == null ? "Object" : value.type.toString())
                + "\\u0000" + value.shape
                + (dynamicScopeEnabled ? "\\u0000" + scopeKey() : "")
                + (input ? "" : "\\u0000" + projectionScopeKey());
        SchemaCheck.ReferenceCheck reference = boundReferences.get(referenceKey);
        if (reference != null) {
            if (reference.binding) reference.recursive = true;
            return reference;
        }
        // Only share representation-neutral boolean predicates. Diagnostic
        // methods keep reference-site paths; typed projections keep their
        // caller-specific representation and nullability specialization.
        boolean reusable = reuseReferences && value.shape == SchemaValue.Shape.DYNAMIC
                && value.externalAdapter == null && value.nullable
                && (value.type == null || context.types.isObject(value.type));
        // Active recursive and completed predicates share the same scope key.
        // An identical schema reached through different enclosing constraints
        // is a different projection specialization.
        String completedKey = referenceKey;
        if (reusable) {
            SchemaCheck completed = completedReferences.get(completedKey);
            if (completed != null) {
                if (!completed.hasFallback()) {
                    if (!completed.sharedReference && structuralReference(completed)) completed.sharedReference = true;
                    return completed;
                }
                completedReferences.remove(completedKey);
            }
        }
        if (!input && activeReferences >= MAX_SPECIALIZED_REFERENCES) {
            unsupported("recursive projection specialization exceeds " + MAX_SPECIALIZED_REFERENCES + " active references");
            return null;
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
            reference.target = compileValue(target, value, depth + 1);
        } finally {
            activeReferences--;
            reference.binding = false;
            // Active recursion and completed boolean targets have separate lifetimes.
            boundReferences.remove(referenceKey);
        }
        if (projectionUnsupported || reference.target == null || reference.target.hasFallback()) return null;
        SchemaCheck result = reference.recursive ? reference : reference.target;
        if (reusable) completedReferences.put(completedKey, result);
        return result;
    }

    /** Keep small scalar and constant checks inline even when referenced repeatedly. */
    private static boolean structuralReference(SchemaCheck check) {
        switch (check.kind) {
            case SHAPE_GUARD:
                SchemaCheck child = ((SchemaCheck.ShapeGuard) check).child;
                return child.kind == SchemaCheck.Kind.OBJECT || child.kind == SchemaCheck.Kind.ARRAY;
            case ALL:
                for (SchemaCheck part : ((SchemaCheck.AllCheck) check).checks)
                    if (structuralReference(part)) return true;
                return false;
            case ALL_OF:
            case ANY_OF:
            case NOT:
                for (SchemaCheck branch : ((SchemaCheck.ApplicatorCheck) check).branches)
                    if (structuralReference(branch)) return true;
                return false;
            case GENERIC_ONE_OF:
                for (SchemaCheck branch : ((SchemaCheck.GenericOneOfCheck) check).branches)
                    if (structuralReference(branch)) return true;
                return false;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck condition = (SchemaCheck.ConditionalCheck) check;
                return structuralReference(condition.condition)
                        || condition.thenCheck != null && structuralReference(condition.thenCheck)
                        || condition.elseCheck != null && structuralReference(condition.elseCheck);
            default:
                return false;
        }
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
    private SchemaCheck compileKeywords(SchemaPlan semanticPlan,
                                        StaticCoverage coverage, SchemaValue value, String uri, int depth) {
        boolean array = false;
        boolean object = false;
        boolean unique = false;
        for (Evaluator evaluator : semanticPlan.evaluators()) {
            if (evaluator instanceof Evaluator.ArrayEvaluator) {
                array = true;
                unique = ((Evaluator.ArrayEvaluator) evaluator).uniqueItems();
            } else if (evaluator instanceof Evaluator.ItemsEvaluator || evaluator instanceof Evaluator.ContainsEvaluator) {
                array = true;
            } else if (evaluator instanceof Evaluator.ObjectEvaluator
                    || evaluator instanceof Evaluator.PropertiesEvaluator
                    || evaluator instanceof Evaluator.RequiredEvaluator
                    || evaluator instanceof Evaluator.DependenciesEvaluator
                    || evaluator instanceof Evaluator.DependentSchemasEvaluator
                    || evaluator instanceof Evaluator.PropertyNamesEvaluator) {
                object = true;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator u = (Evaluator.UnevaluatedEvaluator) evaluator;
                array |= u.unevaluatedItemsPlan() != null;
                object |= u.unevaluatedPropertiesPlan() != null;
            }
        }

        List<SchemaCheck> checks = scalars.compile(semanticPlan, value);
        if (checks == null) return null;
        if (checks.isEmpty() && !array && !object) {
            return new SchemaCheck.Pass();
        }

        if (checks.size() == 1 && checks.get(0).kind == SchemaCheck.Kind.REJECT) {
            return checks.get(0);
        }
        if (array) {
            if (value.externalAdapter != null && unique) {
                unsupported("uniqueItems on a local ExternalNode at " + keywordUri(uri, "uniqueItems")
                        + " requires runtime JSON equality");
                return null;
            }
            SchemaValue arrayValue = value.externalAdapter != null || value.isArrayLike()
                    ? value : SchemaValue.dynamic();
            SchemaCheck check = arrays.compile(semanticPlan, coverage, arrayValue, depth);
            if (check == null) {
                unsupported("array assertions at " + uri + " cannot be compiled for the selected Java projection");
                return null;
            }
            if (check.kind != SchemaCheck.Kind.PASS)
                checks.add(new SchemaCheck.ShapeGuard("ARRAY", arrayValue, check));
        }
        if (object && value.externalAdapter != null) {
            SchemaCheck check = objects.compileNested(value.type, semanticPlan, coverage, depth);
            if (check == null) {
                unsupported("object assertions at " + uri + " cannot be compiled for the selected external projection");
                return null;
            }
            if (check.kind != SchemaCheck.Kind.PASS)
                checks.add(new SchemaCheck.ShapeGuard("OBJECT", value, check));
        } else if (object) {
            // Analyze the entire object-keyword scope with a representation-
            // neutral value first. A final POJO's missing or constant property
            // must not hide a schema feature that the compiler cannot handle.
            SchemaCheck semantic = objects.compileNested(null, semanticPlan, coverage, depth);
            if (semantic == null) {
                unsupported("object assertions at " + uri + " cannot be fully compiled");
                return null;
            }
            SchemaCheck check = semantic;
            if (value.type != null && value.shape == SchemaValue.Shape.OBJECT) {
                // Only after schema coverage succeeds may we select faster
                // static POJO access. If it is unsafe, retain Nodes traversal.
                int previousExternalFallbacks = externalFallbacks;
                SchemaCheck optimized = objects.compileNested(value.type, semanticPlan, coverage, depth);
                if (externalFallbacks != previousExternalFallbacks) return null;
                // A localized fallback is still a compiled semantic check.
                // Keep it when selecting direct POJO getters; never erase
                // unsupported child constraints because of representation.
                if (optimized != null && optimized.hasFallback() == semantic.hasFallback()) {
                    check = optimized;
                }
            }
            if (check.kind != SchemaCheck.Kind.PASS)
                checks.add(new SchemaCheck.ShapeGuard("OBJECT", value, check));
        }
        if (checks.isEmpty()) return new SchemaCheck.Pass();
        return checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    /** Literal true branches have no evaluated locations or assertions. */
    private static boolean isTrivialTrueAllOf(SchemaPlan[] all) {
        if (all == null || all.length == 0) return false;
        for (SchemaPlan branch : all) {
            if (!(branch.schema() instanceof BooleanSchema)
                    || !((BooleanSchema) branch.schema()).booleanValue()) return false;
        }
        return true;
    }

    private SchemaCheck compileConditional(Evaluator.IfThenElseEvaluator conditional,
                                           SchemaValue value, int depth) {
        SchemaCheck condition = compileValue(conditional.ifPlan(), value, depth + 1);
        if (condition == null || condition.hasFallback()) return null;
        if (condition.kind == SchemaCheck.Kind.PASS || condition.kind == SchemaCheck.Kind.REJECT) {
            SchemaPlan selected = condition.kind == SchemaCheck.Kind.PASS
                    ? conditional.thenPlan() : conditional.elsePlan();
            return selected == null ? new SchemaCheck.Pass() : compileValue(selected, value, depth + 1);
        }
        SchemaCheck thenCheck = null;
        SchemaCheck elseCheck = null;
        if (conditional.thenPlan() != null) {
            thenCheck = compileValue(conditional.thenPlan(), value, depth + 1);
            if (thenCheck == null || thenCheck.hasFallback()) return null;
        }
        if (conditional.elsePlan() != null) {
            elseCheck = compileValue(conditional.elsePlan(), value, depth + 1);
            if (elseCheck == null || elseCheck.hasFallback()) return null;
        }
        return new SchemaCheck.ConditionalCheck(condition, thenCheck, elseCheck);
    }

    private SchemaCheck compileBranches(SchemaPlan[] plans, SchemaCheck.Kind kind,
                                        SchemaValue value, String uri, int depth) {
        if (plans.length == 0) {
            String keyword = kind == SchemaCheck.Kind.ALL_OF ? "allOf" : "anyOf";
            unsupported("empty " + keyword + " at " + keywordUri(uri, keyword));
            return null;
        }
        List<SchemaCheck> branches = new ArrayList<>(plans.length);
        for (SchemaPlan plan : plans) {
            SchemaCheck child = compileValue(plan, value, depth + 1);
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

}

