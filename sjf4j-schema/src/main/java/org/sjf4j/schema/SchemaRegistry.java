package org.sjf4j.schema;

import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;

import java.net.URI;
import java.util.IdentityHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry for schema resources and compiled plans indexed by absolute URI.
 * <p>
 * Raw schema resource entries are kept so referenced root schemas can be
 * compiled lazily and independent of load order. {@link SchemaPlan} entries are
 * cached by absolute resource URI after compilation. Explicit JSON Pointer
 * misses may plan an unindexed schema node in a private planning context;
 * published plan graphs are unchanged and reused by subsequent operations.
 * Concurrent compilation against a fixed catalog is supported; callers must
 * not mutate indexed schema models or concurrently change resource definitions.
 * Multi-resource registration is not a transaction.
 * The planner resolves locally indexed resources first, then uses an optional
 * per-resolution {@link SchemaLoader} for missing documents before falling back
 * to global plans. The registry never retains a loader or performs resource I/O.
 */
public class SchemaRegistry {

    private final Map<String, SchemaPlan> byIdPlans;
    private final Map<String, SchemaResource> byIdResources;
    private final SchemaDialect defaultDialect;
    private final PlanningOptions planningOptions;


    /** Creates a registry defaulting to draft 2020-12. */
    public SchemaRegistry() {
        this(SchemaDialect.DRAFT_2020_12);
    }

    /**
     * Creates a registry with the supplied default dialect. Global schemas remain visible as fallback resources.
     */
    public SchemaRegistry(SchemaDialect defaultDialect) {
        this(defaultDialect, PlanningOptions.DEFAULT);
    }

    /** Creates a registry with immutable planning options and default dialect. */
    public SchemaRegistry(PlanningOptions planningOptions) {
        this(SchemaDialect.DRAFT_2020_12, planningOptions);
    }

    /** Creates a registry with a fixed compilation environment. */
    public SchemaRegistry(SchemaDialect defaultDialect, PlanningOptions planningOptions) {
        this.byIdPlans = new ConcurrentHashMap<>();
        this.byIdResources = new ConcurrentHashMap<>();
        this.defaultDialect = Asserts.notNull(defaultDialect, "defaultDialect");
        this.planningOptions = Asserts.notNull(planningOptions, "planningOptions");
    }

    public PlanningOptions getPlanningOptions() {
        return planningOptions;
    }


    /** Returns the dialect used when a schema does not declare a known {@code $schema}. */
    public SchemaDialect getDefaultDialect() {
        return defaultDialect;
    }

    /**
     * Indexes a root schema by its declared canonical URI or retrieval URI.
     * <p>
     * Resource metadata is independent of the schema model. Boolean schemas
     * with an explicit retrieval URI are indexed as ready-to-use plans.
     */
    public void index(JsonSchema schema) {
        index(null, schema);
    }

    /**
     * Indexes a root schema with an explicit retrieval URI.
     * <p>
     * The registry stores schema models only for root resources. This supports
     * delayed compilation and order-independent loading of referenced schemas.
     * The retrieval URI determines the base for a relative root {@code $id}.
     * Boolean resources are stored directly as plans when a retrieval URI is supplied.
     *
     * @throws SchemaException if no URI is available, the URI is not absolute,
     *                         or it conflicts with another resource
     */
    public void index(URI retrievalUri, JsonSchema schema) {
        _index(new SchemaResource(retrievalUri, schema), false);
    }

    /**
     * Indexes a root schema with an explicit retrieval URI unless its canonical
     * URI or retrieval URI is already present in this registry.
     * <p>
     * Unlike {@link #index(URI, JsonSchema)}, duplicate target mappings are a
     * no-op instead of a conflict. The check is local to this registry; global
     * schemas remain fallback-only and do not block local indexing.
     * Boolean resources with a retrieval URI are indexed as plans.
     */
    public void indexIfAbsent(URI retrievalUri, JsonSchema schema) {
        _index(new SchemaResource(retrievalUri, schema), true);
    }

