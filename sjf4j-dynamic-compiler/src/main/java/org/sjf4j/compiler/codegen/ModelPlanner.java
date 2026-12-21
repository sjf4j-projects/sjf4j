package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.Evaluator;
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
        ModelPlan root = planner.resolve(Objects.requireNonNull(schema, "schema"));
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
        boolean nullable = (types & ModelShape.NULL) != 0;
        switch (types & ~ModelShape.NULL) {
            case ModelShape.OBJECT: return object(schema, nullable);
            case ModelShape.ARRAY: return array(schema, nullable);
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

    private ModelPlan array(SchemaPlan schema, boolean nullable) {
        ModelShape shape = ModelShape.inspect(schema);
        SchemaPlan item = shape.soleItem();
        if (item != null) return ModelPlan.list(resolve(item), nullable);

        // Multiple homogeneous item constraints can still prove a scalar
        // representation. Overlapping structured scopes remain raw.
        if (shape.alternatives || shape.rawContainers) return ModelPlan.list(ModelPlan.ANY, nullable);
        int types = ModelShape.ANY;
        for (Evaluator.ItemsEvaluator items : shape.items) {
            if (items.prefixItemsPlans().length != 0) return ModelPlan.list(ModelPlan.ANY, nullable);
            types &= ModelShape.types(items.itemsPlan());
        }
        return ModelPlan.list(scalar(types), nullable);
    }

    private ModelPlan object(SchemaPlan schema, boolean nullable) {
        ModelShape shape = ModelShape.inspect(schema);
        if (shape.rawContainers) return ModelPlan.object(true, nullable, new LinkedHashMap<>());

        boolean dynamic = !shape.closed;
        Set<String> selected = new LinkedHashSet<>();
        Set<String> required = ModelShape.requiredProperties(schema);
        for (Evaluator.PropertiesEvaluator object : shape.properties) {
            for (String name : object.properties().keySet()) {
                if (name.isEmpty() || !required.contains(name)
                        || (ModelShape.memberTypes(schema, name) & ModelShape.NULL) != 0) {
                    // A member can be a Java field only when the complete
                    // object is closed and every declared member is required
                    // and provably non-nullable.
                    dynamic = true;
                } else {
                    selected.add(name);
                }
            }
        }

        if (dynamic) selected.clear();

        Map<String, ModelPlan> declared = new LinkedHashMap<>();
        Map<String, SchemaPlan> structured = new LinkedHashMap<>();
        for (String name : selected) {
            int types = ModelShape.memberTypes(schema, name) & ~ModelShape.NULL;
            SchemaPlan member = shape.soleMember(name);
            if (member != null && (types == ModelShape.OBJECT || types == ModelShape.ARRAY)
                    && (ModelShape.types(member) & ~ModelShape.NULL) == types) {
                // Preserve declaration order while deferring recursive edges.
                declared.put(name, null);
                structured.put(name, member);
            } else {
                ModelPlan field = scalar(types);
                if (field == ModelPlan.ANY) {
                    // Unknown or overlapping shapes require the whole object
                    // to retain its original dynamic member representation.
                    return ModelPlan.object(true, nullable, new LinkedHashMap<>());
                }
                declared.put(name, field);
            }
        }
        ModelPlan model = ModelPlan.object(dynamic, nullable, declared);
        // Resolve member edges only after the enclosing shape is cached.
        if (!structured.isEmpty()) pendingObjects.addLast(() -> {
            for (Map.Entry<String, SchemaPlan> entry : structured.entrySet()) {
                ModelPlan member = resolve(entry.getValue());
                if (member == ModelPlan.ANY) {
                    model.retainDynamicMembers();
                    return;
                }
                declared.put(entry.getKey(), member);
            }
        });
        return model;
    }
}
