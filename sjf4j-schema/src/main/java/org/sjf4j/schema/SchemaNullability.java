package org.sjf4j.schema;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import org.sjf4j.regex.Regex;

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
        return new Analysis().visit(plan) != Verdict.REJECT;
    }

    public static boolean isPropertyNullable(SchemaPlan plan, String name) {
        return !projection(plan).test(name);
    }

    public static boolean isPathNullable(SchemaPlan plan, String... path) {
        if (path.length == 0) return isNullable(plan);
        return !projection(plan, java.util.Arrays.copyOf(path, path.length - 1)).test(path[path.length - 1]);
    }

    /**
     * A branch-independent predicate of names whose physically null declared
     * members are absent. The same predicate is interpreted at runtime and
     * rendered by the processor; unknown constraints never imply absence.
     */
    public static final class Projection implements Predicate<String> {
        private enum Op { NONE, ALL, NAMES, PATTERN, NOT, AND, OR }
        private static final Projection NONE = new Projection(Op.NONE, null, null, null, null);
        private static final Projection ALL = new Projection(Op.ALL, null, null, null, null);
        private final Op op;
        private final Set<String> names;
        private final Regex pattern;
        private final Projection left;
        private final Projection right;

        private Projection(Op op, Set<String> names, Regex pattern, Projection left, Projection right) {
            this.op = op;
            this.names = names;
            this.pattern = pattern;
            this.left = left;
            this.right = right;
        }

        public boolean isEmpty() { return this == NONE; }

        @Override public boolean test(String name) {
            switch (op) {
                case NONE: return false;
                case ALL: return true;
                case NAMES: return names.contains(name);
                case PATTERN: return pattern.find(name);
                case NOT: return !left.test(name);
                case AND: return left.test(name) && right.test(name);
                case OR: return left.test(name) || right.test(name);
                default: throw new AssertionError(op);
            }
        }

        /** Render the same predicate using the processor's name and regex emitters. */
        public String expression(Function<Set<String>, String> namesExpression,
                                 Function<String, String> patternExpression) {
            switch (op) {
                case NONE: return "false";
                case ALL: return "true";
                case NAMES: return namesExpression.apply(names);
                case PATTERN: return patternExpression.apply(pattern.expression());
                case NOT: return "!(" + left.expression(namesExpression, patternExpression) + ")";
                case AND: case OR:
                    return "(" + left.expression(namesExpression, patternExpression)
                            + (op == Op.AND ? " && " : " || ")
                            + right.expression(namesExpression, patternExpression) + ")";
                default: throw new AssertionError(op);
            }
        }

        private static Projection names(Set<String> names) {
            return names.isEmpty() ? NONE : new Projection(Op.NAMES, names, null, null, null);
        }

        private static Projection pattern(Regex pattern) {
            return new Projection(Op.PATTERN, null, pattern, null, null);
        }

        private Projection negate() {
            return this == NONE ? ALL : this == ALL ? NONE : new Projection(Op.NOT, null, null, this, null);
        }

        private Projection and(Projection other) {
            if (this == NONE || other == NONE) return NONE;
            if (this == ALL) return other;
            if (other == ALL || this == other) return this;
            return new Projection(Op.AND, null, null, this, other);
        }

        private Projection or(Projection other) {
            if (this == ALL || other == ALL) return ALL;
            if (this == NONE) return other;
            if (other == NONE || this == other) return this;
            return new Projection(Op.OR, null, null, this, other);
        }
    }

    public static Projection projection(SchemaPlan plan, String... path) {
        return new PropertyAnalysis(path, 0).visit(plan);
    }

    static Projection prepare(SchemaPlan plan) {
        Projection result = projection(plan);
        return result.isEmpty() ? null : result;
    }

    private static final class PropertyAnalysis {
        final String[] path;
        final int offset;
        final Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();

        PropertyAnalysis(String[] path, int offset) {
            this.path = path;
            this.offset = offset;
        }

        Projection visit(SchemaPlan plan) {
            if (plan == null || plan.booleanSchema || active.put(plan, Boolean.TRUE) != null)
                return Projection.NONE;
            try {
                Projection result = Projection.NONE;
                for (Evaluator e : plan.evaluators) result = result.or(check(e));
                return result;
            } finally {
                active.remove(plan);
            }
        }

        Projection combine(SchemaPlan[] plans, boolean all) {
            Projection result = all ? Projection.NONE : Projection.ALL;
            for (SchemaPlan child : plans) result = all ? result.or(visit(child)) : result.and(visit(child));
            return result;
        }

        Projection check(Evaluator e) {
            if (e instanceof Evaluator.RefEvaluator) return visit(((Evaluator.RefEvaluator) e).plan);
            if (e instanceof Evaluator.DynamicRefEvaluator) {
                Evaluator.DynamicRefEvaluator ref = (Evaluator.DynamicRefEvaluator) e;
                return ref.dynamicAnchorName == null ? visit(ref.initialPlan) : Projection.NONE;
            }
            if (e instanceof Evaluator.AllOfEvaluator) return combine(((Evaluator.AllOfEvaluator) e).allOfPlans, true);
            if (e instanceof Evaluator.AnyOfEvaluator) return combine(((Evaluator.AnyOfEvaluator) e).anyOfPlans, false);
            if (e instanceof Evaluator.OneOfEvaluator) return combine(((Evaluator.OneOfEvaluator) e).oneOfPlans, false);
            if (e instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                return visit(c.thenPlan).and(visit(c.elsePlan));
            }
            if (!(e instanceof Evaluator.PropertiesEvaluator)) return Projection.NONE;
            Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
            if (offset < path.length) {
                String name = path[offset];
                PropertyAnalysis child = new PropertyAnalysis(path, offset + 1);
                SchemaPlan explicit = p.property(name);
                boolean matched = explicit != null;
                Projection result = child.visit(explicit);
                if (p.patterns != null) for (int i = 0; i < p.patterns.length; i++) {
                    if (p.patterns[i].find(name)) {
                        matched = true;
                        result = result.or(child.visit(p.patternPlans[i]));
                    }
                }
                return matched ? result : child.visit(p.additionalPropertiesPlan);
            }
            Set<String> rejected = new LinkedHashSet<>();
            Map<String, SchemaPlan> properties = p.properties();
            for (Map.Entry<String, SchemaPlan> entry : properties.entrySet())
                if (!isNullable(entry.getValue())) rejected.add(entry.getKey());
            Projection result = Projection.names(rejected);
            Projection covered = Projection.names(new LinkedHashSet<>(properties.keySet()));
            if (p.patterns != null) for (int i = 0; i < p.patterns.length; i++) {
                Projection pattern = Projection.pattern(p.patterns[i]);
                covered = covered.or(pattern);
                if (!isNullable(p.patternPlans[i])) result = result.or(pattern);
            }
            return isNullable(p.additionalPropertiesPlan) ? result : result.or(covered.negate());
        }
    }

    /** Only declared, physically null members can be removed; explicit tree nulls remain present. */
    public static Set<String> missingDeclaredProperties(Object node, Predicate<String> projection) {
        if (node == null || node instanceof Map || node.getClass() == org.sjf4j.JsonObject.class)
            return Collections.emptySet();
        org.sjf4j.NodeKind kind = org.sjf4j.NodeKind.of(node);
        if (kind != org.sjf4j.NodeKind.OBJECT_JOJO
                && kind != org.sjf4j.NodeKind.OBJECT_POJO) return Collections.emptySet();
        org.sjf4j.meta.PojoInfo pojo = org.sjf4j.meta.TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
        if (pojo == null) return Collections.emptySet();
        Set<String> missing = null;
        for (org.sjf4j.meta.PropertyInfo property : pojo.gettableProperties) {
            if (projection.test(property.name) && property.invokeGetter(node) == null) {
                if (missing == null) missing = new java.util.HashSet<>();
                missing.add(property.name);
            }
        }
        return missing == null ? Collections.emptySet() : missing;
    }

    private static final class Analysis {
        final Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();

        Verdict visit(SchemaPlan plan) {
            if (plan == null) return Verdict.ACCEPT;
            if (active.put(plan, Boolean.TRUE) != null) return Verdict.UNKNOWN;
            try {
                if (plan.booleanSchema) return plan.booleanValue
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
            if (!exclusive) return result;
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
                return visit(((Evaluator.NotEvaluator) e).notPlan).not();
            if (e instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                Verdict yes = visit(c.thenPlan);
                Verdict no = visit(c.elsePlan);
                Verdict condition = visit(c.ifPlan);
                if (condition == Verdict.ACCEPT) return yes;
                if (condition == Verdict.REJECT) return no;
                return yes == no ? yes : Verdict.UNKNOWN;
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

    }
}
