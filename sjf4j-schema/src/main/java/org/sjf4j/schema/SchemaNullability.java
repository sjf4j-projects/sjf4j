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
        return new Analysis((String) null).visit(plan) != Verdict.REJECT;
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

    /** Queries a nested member without selecting an applicator branch. */
    public static boolean isPathNullable(SchemaPlan plan, String... path) {
        if (path.length == 0) return isNullable(plan);
        return new Analysis(path, 0).visit(plan) != Verdict.REJECT;
    }

    /** Explicit non-nullable member candidates at a named object location. */
    public static java.util.Set<String> nonNullableNames(SchemaPlan plan, String... path) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        collectAt(plan, path, 0, names, new IdentityHashMap<>());
        String[] member = java.util.Arrays.copyOf(path, path.length + 1);
        names.removeIf(name -> {
            member[path.length] = name;
            return isPathNullable(plan, member);
        });
        return names;
    }

    private static void collectAt(SchemaPlan plan, String[] path, int offset,
                                  java.util.Set<String> names, Map<SchemaPlan, Boolean> active) {
        if (plan == null || plan.booleanSchema || active.put(plan, Boolean.TRUE) != null) return;
        try {
            if (offset == path.length) {
                collect(plan, names, new IdentityHashMap<>());
                return;
            }
            String name = path[offset];
            for (Evaluator e : plan.evaluators) {
                if (e instanceof Evaluator.PropertiesEvaluator) {
                    Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
                    SchemaPlan explicit = p.property(name);
                    boolean matched = explicit != null;
                    collectAt(explicit, path, offset + 1, names, new IdentityHashMap<>());
                    if (p.patterns != null) for (int i = 0; i < p.patterns.length; i++) {
                        if (p.patterns[i].find(name)) {
                            matched = true;
                            collectAt(p.patternPlans[i], path, offset + 1, names, new IdentityHashMap<>());
                        }
                    }
                    if (!matched) collectAt(p.additionalPropertiesPlan, path, offset + 1, names, new IdentityHashMap<>());
                } else if (e instanceof Evaluator.RefEvaluator) {
                    collectAt(((Evaluator.RefEvaluator) e).plan, path, offset, names, active);
                } else if (e instanceof Evaluator.AllOfEvaluator) {
                    for (SchemaPlan child : ((Evaluator.AllOfEvaluator) e).allOfPlans)
                        collectAt(child, path, offset, names, active);
                } else if (e instanceof Evaluator.AnyOfEvaluator) {
                    for (SchemaPlan child : ((Evaluator.AnyOfEvaluator) e).anyOfPlans)
                        collectAt(child, path, offset, names, active);
                } else if (e instanceof Evaluator.OneOfEvaluator) {
                    for (SchemaPlan child : ((Evaluator.OneOfEvaluator) e).oneOfPlans)
                        collectAt(child, path, offset, names, active);
                } else if (e instanceof Evaluator.IfThenElseEvaluator) {
                    Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                    collectAt(c.thenPlan, path, offset, names, active);
                    collectAt(c.elsePlan, path, offset, names, active);
                }
            }
        } finally {
            active.remove(plan);
        }
    }

    /** True only for a physically null declared member of a Java object. */
    public static boolean isDeclaredNull(Object node, String name) {
        if (node == null) return false;
        org.sjf4j.NodeKind kind = org.sjf4j.NodeKind.of(node);
        if (kind != org.sjf4j.NodeKind.OBJECT_JOJO
                && kind != org.sjf4j.NodeKind.OBJECT_POJO) return false;
        org.sjf4j.meta.PojoInfo pojo = org.sjf4j.meta.TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
        if (pojo == null) return false;
        for (org.sjf4j.meta.PropertyInfo property : pojo.gettableProperties)
            if (property.name.equals(name)) return property.invokeGetter(node) == null;
        return false;
    }

    /** Finite explicit-name index; patterns and additional schemas remain name-dependent. */
    static final class Projection {
        final Map<String, Boolean> names;
        final boolean open;
        Projection(Map<String, Boolean> names, boolean open) {
            this.names = names;
            this.open = open;
        }
    }

    static Projection prepare(SchemaPlan plan) {
        java.util.Set<String> names = new java.util.HashSet<>();
        boolean open = collect(plan, names, new IdentityHashMap<>());
        if (names.isEmpty() && !open) return null;
        Map<String, Boolean> verdicts = new java.util.HashMap<>();
        for (String name : names) verdicts.put(name, isPropertyNullable(plan, name));
        return new Projection(verdicts, open);
    }

    private static boolean collect(SchemaPlan plan, java.util.Set<String> names,
                                   Map<SchemaPlan, Boolean> seen) {
        if (plan == null || plan.booleanSchema || seen.put(plan, Boolean.TRUE) != null) return false;
        boolean open = false;
        for (Evaluator e : plan.evaluators) {
            if (e instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
                names.addAll(p.properties().keySet());
                open |= p.patterns != null || p.additionalPropertiesPlan != null;
            } else if (e instanceof Evaluator.RefEvaluator) {
                open |= collect(((Evaluator.RefEvaluator) e).plan, names, seen);
            } else if (e instanceof Evaluator.DynamicRefEvaluator) {
                open |= collect(((Evaluator.DynamicRefEvaluator) e).initialPlan, names, seen);
            } else if (e instanceof Evaluator.AllOfEvaluator) {
                for (SchemaPlan child : ((Evaluator.AllOfEvaluator) e).allOfPlans) open |= collect(child, names, seen);
            } else if (e instanceof Evaluator.AnyOfEvaluator) {
                for (SchemaPlan child : ((Evaluator.AnyOfEvaluator) e).anyOfPlans) open |= collect(child, names, seen);
            } else if (e instanceof Evaluator.OneOfEvaluator) {
                for (SchemaPlan child : ((Evaluator.OneOfEvaluator) e).oneOfPlans) open |= collect(child, names, seen);
            } else if (e instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                open |= collect(c.thenPlan, names, seen);
                open |= collect(c.elsePlan, names, seen);
            }
        }
        return open;
    }

    private static final class Analysis {
        final String name;
        final String[] path;
        final int offset;
        final Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();

        Analysis(String name) {
            this.name = name;
            this.path = null;
            this.offset = 0;
        }

        Analysis(String[] path, int offset) {
            this.path = path;
            this.offset = offset;
            this.name = offset == path.length ? null : path[offset];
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
            Analysis scalar = path == null ? new Analysis((String) null) : new Analysis(path, offset + 1);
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
