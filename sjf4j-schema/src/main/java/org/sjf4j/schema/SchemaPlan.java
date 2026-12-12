package org.sjf4j.schema;

import org.sjf4j.JsonType;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Compiled schema resource ready for validation of OBNT representations.
 * <p>
 * Plans from the same schema resource share fragment lookup maps:
 * anchors, dynamic anchors, and JSON Pointer fragments. A nested schema with
 * its own {@code $id} compiles into a different resource and therefore gets a
 * different set of fragment maps. Fragment maps are populated during planning;
 * only recognized subschemas can be resolved, and published maps are not modified.
 * Call {@link #validate(Object)} to collect validation errors, {@link #isValid(Object)}
 * for a fail-fast boolean, or {@link #requireValid(Object)} to throw on failure.
 */
public final class SchemaPlan {

    /*
     * --------------------------------------------------------------
     * Validate
     * --------------------------------------------------------------
     */

    /**
     * Validates one instance with aggregated errors and non-strict format checks.
     * <p>
     * The framework does not write the instance graph. {@code @NodeValue}
     * instances use their configured raw encoding for leaf assertions, but
     * remain atomic value nodes: object/array keywords never traverse a raw
     * Map/List produced by the binding. Invoked getters and user extensions
     * can have side effects.
     */
    public ValidationResult validate(Object node) {
        return validate(node, false, false);
    }

    /**
     * Validates one instance against this compiled schema plan.
     * <p>
     * In fail-fast mode only the first error is retained; otherwise all
     * collected errors are available in the returned result. The framework does
     * not write the input graph, but invoked getters, value bindings, and user
     * extensions can have side effects. Null is an explicit null instance, not a
     * missing property; missing-property handling belongs to object keywords such
     * as {@code required}.
     */
    public ValidationResult validate(Object node, boolean failFast, boolean strictFormat) {
        if (booleanSchema) return _validateBoolean();

        ValidationContext ctx = new ValidationContext(failFast, strictFormat, false);
        return ctx.toResult(evaluate(node, null, ctx));
    }

    /**
     * Validates with optional annotations and resource limits.
     * An exhausted execution limit aborts validation and returns a failed
     * result. Reaching the error limit retains the collected errors and stops validation.
     */
    public ValidationResult validate(Object node, ValidationOptions options) {
        Asserts.notNull(options, "options");
        if (booleanSchema) return _validateBoolean();
        ValidationContext ctx = new ValidationContext(options, false);
        return ctx.toResult(evaluate(node, null, ctx));
    }

    private ValidationResult _validateBoolean() {
        if (booleanValue) return ValidationResult.SUCCESS;
        ValidationResult.Detail error = new ValidationResult.Detail(
                "false", "schema 'false' always fails", null,
                PathSegment.Root.INSTANCE, keywordPs, resourceUri);
        return new ValidationResult(false, Collections.singletonList(error));
    }

    /** Returns whether the instance passes validation in fail-fast mode. */
    public boolean isValid(Object node) {
        return isValid(node, false);
    }

    /** Returns whether the instance passes fail-fast validation with the selected format behavior. */
    public boolean isValid(Object node, boolean strictFormat) {
        if (booleanSchema) return booleanValue;
        return evaluate(node, null, new ValidationContext(true, strictFormat, true));
    }

    /**
     * Returns whether the instance is valid, with optional execution limits and
     * no error collection. Fail-fast behavior follows the supplied options.
     * Returns false if an execution limit is exhausted.
     */
    public boolean isValid(Object node, ValidationOptions options) {
        Asserts.notNull(options, "options");
        if (booleanSchema) return booleanValue;
        return evaluate(node, null, new ValidationContext(options, true));
    }

    /**
     * Validates in fail-fast mode and throws on the first error.
     */
    public void requireValid(Object node) {
        requireValid(node, false);
    }

    /**
     * Validates in fail-fast mode with the selected format behavior and throws on
     * the first error.
     */
    public void requireValid(Object node, boolean strictFormat) {
        ValidationResult result = validate(node, true, strictFormat);
        if (!result.isValid()) throw new ValidationException(result);
    }

    /** Validates with the supplied options and throws if validation fails or is aborted. */
    public void requireValid(Object node, ValidationOptions options) {
        ValidationResult result = validate(node, options);
        if (!result.isValid()) throw new ValidationException(result);
    }


    /*
     * --------------------------------------------------------------
     * Evaluate
     * --------------------------------------------------------------
     */

    /**
     * Evaluates a nested instance using an explicit enclosing instance path.
     * Used by compiled fallback support; the context belongs to this validation only.
     */
    boolean evaluate(Object node, PathSegment instancePs, ValidationContext ctx) {
        Asserts.notNull(ctx, "ctx");
        try {
            return evaluate(Instance.infer(node), instancePs, ctx);
        } catch (ValidationException failure) {
            if (!ctx.isAbortFailure(failure)) throw failure;
            return false;
        }
    }

    /**
     * Executes evaluator pipeline for the current instance branch.
     */
    boolean evaluate(Instance instance, PathSegment instancePs, ValidationContext ctx) {
        ctx.enterEvaluation(this, instance, instancePs);
        try {
            ctx.countEvaluation(this, instance, instancePs);
            if (ctx.isCollectAnnotations()) {
                int mark = ctx.annotationMark();
                boolean valid = false;
                try {
                    valid = _evaluateKeywords(instance, instancePs, ctx);
                    if (valid && annotations != null) {
                        for (Annotation annotation : annotations) {
                            if (annotation.stringOnly && instance.jsonType() != JsonType.STRING) {
                                continue;
                            }
                            ctx.addAnnotation(instance, instancePs, annotation.keywordPs,
                                    annotation.resourceUri, annotation.keyword, null, annotation.annotation);
                        }
                    }
                    return valid;
                } finally {
                    if (!valid) ctx.rollbackAnnotations(mark);
                }
            }
            return _evaluateKeywords(instance, instancePs, ctx);
        } finally {
            ctx.leaveEvaluation();
        }
    }

    /** Executes keyword evaluators; annotation bookkeeping is outside this loop. */
    private boolean _evaluateKeywords(Instance instance, PathSegment ps, ValidationContext ctx) {
        if (booleanSchema) {
            if (booleanValue) {
                return true;
            } else {
                ctx.addError(instance, ps, keywordPs, resourceUri, "false", "schema 'false' always fails");
                return false;
            }
        }

        if (tracksEvaluated) {
            instance.createEvaluated();
        }

        boolean result = true;
        // Only resources that declare dynamic anchors participate in runtime
        // dynamicRef rebinding. Other resources do not need to live on the
        // validation scope stack.
        boolean hasDynamicAnchors = !byDynamicAnchorPlans.isEmpty();
        if (hasDynamicAnchors) ctx.pushPlan(this);
        try {
            for (Evaluator evaluator : evaluators) {
                ctx.countEvaluation(this, instance, ps);
                boolean matched = evaluator.evaluate(instance, ps, ctx);
                if (!matched) {
                    result = false;
                    if (ctx.isFailFast() && !tracksEvaluated) {
                        return false;
                    }
                }
            }
        } finally {
            if (hasDynamicAnchors) ctx.popPlan();
        }
        return result;
    }


    /*
     * --------------------------------------------------------------
     * Planning
     * --------------------------------------------------------------
     */

    /** Finds a fragment in the completed resource without planning new schemas. */
    SchemaPlan findFragment(String fragment) {
        if (fragment == null || fragment.isEmpty()) return this;
        if (booleanSchema) return null;
        return fragment.startsWith("/") ? byPathPlans.get(fragment) : byAnchorPlans.get(fragment);
    }

    /**
     * Planned keyword groups in evaluation order. Intended for code generation:
     * a shallow array copy protects the sequence without copying evaluators.
     * Validation continues to use the original array directly.
     */
    public Evaluator[] evaluators() {
        return evaluators.clone();
    }

    /** Original parsed BooleanSchema or ObjectSchema, without conversion. */
    public JsonSchema schema() {
        return schema;
    }

    /** Effective dialect of this schema node, including inherited declarations. */
    public SchemaDialect dialect() {
        return dialect;
    }

    /** Whether the declared meta-schema is outside the recognized standard dialects. */
    public boolean hasCustomMetaSchema() { return customMetaSchema; }

    /** Whether this node explicitly declares a vocabulary. */
    public boolean declaresVocabulary() { return declaresVocabulary; }

    /** Whether the effective planned vocabulary contains the given URI. */
    public boolean hasVocabulary(String uri) {
        return vocabulary != null && vocabulary.containsKey(uri);
    }

    /** Absolute URI identifying this schema node, including its JSON Pointer. */
    public URI schemaUri() {
        if (resourceUri == null) return null;
        String path = keywordPs == null ? "" : keywordPs.rootedPointerExpr();
        if (path.isEmpty()) return resourceUri;
        try {
            if (resourceUri.isOpaque()) {
                return new URI(resourceUri.getScheme(), resourceUri.getSchemeSpecificPart(), path);
            }
            return new URI(resourceUri.getScheme(), resourceUri.getAuthority(),
                    resourceUri.getPath(), resourceUri.getQuery(), path);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("invalid schema URI: " + resourceUri + "#" + path, e);
        }
    }

    /** Immutable compile-time definition; instance location is supplied at validation time. */
    static final class Annotation {
        final String keyword;
        final Object annotation;
        final PathSegment keywordPs;
        final URI resourceUri;
        final boolean stringOnly;

        Annotation(String keyword, Object annotation, PathSegment keywordPs, URI resourceUri,
                   boolean stringOnly) {
            this.keyword = keyword;
            this.annotation = annotation;
            this.keywordPs = keywordPs;
            this.resourceUri = resourceUri;
            this.stringOnly = stringOnly;
        }
    }

    /**
     * Shared dynamic-anchor selection rule, with scope ordered outermost first.
     * The first matching resource wins, including when its target is the
     * original static target. Repeated entries for a resource are harmless.
     */
    static SchemaPlan findDynamicTarget(SchemaPlan initial, String anchor,
                                        Iterator<SchemaPlan> outerToInner) {
        if (anchor != null) {
            while (outerToInner.hasNext()) {
                SchemaPlan scoped = outerToInner.next();
                if (scoped.byDynamicAnchorPlans == null) continue;
                SchemaPlan candidate = scoped.byDynamicAnchorPlans.get(anchor);
                if (candidate != null) return candidate;
            }
        }
        return initial;
    }

    final URI resourceUri;
    final PathSegment keywordPs;
    final Evaluator[] evaluators;
    final boolean tracksEvaluated;
    final Annotation[] annotations;
    final boolean booleanSchema;
    final boolean booleanValue;

    final String dynamicAnchor;
    final Map<String, SchemaPlan> byAnchorPlans;
    final Map<String, SchemaPlan> byDynamicAnchorPlans;
    final Map<String, SchemaPlan> byPathPlans;

    final JsonSchema schema;
    final SchemaResource resource;
    final SchemaDialect dialect;
    final Map<String, Boolean> vocabulary;
    private final boolean customMetaSchema;
    private final boolean declaresVocabulary;
    SchemaPlan(URI resourceUri, PathSegment keywordPs, Evaluator[] evaluators,
               JsonSchema schema, String dynamicAnchor,
               Map<String, SchemaPlan> byAnchorPlans,
               Map<String, SchemaPlan> byDynamicAnchorPlans,
               Map<String, SchemaPlan> byPathPlans,
               SchemaDialect dialect, Map<String, Boolean> vocabulary,
               Annotation[] annotations, SchemaResource resource,
               boolean customMetaSchema, boolean declaresVocabulary) {
        this.resourceUri = resourceUri;
        this.resource = resource;
        this.annotations = annotations;
        this.keywordPs = keywordPs;
        this.evaluators = evaluators;
        this.tracksEvaluated = evaluators.length > 0
                && evaluators[evaluators.length - 1] instanceof Evaluator.UnevaluatedEvaluator;
        this.schema = Asserts.notNull(schema, "schema");
        this.booleanSchema = schema instanceof BooleanSchema;
        this.booleanValue = booleanSchema && ((BooleanSchema) schema).booleanValue();
        this.dynamicAnchor = dynamicAnchor;
        this.byAnchorPlans = byAnchorPlans;
        this.byDynamicAnchorPlans = byDynamicAnchorPlans;
        this.byPathPlans = byPathPlans;
        this.dialect = dialect;
        this.vocabulary = vocabulary;
        this.customMetaSchema = customMetaSchema;
        this.declaresVocabulary = declaresVocabulary;
    }

    static SchemaPlan of(URI resourceUri, PathSegment keywordPs, BooleanSchema schema) {
        return new SchemaPlan(resourceUri, keywordPs, new Evaluator[0], schema,
                null, null, null, null, null, null, null, null, false, false);
    }

    static SchemaPlan of(URI resourceUri, PathSegment keywordPs, List<Evaluator> evaluators, String dynamicAnchor,
                         Map<String, SchemaPlan> byAnchorPlans, Map<String, SchemaPlan> byDynamicAnchorPlans,
                         Map<String, SchemaPlan> byPathPlans,
                         ObjectSchema schema, SchemaDialect dialect, Map<String, Boolean> vocabulary,
                         Annotation[] annotations, SchemaResource resource,
                         boolean customMetaSchema, boolean declaresVocabulary) {
        return new SchemaPlan(resourceUri, keywordPs, evaluators.toArray(new Evaluator[0]), schema,
                dynamicAnchor, byAnchorPlans, byDynamicAnchorPlans, byPathPlans,
                dialect, vocabulary, annotations, resource, customMetaSchema, declaresVocabulary);
    }

}
