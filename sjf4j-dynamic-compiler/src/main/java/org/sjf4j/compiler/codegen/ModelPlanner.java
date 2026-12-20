package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaNullability;
import org.sjf4j.schema.SchemaPlan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Infers a conservative Java representation from the bound schema graph.
 * Schema evaluation remains the responsibility of the existing validators.
 *
 * <p>This initial planner specializes local, explicitly typed shapes only.
 * References and composition are not expanded yet. A type hint never replaces
 * a schema assertion, and a projected POJO is not an original JSON document:
 * binding must separately account for rejected input and lost members.</p>
 */
final class ModelPlanner {
    private ModelPlanner() {}

    static ModelPlan plan(SchemaPlan schema) {
        Objects.requireNonNull(schema, "schema");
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

    private static ModelPlan array(SchemaPlan schema) {
        Evaluator.ArrayEvaluator array = find(schema, Evaluator.ArrayEvaluator.class);
        // Whole-value equality, uniqueness and additional item applicators
        // may observe members that a typed descendant would project away.
        if (hasWholeValueEquality(schema) || hasUnexpandedApplicators(schema)
                || find(schema, Evaluator.ContainsEvaluator.class) != null
                || (array != null && array.uniqueItems())) return ModelPlan.list(ModelPlan.ANY);
        Evaluator.ItemsEvaluator items = find(schema, Evaluator.ItemsEvaluator.class);
        if (items == null || items.itemsPlan() == null || items.prefixItemsPlans().length != 0)
            return ModelPlan.list(ModelPlan.ANY);
        return ModelPlan.list(plan(items.itemsPlan()));
    }

    private static ModelPlan object(SchemaPlan schema) {
        Evaluator.PropertiesEvaluator properties = find(schema, Evaluator.PropertiesEvaluator.class);
        // Preserve the complete raw member set where independent evaluators
        // can observe the whole object or descend under unexpanded constraints.
        if (properties == null || hasWholeValueEquality(schema) || hasUnexpandedApplicators(schema))
            return ModelPlan.object(true, new LinkedHashMap<>());
        boolean patterned = !properties.patternProperties().isEmpty();
        boolean dynamic = !closed(properties.additionalPropertiesPlan()) || patterned;
        Map<String, ModelPlan> declared = new LinkedHashMap<>();
        SchemaNullability.Projection projection = SchemaNullability.projection(schema);
        for (Map.Entry<String, SchemaPlan> entry : properties.properties().entrySet()) {
            if (entry.getKey().isEmpty() || !projection.test(entry.getKey())) {
                // An empty @NodeProperty name means implicit naming. Nullable or
                // uncertain members also need dynamic storage to preserve absence.
                dynamic = true;
                continue;
            }
            ModelPlan member = plan(entry.getValue());
            // A pattern can select the same named property under another schema.
            // Until those scopes are merged, keep container values raw.
            if (patterned && (member.kind == ModelPlan.Kind.POJO || member.kind == ModelPlan.Kind.JOJO
                    || member.kind == ModelPlan.Kind.LIST)) member = ModelPlan.ANY;
            declared.put(entry.getKey(), member);
        }
        return ModelPlan.object(dynamic, declared);
    }

    private static boolean closed(SchemaPlan additional) {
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