    /** Indexes a resource and returns its canonical URI, if any. */
    private URI _index(SchemaResource resource, boolean ifAbsent) {
        URI retrievalUri = resource.retrievalUri;
        if (resource.schema instanceof BooleanSchema) {
            _indexBoolean(retrievalUri, (BooleanSchema) resource.schema, ifAbsent);
            return retrievalUri;
        }
        URI canonicalUri = resource.canonicalUri;
        if (canonicalUri == null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_URI,
                    "missing root schema uri: specify $id or a retrieval URI",
                    PathSegment.Root.INSTANCE, null));
        }
        if (ifAbsent && (_containsLocalResource(canonicalUri)
                || (retrievalUri != null && _containsLocalResource(retrievalUri)))) {
            return canonicalUri;
        }
        resource = _putResource(canonicalUri, resource);
        if (retrievalUri != null && !SchemaUtil.normalizeUriKey(retrievalUri)
                .equals(SchemaUtil.normalizeUriKey(canonicalUri))) {
            _putResource(retrievalUri, resource);
        }
        return canonicalUri;
    }

    /**
     * Returns the compiled root plan for a schema, indexing it first if needed.
     * A boolean schema produces an independent plan without an indexed URI.
     */
    public SchemaPlan register(JsonSchema schema) {
        return register(null, schema);
    }

    /**
     * Indexes a root schema if needed and returns its compiled root plan.
     * A missing or relative root URI without a retrieval base is rejected.
     */
    public SchemaPlan register(URI retrievalUri, JsonSchema schema) {
        SchemaResource resource = new SchemaResource(retrievalUri, schema);
        URI canonicalUri = _index(resource, false);
        if (canonicalUri == null) {
            // A boolean document without a URI is not registered.
            return SchemaPlan.of(null, PathSegment.Root.INSTANCE, (BooleanSchema) resource.schema);
        }
        // Resolve the retrieval alias when present so it is also cached, even
        // if the canonical resource was previously planned. Register a root,
        // not the fragment of a legacy $id.
        URI alias = resource.retrievalUri;
        return resolve((alias == null ? canonicalUri : alias).toString(), null);
    }

    /** Indexes an explicitly located boolean resource for direct and $ref resolution. */
    private void _indexBoolean(URI retrievalUri, BooleanSchema schema, boolean ifAbsent) {
        // An inline boolean schema with no retrieval URI remains an independent plan.
        if (retrievalUri == null) return;
        SchemaUtil.checkResourceUri(retrievalUri);
        String id = SchemaUtil.normalizeUriKey(retrievalUri);
        if (ifAbsent && _containsLocalResource(retrievalUri)) return;
        if (byIdResources.containsKey(id)) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_CONFLICT,
                    "duplicate schema uri '" + id + "'", PathSegment.Root.INSTANCE, retrievalUri));
        }
        SchemaPlan plan = SchemaPlan.of(retrievalUri, PathSegment.Root.INSTANCE, schema);
        SchemaPlan existing = byIdPlans.putIfAbsent(id, plan);
        if (existing != null && (!existing.booleanSchema || existing.booleanValue != schema.booleanValue())) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_CONFLICT,
                    "duplicate schema uri '" + id + "'", PathSegment.Root.INSTANCE, retrievalUri));
        }
    }

    /**
     * Publishes complete graphs without overwriting an existing resource.
     * Independent compilations may race; publication is atomic per key, not a batch transaction.
     */
    void registerPlans(Map<String, SchemaPlan> plans) {
        for (Map.Entry<String, SchemaPlan> entry : plans.entrySet()) {
            _checkPlanConflict(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<String, SchemaPlan> entry : plans.entrySet()) {
            String id = entry.getKey();
            SchemaPlan plan = entry.getValue();
            SchemaPlan old = byIdPlans.putIfAbsent(id, plan);
            if (old != null && old != plan) {
                _checkPlanConflict(id, plan);
            }
        }
    }

    private void _checkPlanConflict(String id, SchemaPlan plan) {
        SchemaResource model = byIdResources.get(id);
        SchemaPlan old = byIdPlans.get(id);
        if (model != null && !model.sameResource(plan.resource)) {
            throw _planConflict(id);
        }
        if (old == null || old == plan) return;
        if (old.booleanSchema != plan.booleanSchema
                || (old.booleanSchema ? old.booleanValue != plan.booleanValue
                : !old.resource.sameResource(plan.resource))) {
            throw _planConflict(id);
        }
    }

    private SchemaException _planConflict(String id) {
        return new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_CONFLICT,
                "duplicate schema uri '" + id + "'", PathSegment.Root.INSTANCE, URI.create(id)));
    }

    private SchemaResource _putResource(URI uri, SchemaResource resource) {
        SchemaUtil.checkResourceUri(uri);
        String id = SchemaUtil.normalizeUriKey(uri);
        SchemaPlan indexed = byIdPlans.get(id);
        if (indexed != null && (indexed.booleanSchema || !resource.sameResource(indexed.resource))) {
            throw _planConflict(id);
        }
        SchemaResource old = byIdResources.putIfAbsent(id, resource);
        if (old != null && !old.sameResource(resource)) {
            throw _planConflict(id);
        }
        return old == null ? resource : old;
    }

    private boolean _containsLocalResource(URI uri) {
        String id = SchemaUtil.normalizeUriKey(uri);
        return byIdResources.containsKey(id) || byIdPlans.containsKey(id);
    }

    /**
     * Indexes missing resources from another registry, retaining all aliases
     * of an object resource as a group. Referenced object plans must be
     * recompiled in this registry so existing bindings cannot leak across
     * different resource contexts. Boolean plans are reference-independent.
     * Nested resource IDs become visible once their owning document is planned
     * and registered in this registry.
     *
     * <p>This is the registry-to-registry counterpart of
     * {@link #indexIfAbsent(URI, JsonSchema)}. Neither method overwrites a
     * locally registered resource.
     */
    void indexRegistry(SchemaRegistry source) {
        if (source == null || source == this) return;
        IdentityHashMap<SchemaResource, Set<String>> groups = new IdentityHashMap<>();
        for (Map.Entry<String, SchemaResource> entry : source.byIdResources.entrySet()) {
            Set<String> aliases = groups.computeIfAbsent(entry.getValue(),
                    k -> new HashSet<>());
            aliases.add(entry.getKey());
        }
        for (Map.Entry<SchemaResource, Set<String>> group : groups.entrySet()) {
            boolean conflicting = false;
            for (String key : group.getValue()) {
                if (byIdResources.containsKey(key) || byIdPlans.containsKey(key)) {
                    conflicting = true;
                    break;
                }
            }
            if (conflicting) continue;
            for (String key : group.getValue()) {
                byIdResources.putIfAbsent(key, group.getKey());
            }
        }
        for (Map.Entry<String, SchemaPlan> entry : source.byIdPlans.entrySet()) {
            if (entry.getValue().booleanSchema
                    && !byIdResources.containsKey(entry.getKey())) {
                byIdPlans.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * Resolves schema by absolute URI (canonical or alias).
     * <p>
     * The URI fragment, when present, is resolved within the compiled target
     * resource rather than as a separate registry key. Missing resources return
     * {@code null}; a missing fragment in a known resource throws
     * {@link SchemaException}.
     */
    public SchemaPlan resolve(URI uri) {
        Asserts.notNull(uri, "uri");
        return _resolve(SchemaUtil.normalizeUriKey(uri), uri.getFragment());
    }

    /**
     * Resolves a schema, loading missing document URIs through a caller-supplied
     * loader during this planning operation only. The loader may return null
     * for unavailable resources; successful loads are indexed locally before
     * reference binding. Already indexed resources take precedence.
     */
    public SchemaPlan resolve(URI uri, SchemaLoader loader) {
        Asserts.notNull(uri, "uri");
        Asserts.notNull(loader, "loader");
        String id = SchemaUtil.normalizeUriKey(uri);
        SchemaPlan root = byIdPlans.get(id);
        String fragment = uri.getFragment();
        if (root != null) {
            SchemaPlan plan = root.findFragment(fragment);
            if (plan != null) return plan;
        }
        return SchemaPlanner.resolve(this, id, fragment, loader);
    }

    /**
     * Resolves a resource by normalized absolute URI plus optional fragment.
     * <p>
     * If no compiled plan exists yet but a root schema model is indexed for the
     * same resource URI, compilation is triggered lazily at this point.
     * Missing resources return {@code null}; unresolved fragments throw
     * {@link SchemaException}.
     */
    public SchemaPlan resolve(String id, String fragment) {
        Asserts.notNull(id, "id");
        return _resolve(SchemaUtil.normalizeUriKey(id), fragment);
    }

    private SchemaPlan _resolve(String id, String fragment) {
        SchemaPlan root = byIdPlans.get(id);
        if (root != null) {
            SchemaPlan plan = root.findFragment(fragment);
            if (plan != null) return plan;
        }
        return SchemaPlanner.resolve(this, id, fragment);
    }

    /**
     * Resolves a Draft 2020-12 dynamic reference for a known evaluation scope.
     * The reference URI must already be absolute; scope entries are ordered
     * from the outermost schema evaluation to the innermost. An empty scope
     * resolves to the initial (static) target. This method is also useful to
     * annotation processors which specialize schema references ahead of time.
     *
     * @return the resolved plan, or null if its resource is not registered
     * @throws SchemaException if the resource exists but its fragment is missing
     */
    public SchemaPlan resolveDynamicRef(URI refUri, List<SchemaPlan> scope) {
        Asserts.notNull(refUri, "refUri");
        Asserts.notNull(scope, "scope");
        SchemaPlan initial = resolve(refUri);
        if (initial == null) return null;
        String fragment = refUri.getFragment();
        String dynamicAnchor = fragment != null && !fragment.startsWith("/")
                && fragment.equals(initial.dynamicAnchor) ? fragment : null;
        return SchemaPlan.findDynamicTarget(initial, dynamicAnchor, scope.iterator());
    }

    /**
     * Snapshot of published plans, their subschemas and bound reference targets.
     * For code generation and inspection only; never starts planning.
     */
    public List<SchemaPlan> resolvedPlans() {
        return resolvedPlans(null);
    }

    /**
     * Also includes an explicitly selected plan, which may be an unindexed
     * pointer target. Deduplicates graphs and plans by identity.
     */
    public List<SchemaPlan> resolvedPlans(SchemaPlan selected) {
        Set<SchemaPlan> seen = Collections.newSetFromMap(new IdentityHashMap<SchemaPlan, Boolean>());
        Set<Map<String, SchemaPlan>> maps = Collections.newSetFromMap(new IdentityHashMap<>());
        List<SchemaPlan> plans = new ArrayList<>();
        for (SchemaPlan root : byIdPlans.values()) {
            if (seen.add(root)) plans.add(root);
        }
        if (selected != null && seen.add(selected)) plans.add(selected);
        for (int i = 0; i < plans.size(); i++) {
            SchemaPlan plan = plans.get(i);
            if (plan.byPathPlans != null && maps.add(plan.byPathPlans)) {
                for (SchemaPlan child : plan.byPathPlans.values()) {
                    if (seen.add(child)) plans.add(child);
                }
            }
            for (Evaluator evaluator : plan.evaluators) {
                SchemaPlan target = null;
                if (evaluator instanceof Evaluator.RefEvaluator) {
                    target = ((Evaluator.RefEvaluator) evaluator).plan;
                } else if (evaluator instanceof Evaluator.DynamicRefEvaluator) {
                    target = ((Evaluator.DynamicRefEvaluator) evaluator).initialPlan;
                }
                if (target != null && seen.add(target)) plans.add(target);
            }
        }
        return plans;
    }

    /** Resolves a cached resource without compiling an indexed root. */
    SchemaPlan findBuiltPlan(URI uri) {
        Asserts.notNull(uri, "uri");
        SchemaPlan root = byIdPlans.get(SchemaUtil.normalizeUriKey(uri));
        return root == null ? null : root.findFragment(uri.getFragment());
    }

    /** Looks up a normalized resource key locally, without compiling anything. */
    SchemaPlan findPlan(String id) {
        return byIdPlans.get(id);
    }

    /** Finds an indexed local root resource without compiling anything. */
    SchemaResource findResource(String id) {
        return byIdResources.get(id);
    }

}
