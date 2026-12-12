package org.sjf4j.processor.schema;

import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.ArrayList;
import java.util.List;

/**
 * Lowers planned array assertions. Legacy tuples and modern prefixItems
 * already share the same ItemsEvaluator representation.
 */
final class ArrayCompiler {
    private final SchemaCompiler schemaCompiler;

    ArrayCompiler(SchemaCompiler schemaCompiler) {
        this.schemaCompiler = schemaCompiler;
    }

    SchemaCheck compile(SchemaResourceResolver.Snapshot snapshot, SchemaPlan plan,
                        StaticAllOfCoverage coverage, SchemaValue value, int depth) {
        if (!value.isArrayLike() && value.shape != SchemaValue.Shape.DYNAMIC) return null;
        String uri = plan.schemaUri().toString();
        Evaluator.ArrayEvaluator size = null;
        Evaluator.ItemsEvaluator items = null;
        Evaluator.ContainsEvaluator contains = null;
        SchemaPlan unevaluated = null;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.ArrayEvaluator) size = (Evaluator.ArrayEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.ItemsEvaluator) items = (Evaluator.ItemsEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.ContainsEvaluator) contains = (Evaluator.ContainsEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.UnevaluatedEvaluator)
                unevaluated = ((Evaluator.UnevaluatedEvaluator) evaluator).unevaluatedItemsPlan();
        }
        Integer min = size == null || size.minItems() < 0 ? null : size.minItems();
        Integer max = size == null || size.maxItems() < 0 ? null : size.maxItems();
        boolean unique = size != null && size.uniqueItems();
        SchemaValue itemValue = schemaCompiler.schemaValue(value.itemType());
        List<SchemaCheck> prefixChecks = new ArrayList<>();
        SchemaPlan itemPlan = null;
        if (items != null) {
            for (SchemaPlan prefix : items.prefixItemsPlans())
                prefixChecks.add(compileChild(snapshot, prefix, itemValue, depth));
            itemPlan = items.itemsPlan();
        }

        // A successful local items assertion covers the entire remaining suffix.
        // Static allOf coverage only extends an unevaluatedItems boundary,
        // never the boundary of an actual items assertion.
        if (itemPlan == null && unevaluated != null) {
            if (coverage != null && !coverage.object) {
                if (coverage.kind == StaticAllOfCoverage.Kind.ALL) unevaluated = null;
                else while (prefixChecks.size() < coverage.prefixLength)
                    prefixChecks.add(new SchemaCheck.Pass());
            }
            itemPlan = unevaluated;
        }
        SchemaCheck itemCheck = itemPlan == null ? null : compileChild(snapshot, itemPlan, itemValue, depth);

        SchemaCheck containsCheck = null;
        int minContains = 1;
        Integer maxContains = null;
        boolean explicitMin = false;
        if (contains != null && contains.containsPlan() != null) {
            minContains = contains.minContains();
            maxContains = contains.maxContains() < 0 ? null : contains.maxContains();
            explicitMin = contains.explicitMinContains();
            containsCheck = compileChild(snapshot, contains.containsPlan(), itemValue, depth);
        }
        if (min == null && max == null && !unique && prefixChecks.isEmpty()
                && itemCheck == null && containsCheck == null) return new SchemaCheck.Pass();
        return new SchemaCheck.ArrayCheck(min, max, prefixChecks, itemCheck, itemValue, unique,
                containsCheck, minContains, maxContains,
                SchemaCompiler.diagnostic(uri, explicitMin ? "minContains" : "contains"),
                maxContains == null ? null : SchemaCompiler.diagnostic(uri, "maxContains"),
                SchemaCompiler.diagnostic(uri, "type"),
                min == null ? null : SchemaCompiler.diagnostic(uri, "minItems"),
                max == null ? null : SchemaCompiler.diagnostic(uri, "maxItems"),
                unique ? SchemaCompiler.diagnostic(uri, "uniqueItems") : null);
    }

    private SchemaCheck compileChild(SchemaResourceResolver.Snapshot snapshot, SchemaPlan child,
                                     SchemaValue value, int depth) {
        SchemaCheck check = schemaCompiler.compileValue(snapshot, child, value, depth + 1);
        return check == null ? new SchemaCheck.Fallback(child.schemaUri().toString()) : check;
    }
}
