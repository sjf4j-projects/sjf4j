package org.sjf4j.processor.schema;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Compilation-only projection of proven same-instance applicator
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
        if (unevaluated == null) return null;
        boolean object = unevaluated.unevaluatedPropertiesPlan() != null;
        boolean array = unevaluated.unevaluatedItemsPlan() != null;
        if (object == array) return null;
        if (object) return projectObject(plan, properties);
        if (all == null && ref == null) return null;
        // Never change the applicability of local items.
        if (items != null && items.itemsPlan() != null) return null;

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

    /** Cover only sibling applicators; local properties are handled by ObjectCompiler. */
    private static StaticCoverage projectObject(SchemaPlan plan, Evaluator.PropertiesEvaluator properties) {
        if (properties != null && properties.additionalPropertiesPlan() != null) return null;
        StaticCoverage result = new StaticCoverage(true);
        Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();
        active.put(plan, Boolean.TRUE);
        // Local properties contribute unconditionally on every successful
        // object path. Only additional coverage must agree across branches.
        Set<String> localNames = properties == null ? Collections.emptySet() : properties.properties().keySet();
        boolean cross = false;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator || evaluator instanceof Evaluator.AllOfEvaluator
                    || evaluator instanceof Evaluator.AnyOfEvaluator || evaluator instanceof Evaluator.OneOfEvaluator
                    || evaluator instanceof Evaluator.IfThenElseEvaluator
                    || evaluator instanceof Evaluator.DependentSchemasEvaluator
                    || evaluator instanceof Evaluator.DependenciesEvaluator
                    || evaluator instanceof Evaluator.DynamicRefEvaluator) {
                cross = true;
                if (!result.objectApplicator(evaluator, active, localNames)) {
                    result.kind = Kind.DYNAMIC;
                    return result;
                }
            }
        }
        return cross ? result : null;
    }

    private static StaticCoverage objectCoverage(SchemaPlan plan, Map<SchemaPlan, Boolean> active, Set<String> localNames) {
        StaticCoverage result = new StaticCoverage(true);
        if (plan == null) return result; // absent conditional arm: no coverage
        if (active.put(plan, Boolean.TRUE) != null) return null;
        try {
            for (Evaluator evaluator : plan.evaluators()) {
                if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                    Evaluator.PropertiesEvaluator props = (Evaluator.PropertiesEvaluator) evaluator;
                    // A false member schema can never cover a present
                    // member on a successful path. In particular an if
                    // testing absence via patternProperties:false is neutral.
                    props.properties().forEach((name, child) -> {
                        if (!localNames.contains(name) && !rejectsEveryValue(child)) result.names.add(name);
                    });
                    props.patternProperties().forEach((pattern, child) -> {
                        if (!rejectsEveryValue(child)) result.patterns.add(pattern);
                    });
                    if (props.additionalPropertiesPlan() != null) result.kind = Kind.ALL;
                    else if (result.kind != Kind.ALL && (!result.names.isEmpty() || !result.patterns.isEmpty()))
                        result.kind = Kind.STATIC;
                } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                    // Nested unevaluated keywords keep their own scope.
                    return null;
                } else if (!result.objectApplicator(evaluator, active, localNames)) return null;
            }
            return result;
        } finally {
            active.remove(plan);
        }
    }

    private static boolean rejectsEveryValue(SchemaPlan plan) {
        return plan.schema() instanceof BooleanSchema && !((BooleanSchema) plan.schema()).booleanValue();
    }

    private boolean objectApplicator(Evaluator evaluator, Map<SchemaPlan, Boolean> active, Set<String> localNames) {
        if (evaluator instanceof Evaluator.RefEvaluator) {
            return merge(objectCoverage(((Evaluator.RefEvaluator) evaluator).target(), active, localNames));
        } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
            for (SchemaPlan branch : ((Evaluator.AllOfEvaluator) evaluator).plans())
                if (!merge(objectCoverage(branch, active, localNames))) return false;
            return true;
        } else if (evaluator instanceof Evaluator.AnyOfEvaluator || evaluator instanceof Evaluator.OneOfEvaluator) {
            SchemaPlan[] branches = evaluator instanceof Evaluator.AnyOfEvaluator
                    ? ((Evaluator.AnyOfEvaluator) evaluator).plans() : ((Evaluator.OneOfEvaluator) evaluator).plans();
            StaticCoverage common = null;
            for (SchemaPlan branch : branches) {
                StaticCoverage next = objectCoverage(branch, active, localNames);
                if (next == null || common != null && !common.same(next)) return false;
                common = next;
            }
            return common == null || merge(common);
        } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
            Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) evaluator;
            if (c.ifPlan() == null) return true;
            StaticCoverage yes = objectCoverage(c.ifPlan(), active, localNames);
            StaticCoverage no = objectCoverage(c.elsePlan(), active, localNames);
            // Successful if contributes coverage on the then path only.
            return yes != null && no != null && yes.merge(objectCoverage(c.thenPlan(), active, localNames))
                    && yes.same(no) && merge(yes);
        } else if (evaluator instanceof Evaluator.DependentSchemasEvaluator
                || evaluator instanceof Evaluator.DependenciesEvaluator) {
            Map<String, SchemaPlan> plans = evaluator instanceof Evaluator.DependentSchemasEvaluator
                    ? ((Evaluator.DependentSchemasEvaluator) evaluator).dependentPlans()
                    : ((Evaluator.DependenciesEvaluator) evaluator).dependentPlans();
            for (SchemaPlan branch : plans.values()) {
                StaticCoverage next = objectCoverage(branch, active, localNames);
                // A trigger can be absent: only a neutral branch is static.
                if (next == null || next.kind != Kind.NONE) return false;
            }
            return true;
        }
        // Only recognized annotation-neutral assertions (and array-only
        // keywords) may be ignored for object coverage.
        return evaluator instanceof Evaluator.TypeEvaluator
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
                || evaluator instanceof Evaluator.ItemsEvaluator
                || evaluator instanceof Evaluator.ContainsEvaluator
                || evaluator instanceof Evaluator.NotEvaluator;
    }

    private boolean merge(StaticCoverage other) {
        if (other == null) return false;
        names.addAll(other.names);
        patterns.addAll(other.patterns);
        if (kind == Kind.ALL || other.kind == Kind.ALL) kind = Kind.ALL;
        else if (kind == Kind.STATIC || other.kind == Kind.STATIC) kind = Kind.STATIC;
        return true;
    }

    private boolean same(StaticCoverage other) {
        return kind == other.kind && (kind == Kind.ALL
                || names.equals(other.names) && patterns.equals(other.patterns));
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
