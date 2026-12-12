package org.sjf4j.processor.schema;

import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Compilation-only projection of same-instance allOf and static reference
 * coverage into a local unevaluated* check. Original assertions remain in
 * place: projected coverage is valid only on the successful schema path.
 *
 * <p>DYNAMIC means that this proof cannot establish exact coverage, including
 * same-instance reference cycles. No runtime evaluated-location state is added.
 */
final class StaticCoverage {
    enum Kind { NONE, STATIC, ALL, DYNAMIC }

    final boolean object;
    final Set<String> names = new LinkedHashSet<>();
    final Set<String> patterns = new LinkedHashSet<>();
    Kind kind = Kind.NONE;
    int prefixLength;

    private StaticCoverage(boolean object) {
        this.object = object;
    }

    /** Null means there is no applicable cross-schema projection. */
    static StaticCoverage project(SchemaPlan plan) {
        Evaluator.UnevaluatedEvaluator unevaluated = null;
        Evaluator.AllOfEvaluator all = null;
        Evaluator.RefEvaluator ref = null;
        Evaluator.PropertiesEvaluator properties = null;
        Evaluator.ItemsEvaluator items = null;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.UnevaluatedEvaluator)
                unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.AllOfEvaluator)
                all = (Evaluator.AllOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.RefEvaluator)
                ref = (Evaluator.RefEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.PropertiesEvaluator)
                properties = (Evaluator.PropertiesEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.ItemsEvaluator)
                items = (Evaluator.ItemsEvaluator) evaluator;
        }
        if (unevaluated == null || (all == null && ref == null)) return null;
        boolean object = unevaluated.unevaluatedPropertiesPlan() != null;
        boolean array = unevaluated.unevaluatedItemsPlan() != null;
        if (object == array) return null;
        // Never change the applicability of local additionalProperties/items.
        if (object && properties != null && properties.additionalPropertiesPlan() != null) return null;
        if (array && items != null && items.itemsPlan() != null) return null;

        StaticCoverage coverage = new StaticCoverage(object);
        // FALSE = active on the DFS path; TRUE = already collected. A shared
        // completed plan contributes its coverage only once, since union is
        // idempotent. Do not follow schemas at a different instance location.
        Map<SchemaPlan, Boolean> visited = new IdentityHashMap<>();
        visited.put(plan, Boolean.FALSE);
        if ((ref != null && !coverage.collect(ref.target(), visited))
                || (all != null && !coverage.collect(all.plans(), visited))) {
            coverage.kind = Kind.DYNAMIC;
        } else if (coverage.kind != Kind.ALL
                && (!coverage.names.isEmpty() || !coverage.patterns.isEmpty()
                || coverage.prefixLength != 0)) {
            coverage.kind = Kind.STATIC;
        }
        return coverage;
    }

    private boolean collect(SchemaPlan[] plans, Map<SchemaPlan, Boolean> visited) {
        for (SchemaPlan plan : plans) {
            if (!collect(plan, visited)) return false;
        }
        return true;
    }

    private boolean collect(SchemaPlan plan, Map<SchemaPlan, Boolean> visited) {
        if (plan == null) return false;
        Boolean previous = visited.putIfAbsent(plan, Boolean.FALSE);
        if (previous != null) return previous;

        // Boolean schemas export no evaluated locations; false still rejects
        // through its original assertion.
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                if (!object) continue;
                Evaluator.PropertiesEvaluator props = (Evaluator.PropertiesEvaluator) evaluator;
                names.addAll(props.properties().keySet());
                patterns.addAll(props.patternProperties().keySet());
                // Every unmatched property is covered on success, regardless
                // of the additional schema's assertion.
                if (props.additionalPropertiesPlan() != null) kind = Kind.ALL;
            } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                if (object) continue;
                Evaluator.ItemsEvaluator items = (Evaluator.ItemsEvaluator) evaluator;
                prefixLength = Math.max(prefixLength, items.prefixItemsPlans().length);
                if (items.itemsPlan() != null) kind = Kind.ALL;
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                if (!collect(((Evaluator.AllOfEvaluator) evaluator).plans(), visited)) return false;
            } else if (evaluator instanceof Evaluator.RefEvaluator) {
                if (!collect(((Evaluator.RefEvaluator) evaluator).target(), visited)) return false;
            } else if (!(evaluator instanceof Evaluator.TypeEvaluator
                    || evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator
                    || evaluator instanceof Evaluator.NumberEvaluator
                    || evaluator instanceof Evaluator.MultipleOfEvaluator
                    || evaluator instanceof Evaluator.StringEvaluator
                    || evaluator instanceof Evaluator.PatternEvaluator
                    || evaluator instanceof Evaluator.FormatEvaluator
                    || evaluator instanceof Evaluator.ContentEvaluator
                    || evaluator instanceof Evaluator.ObjectEvaluator
                    || evaluator instanceof Evaluator.RequiredEvaluator
                    || evaluator instanceof Evaluator.PropertyNamesEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator
                    || evaluator instanceof Evaluator.NotEvaluator)) {
                // Conditional, dynamic-reference, dependency and nested
                // unevaluated coverage remain outside the static proof.
                return false;
            }
        }
        visited.put(plan, Boolean.TRUE);
        return true;
    }
}
