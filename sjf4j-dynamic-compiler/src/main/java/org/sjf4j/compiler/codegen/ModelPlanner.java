package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaNullability;
import org.sjf4j.schema.SchemaPlan;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Infers a conservative Java representation from the bound schema graph.
 * Schema evaluation remains the responsibility of the existing validators.
 *
 * <p>Pure static references reuse their resolved target's model. Named
 * object plans are allocated before their member edges are expanded, so
 * recursive references do not duplicate types. Same-instance composition
 * contributes to representation hints without replacing schema assertions.</p>
 */
final class ModelPlanner {
    private final Map<Key, ModelPlan> plans = new HashMap<>();
    private final Set<Key> active = new HashSet<>();
    private final Deque<Runnable> pendingObjects = new ArrayDeque<>();

    private ModelPlanner() {}

    static ModelPlan plan(SchemaPlan schema) {
        ModelPlanner planner = new ModelPlanner();
        Objects.requireNonNull(schema, "schema");
        ModelPlan root = planner.resolve(new Key(ModelScope.of(schema), SchemaNullability.Scope.of(schema)));
        while (!planner.pendingObjects.isEmpty()) planner.pendingObjects.removeFirst().run();
        return root;
    }

    private ModelPlan resolve(Key key) {
        if (key.model == ModelScope.UNKNOWN) return ModelPlan.ANY;
        ModelPlan cached = plans.get(key);
        if (cached != null) return cached;

        // Only anonymous container recursion can reach an unfinished shape.
        // Java cannot spell an infinitely nested generic container; use a raw
        // JSON representation at that edge instead.
        if (!active.add(key)) return ModelPlan.ANY;
        try {
            ModelPlan plan = shape(key);
            plans.put(key, plan);
            return plan;
        } finally {
            active.remove(key);
        }
    }

    static SchemaPlan staticTarget(SchemaPlan schema) {
        Set<SchemaPlan> seen = null;
        while (schema != null) {
            Evaluator[] evaluators = schema.evaluators();
            if (evaluators.length != 1 || !(evaluators[0] instanceof Evaluator.RefEvaluator)) return schema;
            if (seen == null) seen = Collections.newSetFromMap(new IdentityHashMap<>());
            if (!seen.add(schema)) return null;
            schema = ((Evaluator.RefEvaluator) evaluators[0]).target();
        }
        return null;
    }

    private ModelPlan shape(Key key) {
        int types = key.model.types();
        boolean nullable = (types & ModelShape.NULL) != 0;
        switch (types & ~ModelShape.NULL) {
            case ModelShape.OBJECT: return object(key, nullable);
            case ModelShape.ARRAY: return array(key, nullable);
            default: return scalar(types);
        }
    }

    private static ModelPlan scalar(int types) {
        boolean nullable = (types & ModelShape.NULL) != 0;
        switch (types & ~ModelShape.NULL) {
            case ModelShape.STRING: return nullable ? ModelPlan.NULLABLE_STRING : ModelPlan.STRING;
            case ModelShape.BOOLEAN: return nullable ? ModelPlan.NULLABLE_BOOLEAN : ModelPlan.BOOLEAN;
            // Preserve integer-valued decimals and exact JSON numbers.
            case ModelShape.NUMBER: return nullable ? ModelPlan.NULLABLE_NUMBER : ModelPlan.NUMBER;
            default: return ModelPlan.ANY;
        }
    }

    private ModelPlan array(Key key, boolean nullable) {
        ModelShape shape = ModelShape.inspect(key.model);
        if (shape.rawValue) return ModelPlan.list(ModelPlan.ANY, nullable);
        ModelScope item = key.model.item();
        if (shape.rawItems) return ModelPlan.list(scalar(item.types()), nullable);
        SchemaNullability.Scope projection = key.projection.itemsFrom(0);
        if (projection.isUnknown()) return ModelPlan.list(scalar(item.types()), nullable);
        return ModelPlan.list(resolve(new Key(item, projection)), nullable);
    }

