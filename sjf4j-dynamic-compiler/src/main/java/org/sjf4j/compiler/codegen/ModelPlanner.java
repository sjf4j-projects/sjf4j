package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaNullability;
import org.sjf4j.schema.SchemaPlan;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Infers a conservative Java representation from the bound schema graph.
 * Schema evaluation remains the responsibility of the existing validators.
 *
 * <p>Pure static references reuse their resolved target's model. Named
 * object plans are allocated before their member edges are expanded, so
 * recursive references do not duplicate types. Dynamic references and
 * reference siblings remain conservative until composition is supported.</p>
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

    private static SchemaPlan staticTarget(SchemaPlan schema) {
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
        Evaluator.TypeEvaluator type = find(schema, Evaluator.TypeEvaluator.class);
        if (type == null) return ModelPlan.ANY;
        String[] types = type.types();
        if (types.length != 1) return ModelPlan.ANY;
        switch (types[0]) {
            case "string": return ModelPlan.STRING;
            case "boolean": return ModelPlan.BOOLEAN;
            case "integer":
            case "number":
                // Keep exact JSON number representations, including integer-valued decimals.
                return ModelPlan.NUMBER;
            case "array": return array(schema);
            case "object": return object(schema);
            default: return ModelPlan.ANY;
        }
    }

    private ModelPlan array(SchemaPlan schema) {
        Evaluator.ArrayEvaluator array = find(schema, Evaluator.ArrayEvaluator.class);
        // Whole-value equality, uniqueness and additional item applicators
        // may observe members that a typed descendant would project away.
        if (hasWholeValueEquality(schema) || hasUnexpandedApplicators(schema)
                || find(schema, Evaluator.ContainsEvaluator.class) != null
                || (array != null && array.uniqueItems())) return ModelPlan.list(ModelPlan.ANY);
        Evaluator.ItemsEvaluator items = find(schema, Evaluator.ItemsEvaluator.class);
        if (items == null || items.itemsPlan() == null || items.prefixItemsPlans().length != 0)
            return ModelPlan.list(ModelPlan.ANY);
        return ModelPlan.list(resolve(items.itemsPlan()));
    }

    private ModelPlan object(SchemaPlan schema) {
        Evaluator.PropertiesEvaluator properties = find(schema, Evaluator.PropertiesEvaluator.class);
        // Preserve the complete raw member set where independent evaluators
        // can observe the whole object or descend under unexpanded constraints.
        if (properties == null || hasWholeValueEquality(schema) || hasUnexpandedApplicators(schema))
            return ModelPlan.object(true, new LinkedHashMap<>());
        boolean patterned = !properties.patternProperties().isEmpty();
        boolean dynamic = !closed(properties.additionalPropertiesPlan()) || patterned;
        Map<String, SchemaPlan> selected = new LinkedHashMap<>();
        SchemaNullability.Projection projection = SchemaNullability.projection(schema);
        for (Map.Entry<String, SchemaPlan> entry : properties.properties().entrySet()) {
            if (entry.getKey().isEmpty() || !projection.test(entry.getKey())) {
                // An empty @NodeProperty name means implicit naming. Nullable or
                // uncertain members also need dynamic storage to preserve absence.
                dynamic = true;
                continue;
            }
            selected.put(entry.getKey(), entry.getValue());
        }

        Map<String, ModelPlan> declared = new LinkedHashMap<>();
        ModelPlan model = ModelPlan.object(dynamic, declared);
        // Resolve member edges only after the model itself (and enclosing list
        // shapes) are cached. This also handles List<Node> -> Node -> List<Node>.
        if (!selected.isEmpty()) pendingObjects.addLast(() -> {
            for (Map.Entry<String, SchemaPlan> entry : selected.entrySet()) {
                ModelPlan member = resolve(entry.getValue());
                // A pattern can select the same named property under another
                // schema. Until those scopes are merged, keep containers raw.
                if (patterned && (member.kind == ModelPlan.Kind.POJO || member.kind == ModelPlan.Kind.JOJO
                        || member.kind == ModelPlan.Kind.LIST)) member = ModelPlan.ANY;
                declared.put(entry.getKey(), member);
            }
        });
        return model;
    }

    private static boolean closed(SchemaPlan additional) {
        additional = staticTarget(additional);
        return additional != null && additional.schema() instanceof BooleanSchema
                && !((BooleanSchema) additional.schema()).booleanValue();
    }

    private static boolean hasWholeValueEquality(SchemaPlan schema) {
        return find(schema, Evaluator.ConstEvaluator.class) != null
                || find(schema, Evaluator.EnumEvaluator.class) != null;
    }

    private static boolean hasUnexpandedApplicators(SchemaPlan schema) {
        for (Evaluator evaluator : schema.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator
                    || evaluator instanceof Evaluator.DynamicRefEvaluator
                    || evaluator instanceof Evaluator.AllOfEvaluator
                    || evaluator instanceof Evaluator.AnyOfEvaluator
                    || evaluator instanceof Evaluator.OneOfEvaluator
                    || evaluator instanceof Evaluator.NotEvaluator
                    || evaluator instanceof Evaluator.IfThenElseEvaluator
                    || evaluator instanceof Evaluator.DependenciesEvaluator
                    || evaluator instanceof Evaluator.DependentSchemasEvaluator
                    || evaluator instanceof Evaluator.UnevaluatedEvaluator) return true;
        }
        return false;
    }

    private static <T extends Evaluator> T find(SchemaPlan schema, Class<T> type) {
        for (Evaluator evaluator : schema.evaluators()) {
            if (type.isInstance(evaluator)) return type.cast(evaluator);
        }
        return null;
    }
}
