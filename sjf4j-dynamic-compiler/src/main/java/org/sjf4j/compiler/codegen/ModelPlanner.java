package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaNullability;
import org.sjf4j.schema.SchemaPlan;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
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
    private final Map<SchemaPlan, ModelPlan> plans = new IdentityHashMap<>();
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Deque<Runnable> pendingObjects = new ArrayDeque<>();

    private ModelPlanner() {}

    static ModelPlan plan(SchemaPlan schema) {
        ModelPlanner planner = new ModelPlanner();
        SchemaPlan target = staticTarget(Objects.requireNonNull(schema, "schema"));
        // A root null has no missing-member ambiguity. Keep this projection
        // separate from the cache: nullable nested values still use raw storage.
        ModelPlan root = target != null && ModelShape.types(target) == (ModelShape.OBJECT | ModelShape.NULL)
                ? planner.object(target, true)
                : planner.resolve(target);
        while (!planner.pendingObjects.isEmpty()) planner.pendingObjects.removeFirst().run();
        return root;
    }

    private ModelPlan resolve(SchemaPlan schema) {
        schema = staticTarget(schema);
        if (schema == null) return ModelPlan.ANY;
        ModelPlan cached = plans.get(schema);
        if (cached != null) return cached;

        // Only anonymous container recursion can reach an unfinished shape.
        // Java cannot spell an infinitely nested generic List<T>; use a raw
        // JSON representation at that edge instead.
        if (!active.add(schema)) return ModelPlan.ANY;
        try {
            ModelPlan plan = shape(schema);
            plans.put(schema, plan);
            return plan;
        } finally {
            active.remove(schema);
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

    private ModelPlan shape(SchemaPlan schema) {
        int types = ModelShape.types(schema);
        if (types == ModelShape.OBJECT) return object(schema, false);
        if (types == ModelShape.ARRAY) return array(schema);
        return scalar(types);
    }

    private static ModelPlan scalar(int types) {
        switch (types) {
            case ModelShape.STRING: return ModelPlan.STRING;
            case ModelShape.BOOLEAN: return ModelPlan.BOOLEAN;
            // Preserve integer-valued decimals and exact JSON numbers.
            case ModelShape.NUMBER: return ModelPlan.NUMBER;
            default: return ModelPlan.ANY;
        }
    }

    private ModelPlan array(SchemaPlan schema) {
        ModelShape shape = ModelShape.inspect(schema);
        SchemaPlan item = shape.soleItem();
        if (item != null) return ModelPlan.list(resolve(item));

        // Multiple homogeneous item constraints can still prove a scalar
        // representation. Overlapping structured scopes remain raw.
        if (shape.alternatives || shape.rawContainers || shape.rawItems) return ModelPlan.list(ModelPlan.ANY);
        int types = ModelShape.ANY;
        for (Evaluator.ItemsEvaluator items : shape.items) {
            if (items.prefixItemsPlans().length != 0) return ModelPlan.list(ModelPlan.ANY);
            types &= ModelShape.types(items.itemsPlan());
        }
        return ModelPlan.list(scalar(types));
    }

    private ModelPlan object(SchemaPlan schema, boolean nullable) {
        ModelShape shape = ModelShape.inspect(schema);
        if (shape.rawContainers) return ModelPlan.object(true, nullable, new LinkedHashMap<>());

        boolean dynamic = !shape.closed;
        Set<String> selected = new LinkedHashSet<>();
        SchemaNullability.Projection projection = SchemaNullability.projection(schema);
        for (Evaluator.PropertiesEvaluator object : shape.properties) {
            for (String name : object.properties().keySet()) {
                if (name.isEmpty() || !projection.test(name)) {
                    // Empty names and nullable or uncertain members retain
                    // their exact presence in dynamic storage.
                    dynamic = true;
                } else {
                    selected.add(name);
                }
            }
        }

        Map<String, ModelPlan> declared = new LinkedHashMap<>();
        ModelPlan model = ModelPlan.object(dynamic, nullable, declared);
        // Resolve member edges only after the enclosing shape is cached.
        if (!selected.isEmpty()) pendingObjects.addLast(() -> {
            for (String name : selected) {
                int types = ModelShape.memberTypes(schema, name) & ~ModelShape.NULL;
                SchemaPlan member = shape.soleMember(name);
                ModelPlan field;
                if (member != null && (types == ModelShape.OBJECT || types == ModelShape.ARRAY)) {
                    field = resolve(member);
                } else {
                    // Scalars can be shared across overlapping scopes because
                    // their representation preserves every JSON value.
                    field = scalar(types);
                }
                declared.put(name, field);
            }
        });
        return model;
    }
}