    private ModelPlan object(Key key, boolean nullable) {
        ModelShape shape = ModelShape.inspect(key.model);
        if (shape.rawValue || key.projection.isUnknown())
            return ModelPlan.object(true, nullable, new LinkedHashMap<>());

        ModelPlan dictionary = dictionary(key, nullable);
        if (dictionary != null) return dictionary;

        ModelExtensions extensions = ModelExtensions.inspect(key.model);
        if (extensions != null && extensions.value != null) {
            SchemaNullability.Scope projection = key.projection.dynamicMember(extensions.owner, extensions.value, false);
            boolean homogeneous = !projection.isUnknown();
            for (String name : extensions.named.keySet())
                homogeneous &= projection.equals(key.projection.member(name));
            if (homogeneous) {
                ModelPlan member = resolve(new Key(ModelScope.of(extensions.value), projection));
                if (member.kind != ModelPlan.Kind.ANY)
                    return ModelPlan.map(member, nullable, extensions.prefixes);
            }
            extensions = null;
        }
        boolean closed = shape.closed || extensions != null;
        boolean skipUnobserved = !closed && shape.canSkipUnobserved();
        boolean dynamic = !closed && !skipUnobserved;
        Set<String> selected = new LinkedHashSet<>();
        Set<String> named = new LinkedHashSet<>();
        Set<String> forbidden = new LinkedHashSet<>();
        SchemaNullability.Projection projection = key.projection.projection();
        for (Evaluator.PropertiesEvaluator object : shape.properties) {
            for (String name : object.properties().keySet()) {
                named.add(name);
                if (skipUnobserved && key.model.member(name).types() == 0) {
                    // No valid document can contain this member; replay if it is read.
                    forbidden.add(name);
                    continue;
                }
                if (name.isEmpty() || !projection.test(name)) {
                    // Missing and nullable members retain the existing node contract.
                    dynamic = true;
                } else {
                    selected.add(name);
                }
            }
        }

        Map<String, ModelPlan> declared = new LinkedHashMap<>();
        Map<String, Key> structured = new LinkedHashMap<>();
        for (String name : selected) {
            ModelScope member = key.model.member(name);
            int types = member.types() & ~ModelShape.NULL;
            if ((types == ModelShape.OBJECT || types == ModelShape.ARRAY) && shape.canProjectMember(name)) {
                SchemaNullability.Scope childProjection = key.projection.member(name);
                if (!childProjection.isUnknown()) {
                    // Preserve declaration order while deferring recursive edges.
                    declared.put(name, null);
                    structured.put(name, new Key(member, childProjection));
                    continue;
                }
            }
            ModelPlan field = scalar(types);
            if (field == ModelPlan.ANY) {
                // Genuinely heterogeneous or independently observed structured members stay dynamic.
                dynamic = true;
            } else {
                declared.put(name, field);
            }
        }
        Set<String> retained = new LinkedHashSet<>();
        if (skipUnobserved) {
            retained.addAll(shape.observedNames);
            retained.removeAll(declared.keySet());
            retained.removeAll(forbidden);
            dynamic |= !retained.isEmpty();
            if (declared.isEmpty()) {
                // No useful declared representation to promote or accelerate.
                skipUnobserved = false;
                dynamic = true;
                retained.clear();
                forbidden.clear();
            }
        }
        Set<String> replay = Collections.emptySet();
        if (dynamic && shape.closed && declared.size() > 1) {
            named.removeAll(declared.keySet());
            // A single optional, unconstrained name is a narrow escape from an
            // otherwise useful POJO. Do not speculate about explicit unions or
            // nullable typed members, or make a normally required value replay.
            if (named.size() == 1) {
                String name = named.iterator().next();
                if (!name.isEmpty() && shape.canGuardUnprojected(name)
                        && key.model.member(name).isUnconstrained()) {
                    replay = Collections.singleton(name);
                    dynamic = false;
                }
            }
        }
        ModelPlan model = ModelPlan.object(dynamic, nullable, declared, skipUnobserved, retained, forbidden, replay,
                extensions == null ? Collections.emptySet() : extensions.prefixes);
        // All equivalent recursive scopes reuse the model allocated above.
        if (!structured.isEmpty()) pendingObjects.addLast(() ->
                structured.forEach((name, member) -> declared.put(name, resolve(member))));
        return model;
    }

