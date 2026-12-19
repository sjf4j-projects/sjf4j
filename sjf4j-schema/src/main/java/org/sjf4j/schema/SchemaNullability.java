package org.sjf4j.schema;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Planning-time nullability queries over bound evaluator graphs.
 * Unknown results must be treated as nullable by object projection.
 * No instance-dependent branch selection or validation state is retained.
 */
public final class SchemaNullability {
    private SchemaNullability() {}

    private enum Verdict {
        ACCEPT, REJECT, UNKNOWN;

        Verdict and(Verdict other) {
            if (this == REJECT || other == REJECT) return REJECT;
            return this == ACCEPT && other == ACCEPT ? ACCEPT : UNKNOWN;
        }

        Verdict or(Verdict other) {
            if (this == ACCEPT || other == ACCEPT) return ACCEPT;
            return this == REJECT && other == REJECT ? REJECT : UNKNOWN;
        }

        Verdict not() {
            return this == UNKNOWN ? UNKNOWN : this == ACCEPT ? REJECT : ACCEPT;
        }
    }

    /** Whether null is accepted or cannot be proved to be rejected. */
    public static boolean isNullable(SchemaPlan plan) {
        return new Analysis(null).visit(plan) != Verdict.REJECT;
    }

    /**
     * Whether a present null member may be allowed by the enclosing object plan.
     * This is a conservative, branch-independent projection query, not a test
     * of whether an object containing the member satisfies the entire schema.
     */
    public static boolean isPropertyNullable(SchemaPlan plan, String name) {
        if (name == null) throw new NullPointerException("name");
        return new Analysis(name).visit(plan) != Verdict.REJECT;
    }

    private static final class Analysis {
        final String name;
        final Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();

        Analysis(String name) {
            this.name = name;
        }

        Verdict visit(SchemaPlan plan) {
            if (plan == null) return Verdict.ACCEPT;
            if (active.put(plan, Boolean.TRUE) != null) return Verdict.UNKNOWN;
            try {
                if (plan.booleanSchema) return name != null || plan.booleanValue
                        ? Verdict.ACCEPT : Verdict.REJECT;
                Verdict result = Verdict.ACCEPT;
                for (Evaluator evaluator : plan.evaluators) {
                    result = result.and(check(evaluator));
                    if (result == Verdict.REJECT) break;
                }
                return result;
            } finally {
                active.remove(plan);
            }
        }

        Verdict combine(SchemaPlan[] plans, boolean all, boolean exclusive) {
            Verdict result = all ? Verdict.ACCEPT : Verdict.REJECT;
            int accepted = 0;
            boolean unknown = false;
            for (SchemaPlan plan : plans) {
                Verdict v = visit(plan);
                result = all ? result.and(v) : result.or(v);
                if (v == Verdict.ACCEPT) accepted++;
                if (v == Verdict.UNKNOWN) unknown = true;
            }
            // For object members, other properties can distinguish branches.
            if (!exclusive || name != null) return result;
            if (accepted > 1) return Verdict.REJECT;
            if (unknown) return Verdict.UNKNOWN;
            return accepted == 1 ? Verdict.ACCEPT : Verdict.REJECT;
        }

        Verdict check(Evaluator e) {
            if (e instanceof Evaluator.RefEvaluator)
                return visit(((Evaluator.RefEvaluator) e).plan);
            if (e instanceof Evaluator.DynamicRefEvaluator) {
                Evaluator.DynamicRefEvaluator ref = (Evaluator.DynamicRefEvaluator) e;
                return ref.dynamicAnchorName == null ? visit(ref.initialPlan) : Verdict.UNKNOWN;
            }
            if (e instanceof Evaluator.AllOfEvaluator)
                return combine(((Evaluator.AllOfEvaluator) e).allOfPlans, true, false);
            if (e instanceof Evaluator.AnyOfEvaluator)
                return combine(((Evaluator.AnyOfEvaluator) e).anyOfPlans, false, false);
            if (e instanceof Evaluator.OneOfEvaluator)
                return combine(((Evaluator.OneOfEvaluator) e).oneOfPlans, false, true);
            if (e instanceof Evaluator.NotEvaluator)
                return name == null ? visit(((Evaluator.NotEvaluator) e).notPlan).not() : Verdict.UNKNOWN;
            if (e instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                Verdict yes = visit(c.thenPlan);
                Verdict no = visit(c.elsePlan);
                if (name != null) return yes.or(no);
                Verdict condition = visit(c.ifPlan);
                if (condition == Verdict.ACCEPT) return yes;
                if (condition == Verdict.REJECT) return no;
                return yes == no ? yes : Verdict.UNKNOWN;
            }
            if (name != null) {
                if (e instanceof Evaluator.PropertiesEvaluator)
                    return property((Evaluator.PropertiesEvaluator) e);
                // Dependencies, negation, object literals and evaluated coverage
                // cannot in general be decided from a member name alone.
                return Verdict.UNKNOWN;
            }
            // Reuse the planned scalar predicates instead of interpreting JSON keywords.
            if (e instanceof Evaluator.TypeEvaluator || e instanceof Evaluator.ConstEvaluator
                    || e instanceof Evaluator.EnumEvaluator) {
                return e.evaluate(Instance.infer(null), null, new ValidationContext(true, false, true))
                        ? Verdict.ACCEPT : Verdict.REJECT;
            }
            // These assertions are inapplicable to a null instance.
            if (e instanceof Evaluator.NumberEvaluator || e instanceof Evaluator.MultipleOfEvaluator
                    || e instanceof Evaluator.StringEvaluator || e instanceof Evaluator.PatternEvaluator
                    || e instanceof Evaluator.FormatEvaluator || e instanceof Evaluator.ContentEvaluator
                    || e instanceof Evaluator.ObjectEvaluator || e instanceof Evaluator.PropertiesEvaluator
                    || e instanceof Evaluator.RequiredEvaluator || e instanceof Evaluator.DependenciesEvaluator
                    || e instanceof Evaluator.DependentSchemasEvaluator || e instanceof Evaluator.PropertyNamesEvaluator
                    || e instanceof Evaluator.ArrayEvaluator || e instanceof Evaluator.ItemsEvaluator
                    || e instanceof Evaluator.ContainsEvaluator || e instanceof Evaluator.UnevaluatedEvaluator)
                return Verdict.ACCEPT;
            return Verdict.UNKNOWN;
        }

        Verdict property(Evaluator.PropertiesEvaluator e) {
            Analysis scalar = new Analysis(null);
            SchemaPlan explicit = e.property(name);
            Verdict result = scalar.visit(explicit);
            boolean matched = explicit != null;
            if (e.patterns != null) {
                for (int i = 0; i < e.patterns.length; i++) {
                    if (e.patterns[i].find(name)) {
                        matched = true;
                        result = result.and(scalar.visit(e.patternPlans[i]));
                    }
                }
            }
            return matched ? result : scalar.visit(e.additionalPropertiesPlan);
        }
    }
}
