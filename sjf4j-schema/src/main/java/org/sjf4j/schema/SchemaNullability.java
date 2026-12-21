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

        private Projection complement() {
            return this == NONE ? ALL : this == ALL ? NONE : new Projection(Op.NOT, null, null, this, null);
        }

        private Projection and(Projection other) {
            if (this == NONE || other == NONE) return NONE;
            if (this == ALL) return other;
            if (other == ALL || this == other) return this;
            if (op == Op.NAMES && other.op == Op.NAMES) {
                Set<String> intersection = new LinkedHashSet<>(names);
                intersection.retainAll(other.names);
                return names(intersection);
            }
            return new Projection(Op.AND, null, null, this, other);
        }

        private Projection or(Projection other) {
            if (this == ALL || other == ALL) return ALL;
            if (this == NONE) return other;
            if (other == NONE || this == other) return this;
            if (op == Op.NAMES && other.op == Op.NAMES) {
                Set<String> union = new LinkedHashSet<>(names);
                union.addAll(other.names);
                return names(union);
            }
            return new Projection(Op.OR, null, null, this, other);
        }
    }

    public static Projection projection(SchemaPlan plan, String... path) {
        Scope scope = Scope.of(plan);
        for (String name : path) scope = scope.member(name);
        return scope.projection();
    }

    static Projection prepare(SchemaPlan plan) {
        return new PropertyAnalysis().visit(plan);
    }

    /**
     * The unconditional constraints applicable at one instance location.
     * Conjunction and alternatives are normalized as sets of bound plans;
     * descending through a member or item transforms this scope independently
     * of the branch currently being evaluated. In particular, a recursive
     * reference can return to an equal scope without retaining a growing path.
     */
    public static final class Scope {
        private enum Op { NONE, UNKNOWN, PLAN, ALL, ANY }
        private static final Scope NONE = new Scope(Op.NONE, null, Collections.emptySet());
        private static final Scope UNKNOWN = new Scope(Op.UNKNOWN, null, Collections.emptySet());
        private final Op op;
        private final SchemaPlan plan;
        private final Set<Scope> children;

        private Scope(Op op, SchemaPlan plan, Set<Scope> children) {
            this.op = op;
            this.plan = plan;
            this.children = children;
        }

        public static Scope of(SchemaPlan plan) {
            SchemaPlan original = plan;
            Set<SchemaPlan> seen = null;
            while (plan != null && !plan.booleanSchema && plan.evaluators.length == 1
                    && plan.evaluators[0] instanceof Evaluator.RefEvaluator) {
                if (seen == null) seen = Collections.newSetFromMap(new IdentityHashMap<>());
                if (!seen.add(plan)) { plan = original; break; }
                plan = ((Evaluator.RefEvaluator) plan.evaluators[0]).plan;
            }
            return plan == null || plan.booleanSchema || Boolean.FALSE.equals(plan.projectionRelevant) ? NONE
                    : new Scope(Op.PLAN, plan, Collections.emptySet());
        }

        /** An unproved variable selector must not be compiled as a fixed scope. */
        public boolean isUnknown() { return this == UNKNOWN; }

        public Projection projection() {
            switch (op) {
                case NONE: return Projection.NONE;
                case UNKNOWN: throw new IllegalStateException("unresolved projection scope");
                case PLAN:
                    Projection prepared = plan.nullabilityProjection;
                    return prepared == null ? prepare(plan) : prepared;
                case ALL: case ANY:
                    Projection result = op == Op.ALL ? Projection.NONE : Projection.ALL;
                    for (Scope child : children) result = op == Op.ALL
                            ? result.or(child.projection()) : result.and(child.projection());
                    return result;
                default: throw new AssertionError(op);
            }
        }

        public Scope member(String name) { return select(new Descend(name, -1)); }

        public Scope item(int index) { return select(new Descend(null, index)); }

        private Scope select(SameInstance<Scope> selector) {
            switch (op) {
                case NONE: case UNKNOWN: return this;
                case PLAN: return selector.visit(plan);
                case ALL: case ANY:
                    Set<Scope> next = new LinkedHashSet<>();
                    for (Scope child : children) next.add(child.select(selector));
                    return combine(op, next);
                default: throw new AssertionError(op);
            }
        }

        /** A suffix can share a predicate only when every possible index has the same scope. */
        public Scope itemsFrom(int start) {
            if (this == UNKNOWN) return UNKNOWN;
            Set<Integer> boundaries = new LinkedHashSet<>();
            Set<SchemaPlan> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            visitPlans(plan -> {
                for (Evaluator e : plan.evaluators) if (e instanceof Evaluator.ItemsEvaluator) {
                    SchemaPlan[] prefix = ((Evaluator.ItemsEvaluator) e).prefixItemsPlans;
                    if (prefix != null) for (int i = start; i <= prefix.length; i++) boundaries.add(i);
                }
            }, seen);
            Scope first = item(start);
            for (int boundary : boundaries) if (!first.equals(item(boundary))) return UNKNOWN;
            return first;
        }

        /** A variable member selection is exact only if its name cannot change the scope. */
        public Scope dynamicMember(Evaluator.PropertiesEvaluator owner, SchemaPlan selected, boolean additional) {
            return select(new DynamicDescend(owner, selected, additional));
        }

        private void visitPlans(java.util.function.Consumer<SchemaPlan> visitor, Set<SchemaPlan> seen) {
            if (op == Op.PLAN) visitPlans(plan, visitor, seen);
            else for (Scope child : children) child.visitPlans(visitor, seen);
        }

        private static void visitPlans(SchemaPlan plan, java.util.function.Consumer<SchemaPlan> visitor,
                                       Set<SchemaPlan> seen) {
            if (plan == null || plan.booleanSchema || !seen.add(plan)) return;
            visitor.accept(plan);
            for (Evaluator e : plan.evaluators) {
                if (e instanceof Evaluator.RefEvaluator) visitPlans(((Evaluator.RefEvaluator) e).plan, visitor, seen);
                else if (e instanceof Evaluator.DynamicRefEvaluator) {
                    Evaluator.DynamicRefEvaluator ref = (Evaluator.DynamicRefEvaluator) e;
                    if (ref.dynamicAnchorName == null) visitPlans(ref.initialPlan, visitor, seen);
                } else if (e instanceof Evaluator.AllOfEvaluator)
                    for (SchemaPlan p : ((Evaluator.AllOfEvaluator) e).allOfPlans) visitPlans(p, visitor, seen);
                else if (e instanceof Evaluator.AnyOfEvaluator)
                    for (SchemaPlan p : ((Evaluator.AnyOfEvaluator) e).anyOfPlans) visitPlans(p, visitor, seen);
                else if (e instanceof Evaluator.OneOfEvaluator)
                    for (SchemaPlan p : ((Evaluator.OneOfEvaluator) e).oneOfPlans) visitPlans(p, visitor, seen);
                else if (e instanceof Evaluator.IfThenElseEvaluator) {
                    Evaluator.IfThenElseEvaluator c = (Evaluator.IfThenElseEvaluator) e;
                    visitPlans(c.thenPlan, visitor, seen);
                    visitPlans(c.elsePlan, visitor, seen);
                }
            }
        }

        private static Scope merge(Op op, Scope a, Scope b) {
            if (a.equals(b)) return a;
            if (a == NONE) return op == Op.ALL ? b : NONE;
            if (b == NONE) return op == Op.ALL ? a : NONE;
            if (a == UNKNOWN || b == UNKNOWN) return UNKNOWN;
            return combine(op, new LinkedHashSet<>(java.util.Arrays.asList(a, b)));
        }

        private static Scope combine(Op op, Set<Scope> scopes) {
            if (op == Op.ANY && scopes.contains(NONE)) return NONE;
            Set<Scope> flattened = new LinkedHashSet<>();
            for (Scope scope : scopes) {
                if (scope == UNKNOWN) return UNKNOWN;
                if (scope == NONE) {
                    if (op == Op.ANY) return NONE;
                } else if (scope.op == op) flattened.addAll(scope.children);
                else flattened.add(scope);
            }
            if (flattened.isEmpty()) return NONE;
            if (flattened.size() == 1) return flattened.iterator().next();
            return new Scope(op, null, flattened);
        }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Scope)) return false;
            Scope s = (Scope) other;
            return op == s.op && plan == s.plan && children.equals(s.children);
        }

        @Override public int hashCode() {
            return 31 * (31 * op.hashCode() + System.identityHashCode(plan)) + children.hashCode();
        }
    }

    /**
     * Returns the sole member whose presence makes an if condition true on
     * object instances, or null for a condition with any other assertion.
     * The false arm cannot observe a present member with this name.
     */
    public static String requiredTrigger(SchemaPlan condition) {
        if (condition == null || condition.booleanSchema) return null;
        String name = null;
        for (Evaluator e : condition.evaluators) {
            if (e instanceof Evaluator.TypeEvaluator) {
                boolean object = false;
                for (String type : ((Evaluator.TypeEvaluator) e).types()) object |= "object".equals(type);
                if (!object) return null;
            } else if (e instanceof Evaluator.RequiredEvaluator) {
                Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) e;
                String[] names = required.required();
                if (name != null || names.length != 1 || !required.dependentRequired().isEmpty()) return null;
                name = names[0];
            } else return null;
        }
        return name;
    }

    /**
     * Shared traversal of bound same-instance assertions. The only difference
     * between asking for absence rules and descending to a child scope is how
     * a local evaluator contributes to the result.
     */
    private abstract static class SameInstance<T> {
        private final Map<SchemaPlan, Boolean> active = new IdentityHashMap<>();

        abstract T none();
        abstract T all(T a, T b);
        abstract T any(T a, T b);
        abstract T local(Evaluator evaluator);
        T cycle() { return none(); }
        T conditional(Evaluator.IfThenElseEvaluator c) {
            return any(visit(c.thenPlan), visit(c.elsePlan));
        }

        T visit(SchemaPlan plan) {
            if (plan == null || plan.booleanSchema) return none();
            if (active.put(plan, Boolean.TRUE) != null) return cycle();
            try {
                T result = none();
                for (Evaluator e : plan.evaluators) result = all(result, check(e));
                return result;
            } finally {
                active.remove(plan);
            }
        }

        T combine(SchemaPlan[] plans, boolean conjunctive) {
            if (plans.length == 0) return none();
            T result = visit(plans[0]);
            for (int i = 1; i < plans.length; i++)
                result = conjunctive ? all(result, visit(plans[i])) : any(result, visit(plans[i]));
            return result;
        }

        private T check(Evaluator e) {
            if (e instanceof Evaluator.RefEvaluator) return visit(((Evaluator.RefEvaluator) e).plan);
            if (e instanceof Evaluator.DynamicRefEvaluator) {
                Evaluator.DynamicRefEvaluator ref = (Evaluator.DynamicRefEvaluator) e;
                return ref.dynamicAnchorName == null ? visit(ref.initialPlan) : none();
            }
            if (e instanceof Evaluator.AllOfEvaluator) return combine(((Evaluator.AllOfEvaluator) e).allOfPlans, true);
            if (e instanceof Evaluator.AnyOfEvaluator) return combine(((Evaluator.AnyOfEvaluator) e).anyOfPlans, false);
            if (e instanceof Evaluator.OneOfEvaluator) return combine(((Evaluator.OneOfEvaluator) e).oneOfPlans, false);
            if (e instanceof Evaluator.IfThenElseEvaluator)
                return conditional((Evaluator.IfThenElseEvaluator) e);
            return local(e);
        }
    }

    private static final class Descend extends SameInstance<Scope> {
        final String name;
        final int index;

        Descend(String name, int index) { this.name = name; this.index = index; }
        @Override Scope none() { return Scope.NONE; }
        @Override Scope all(Scope a, Scope b) { return Scope.merge(Scope.Op.ALL, a, b); }
        @Override Scope any(Scope a, Scope b) { return Scope.merge(Scope.Op.ANY, a, b); }

        @Override Scope conditional(Evaluator.IfThenElseEvaluator c) {
            // When this exact member exists, a required-only condition
            // necessarily selects the true arm. Other names still see both.
            return name != null && name.equals(requiredTrigger(c.ifPlan))
                    ? visit(c.thenPlan) : super.conditional(c);
        }

        @Override Scope local(Evaluator e) {
            if (name == null) {
                if (!(e instanceof Evaluator.ItemsEvaluator)) return Scope.NONE;
                Evaluator.ItemsEvaluator items = (Evaluator.ItemsEvaluator) e;
                return Scope.of(items.prefixItemsPlans != null && index < items.prefixItemsPlans.length
                        ? items.prefixItemsPlans[index] : items.itemsPlan);
            }
            if (!(e instanceof Evaluator.PropertiesEvaluator)) return Scope.NONE;
            Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
            SchemaPlan explicit = p.property(name);
            boolean matched = explicit != null;
            Scope result = Scope.of(explicit);
            if (p.patterns != null) for (int i = 0; i < p.patterns.length; i++) {
                if (p.patterns[i].find(name)) {
                    matched = true;
                    result = all(result, Scope.of(p.patternPlans[i]));
                }
            }
            return matched ? result : Scope.of(p.additionalPropertiesPlan);
        }
    }

    private static final class DynamicDescend extends SameInstance<Scope> {
        final Evaluator.PropertiesEvaluator owner;
        final SchemaPlan selected;
        final boolean additional;

        DynamicDescend(Evaluator.PropertiesEvaluator owner, SchemaPlan selected, boolean additional) {
            this.owner = owner;
            this.selected = selected;
            this.additional = additional;
        }

        @Override Scope none() { return Scope.NONE; }
        @Override Scope all(Scope a, Scope b) { return Scope.merge(Scope.Op.ALL, a, b); }
        @Override Scope any(Scope a, Scope b) { return Scope.merge(Scope.Op.ANY, a, b); }

        @Override Scope local(Evaluator e) {
            if (!(e instanceof Evaluator.PropertiesEvaluator)) return Scope.NONE;
            Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
            if (p == owner) {
                // An additional match excludes all named and pattern matches
                // in its own evaluator. A pattern is unambiguous when
                // overlapping assertions cannot alter its projection scope.
                if (additional && p.additionalPropertiesPlan == selected) return Scope.of(selected);
                if (!additional && p.patternPlans != null) {
                    Scope chosen = Scope.of(selected);
                    boolean found = false;
                    for (SchemaPlan pattern : p.patternPlans) {
                        if (pattern == selected) found = true;
                        else {
                            Scope sibling = Scope.of(pattern);
                            if (sibling != Scope.NONE && !sibling.equals(chosen)) return Scope.UNKNOWN;
                        }
                    }
                    if (found) {
                        for (Map.Entry<String, SchemaPlan> entry : p.properties().entrySet()) {
                            Scope named = Scope.of(entry.getValue());
                            if (named == Scope.NONE || named.equals(chosen)) continue;
                            for (int i = 0; i < p.patternPlans.length; i++)
                                if (p.patternPlans[i] == selected && p.patterns[i].find(entry.getKey()))
                                    return Scope.UNKNOWN;
                        }
                        return chosen;
                    }
                }
            }
            // In a different evaluator only a name-independent selection is
            // known without a concrete key. Otherwise require runtime scope.
            Scope result = Scope.of(p.additionalPropertiesPlan);
            for (SchemaPlan child : p.properties().values())
                if (!result.equals(Scope.of(child))) return Scope.UNKNOWN;
            if (p.patternPlans != null) for (SchemaPlan child : p.patternPlans)
                if (!result.equals(Scope.of(child))) return Scope.UNKNOWN;
            return result;
        }
    }

    // A plan that cannot project at this or any descendant location is the
    // identity of conjunction, regardless of its ordinary validation checks.
    // Cycles are conservatively relevant until proven otherwise.
    static boolean prepareRelevant(SchemaPlan plan) {
        return new ProjectionPotential().visit(plan);
    }

    private static final class ProjectionPotential extends SameInstance<Boolean> {
        @Override Boolean none() { return false; }
        @Override Boolean cycle() { return true; }
        @Override Boolean all(Boolean a, Boolean b) { return a || b; }
        @Override Boolean any(Boolean a, Boolean b) { return a && b; }

        @Override Boolean conditional(Evaluator.IfThenElseEvaluator c) {
            // The exact trigger can retain a projection from the true arm
            // alone. This is only a relevance prefilter: PropertyAnalysis and
            // Descend still prove the actual name and member scope.
            return visit(c.thenPlan) && (requiredTrigger(c.ifPlan) != null || visit(c.elsePlan));
        }

        @Override Boolean visit(SchemaPlan plan) {
            if (plan != null && plan.projectionRelevant != null) return plan.projectionRelevant;
            return super.visit(plan);
        }

        private boolean member(SchemaPlan plan) {
            return !isNullable(plan) || visit(plan);
        }

        @Override Boolean local(Evaluator e) {
            if (e instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
                for (SchemaPlan child : p.properties().values()) if (member(child)) return true;
                if (p.patternPlans != null) for (SchemaPlan child : p.patternPlans) if (member(child)) return true;
                return member(p.additionalPropertiesPlan);
            }
            if (e instanceof Evaluator.ItemsEvaluator) {
                Evaluator.ItemsEvaluator items = (Evaluator.ItemsEvaluator) e;
                if (items.prefixItemsPlans != null)
                    for (SchemaPlan child : items.prefixItemsPlans) if (visit(child)) return true;
                return visit(items.itemsPlan);
            }
            return false;
        }
    }

    private static final class PropertyAnalysis extends SameInstance<Projection> {
        @Override Projection none() { return Projection.NONE; }
        @Override Projection all(Projection a, Projection b) { return a.or(b); }
        @Override Projection any(Projection a, Projection b) { return a.and(b); }

        @Override Projection conditional(Evaluator.IfThenElseEvaluator c) {
            Projection yes = visit(c.thenPlan);
            Projection no = visit(c.elsePlan);
            String trigger = requiredTrigger(c.ifPlan);
            // The false arm admits absence, not a present null, for this
            // one member. Do not intersect its value nullability with that arm.
            if (trigger != null) no = no.or(Projection.names(Collections.singleton(trigger)));
            return yes.and(no);
        }

        @Override Projection local(Evaluator e) {
            if (!(e instanceof Evaluator.PropertiesEvaluator)) return Projection.NONE;
            Evaluator.PropertiesEvaluator p = (Evaluator.PropertiesEvaluator) e;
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
            return isNullable(p.additionalPropertiesPlan) ? result : result.or(covered.complement());
        }
    }

    private static org.sjf4j.meta.PojoInfo declaredPojo(Object node) {
        if (node == null || node instanceof Map || node.getClass() == org.sjf4j.JsonObject.class) return null;
        org.sjf4j.NodeKind kind = org.sjf4j.NodeKind.of(node);
        if (kind != org.sjf4j.NodeKind.OBJECT_JOJO && kind != org.sjf4j.NodeKind.OBJECT_POJO) return null;
        return org.sjf4j.meta.TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
    }

    /** Presence for a name already proved non-nullable by the shared projection. */
    public static boolean containsProjectedProperty(Object node, String name) {
        if (node instanceof java.util.Optional) node = org.sjf4j.util.Optionals.unwrapAll(node);
        if (node instanceof Map) return ((Map<?, ?>) node).containsKey(name);
        if (node != null && node.getClass() == org.sjf4j.JsonObject.class)
            return ((org.sjf4j.JsonObject) node).containsKey(name);
        org.sjf4j.meta.PojoInfo pojo = declaredPojo(node);
        if (pojo != null) for (org.sjf4j.meta.PropertyInfo property : pojo.gettableProperties)
            if (property.name.equals(name)) return property.invokeGetter(node) != null;
        return org.sjf4j.node.NodeWalker.containsInObject(node, name);
    }

    /** Only declared, physically null members can be removed; explicit tree nulls remain present. */
    public static Set<String> missingDeclaredProperties(Object node, Predicate<String> projection) {
        if (node instanceof java.util.Optional) node = org.sjf4j.util.Optionals.unwrapAll(node);
        org.sjf4j.meta.PojoInfo pojo = declaredPojo(node);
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