    /**
     * A homogeneous dictionary retains every physical key. A single closed
     * pattern is also homogeneous on all valid inputs. Do not infer a value
     * type from a pattern that leaves arbitrary unmatched keys admissible.
     */
    private ModelPlan dictionary(Key key, boolean nullable) {
        Set<Evaluator.PropertiesEvaluator> owners = new LinkedHashSet<>();
        if (!dictionaryOwners(key.model, owners, Collections.newSetFromMap(new IdentityHashMap<>()))
                || owners.size() != 1) return null;
        Evaluator.PropertiesEvaluator owner = owners.iterator().next();
        SchemaPlan additionalPlan = owner.additionalPropertiesPlan();
        boolean additional = additionalPlan != null && !(additionalPlan.schema() instanceof BooleanSchema);
        // A finite object with only explicit members still prefers a POJO.
        // A dictionary requires a typed additional or pattern value source.
        if (!additional && (owner.patternProperties().isEmpty() || additionalPlan == null
                || !(additionalPlan.schema() instanceof BooleanSchema)
                || ((BooleanSchema) additionalPlan.schema()).booleanValue())) return null;
        SchemaPlan value = additional ? additionalPlan : owner.patternProperties().values().iterator().next();
        SchemaPlan target = staticTarget(value);
        if (target == null || target.schema() instanceof BooleanSchema) return null;
        // Every admissible key must have the same bound value plan. A named
        // key or overlapping pattern is safe only if it adds no different
        // representation constraints. Preserve unknown/open values as JOJO.
        for (SchemaPlan named : owner.properties().values())
            if (staticTarget(named) != target) return null;
        for (SchemaPlan pattern : owner.patternProperties().values())
            if (staticTarget(pattern) != target) return null;
        SchemaNullability.Scope projection = key.projection.dynamicMember(owner, value, additional);
        if (projection.isUnknown()) return null;
        for (String name : owner.properties().keySet())
            if (!projection.equals(key.projection.member(name))) return null;
        for (SchemaPlan pattern : owner.patternProperties().values())
            if (!projection.equals(key.projection.dynamicMember(owner, pattern, false))) return null;
        ModelPlan member = resolve(new Key(ModelScope.of(value), projection));
        return member.kind == ModelPlan.Kind.ANY ? null : ModelPlan.map(member, nullable);
    }

    /** A conjunction may add name/cardinality assertions to a dictionary
     * without changing the representation of its values. */
    private static boolean dictionaryOwners(ModelScope scope, Set<Evaluator.PropertiesEvaluator> owners,
                                            Set<SchemaPlan> active) {
        switch (scope.op) {
            case ALL:
                for (ModelScope child : scope.children)
                    if (!dictionaryOwners(child, owners, active)) return false;
                return true;
            case ANY: return true;
            case PLAN:
                SchemaPlan plan = scope.plan;
                if (!active.add(plan)) return false;
                try {
                    for (Evaluator evaluator : plan.evaluators()) {
                        if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                            owners.add((Evaluator.PropertiesEvaluator) evaluator);
                        } else if (evaluator instanceof Evaluator.RefEvaluator) {
                            if (!dictionaryOwners(ModelScope.of(((Evaluator.RefEvaluator) evaluator).target()),
                                    owners, active)) return false;
                        } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                            for (SchemaPlan child : ((Evaluator.AllOfEvaluator) evaluator).plans())
                                if (!dictionaryOwners(ModelScope.of(child), owners, active)) return false;
                        } else if (!(evaluator instanceof Evaluator.TypeEvaluator)
                                && !(evaluator instanceof Evaluator.ObjectEvaluator)
                                && !(evaluator instanceof Evaluator.RequiredEvaluator)
                                && !(evaluator instanceof Evaluator.PropertyNamesEvaluator)) return false;
                    }
                    return true;
                } finally {
                    active.remove(plan);
                }
            default: return false;
        }
    }

    /** Presence semantics are shared with Runtime and CompiledValidator, not re-inferred. */
    private static final class Key {
        final ModelScope model;
        final SchemaNullability.Scope projection;

        Key(ModelScope model, SchemaNullability.Scope projection) {
            this.model = model;
            this.projection = projection;
        }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            return model.equals(key.model) && projection.equals(key.projection);
        }

        @Override public int hashCode() {
            return 31 * model.hashCode() + projection.hashCode();
        }
    }
}
