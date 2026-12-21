package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaNullability;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Representation constraints at one instance location. Conjunction intersects
 * type possibilities, alternatives union them; neither selects a schema branch.
 * The normalized graph key is independent of the path used to reach it.
 */
final class ModelScope {
    enum Op { ANY, NEVER, UNKNOWN, PLAN, ALL, ALTERNATIVES }

    static final ModelScope ANY = new ModelScope(Op.ANY, null, Collections.emptySet());
    static final ModelScope NEVER = new ModelScope(Op.NEVER, null, Collections.emptySet());
    static final ModelScope UNKNOWN = new ModelScope(Op.UNKNOWN, null, Collections.emptySet());
    // Bound pathological alternating recursive expressions, not schema depth.
    private static final int MAX_COMPOSITION_DEPTH = 24;

    final Op op;
    final SchemaPlan plan;
    final Set<ModelScope> children;
    private final int depth;

    private ModelScope(Op op, SchemaPlan plan, Set<ModelScope> children) {
        this.op = op;
        this.plan = plan;
        this.children = children;
        int depth = 0;
        for (ModelScope child : children) depth = Math.max(depth, child.depth + 1);
        this.depth = depth;
    }

    static ModelScope of(SchemaPlan plan) {
        if (plan == null) return ANY;
        SchemaPlan target = ModelPlanner.staticTarget(plan);
        if (target == null) return UNKNOWN;
        if (target.schema() instanceof BooleanSchema)
            return ((BooleanSchema) target.schema()).booleanValue() ? ANY : NEVER;
        return new ModelScope(Op.PLAN, target, Collections.emptySet());
    }

    /** No unconditional value assertions (including annotation-only schemas). */
    boolean isUnconstrained() {
        return op == Op.ANY || op == Op.PLAN && plan.evaluators().length == 0;
    }

    int types() {
        switch (op) {
            case ANY: case UNKNOWN: return ModelShape.ANY;
            case NEVER: return 0;
            case PLAN: return ModelShape.types(plan);
            case ALL: case ALTERNATIVES:
                int types = op == Op.ALL ? ModelShape.ANY : 0;
                for (ModelScope child : children) {
                    if (op == Op.ALL) types &= child.types();
                    else types |= child.types();
                }
                return types;
            default: throw new AssertionError(op);
        }
    }

    ModelScope member(String name) { return new Descend(name).select(this); }

    ModelScope item() { return new Descend(null).select(this); }

    private static ModelScope merge(Op op, ModelScope a, ModelScope b) {
        if (a.equals(b)) return a;
        if (a == UNKNOWN || b == UNKNOWN) return UNKNOWN;
        if (op == Op.ALL) {
            if (a == NEVER || b == NEVER) return NEVER;
            if (a == ANY) return b;
            if (b == ANY) return a;
        } else {
            if (a == ANY || b == ANY) return ANY;
            if (a == NEVER) return b;
            if (b == NEVER) return a;
        }
        Set<ModelScope> children = new LinkedHashSet<>();
        if (a.op == op) children.addAll(a.children);
        else children.add(a);
        if (b.op == op) children.addAll(b.children);
        else children.add(b);
        if (children.size() == 1) return children.iterator().next();
        ModelScope result = new ModelScope(op, null, Collections.unmodifiableSet(children));
        return result.depth > MAX_COMPOSITION_DEPTH ? UNKNOWN : result;
    }

    private static final class Descend {
        private final String name;
        private final Map<SchemaPlan, ModelScope> cached = new IdentityHashMap<>();
        private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

        Descend(String name) { this.name = name; }

        ModelScope select(ModelScope scope) {
            switch (scope.op) {
                case ANY: case NEVER: case UNKNOWN: return scope;
                case PLAN: return visit(scope.plan);
                case ALL: case ALTERNATIVES:
                    ModelScope result = scope.op == Op.ALL ? ANY : NEVER;
                    for (ModelScope child : scope.children) result = merge(scope.op, result, select(child));
                    return result;
                default: throw new AssertionError(scope.op);
            }
        }

        private ModelScope visit(SchemaPlan schema) {
            ModelScope scope = of(schema);
            if (scope.op != Op.PLAN) return scope;
            schema = scope.plan;
            ModelScope before = cached.get(schema);
            if (before != null) return before;
            if (!active.add(schema)) return UNKNOWN;
            ModelScope result = ANY;
            for (Evaluator e : schema.evaluators()) {
                ModelScope next = ANY;
                if (e instanceof Evaluator.RefEvaluator) {
                    next = visit(((Evaluator.RefEvaluator) e).target());
                } else if (e instanceof Evaluator.AllOfEvaluator) {
                    next = branches(Op.ALL, ((Evaluator.AllOfEvaluator) e).plans());
                } else if (e instanceof Evaluator.AnyOfEvaluator) {
                    next = branches(Op.ALTERNATIVES, ((Evaluator.AnyOfEvaluator) e).plans());
                } else if (e instanceof Evaluator.OneOfEvaluator) {
                    next = branches(Op.ALTERNATIVES, ((Evaluator.OneOfEvaluator) e).plans());
                } else if (e instanceof Evaluator.IfThenElseEvaluator) {
                    Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) e;
                    if (name != null && name.equals(SchemaNullability.requiredTrigger(conditional.ifPlan())))
                        next = visit(conditional.thenPlan());
                    else if (conditional.thenPlan() != null && conditional.elsePlan() != null)
                        next = merge(Op.ALTERNATIVES, visit(conditional.thenPlan()), visit(conditional.elsePlan()));
                } else if (name != null && e instanceof Evaluator.PropertiesEvaluator) {
                    Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) e;
                    SchemaPlan member = properties.property(name);
                    boolean matched = member != null;
                    boolean unknownPattern = false;
                    next = of(member);
                    for (Map.Entry<String, SchemaPlan> pattern : properties.patternProperties().entrySet()) {
                        Boolean matches = ModelExtensions.literalMatch(pattern.getKey(), name);
                        if (matches == null) unknownPattern = true;
                        else if (matches) {
                            matched = true;
                            next = merge(Op.ALL, next, of(pattern.getValue()));
                        }
                    }
                    if (!matched && !unknownPattern) next = of(properties.additionalPropertiesPlan());
                } else if (name == null && e instanceof Evaluator.ItemsEvaluator) {
                    Evaluator.ItemsEvaluator items = (Evaluator.ItemsEvaluator) e;
                    if (items.prefixItemsPlans().length != 0) next = UNKNOWN;
                    else next = of(items.itemsPlan());
                }
                result = merge(Op.ALL, result, next);
            }
            active.remove(schema);
            cached.put(schema, result);
            return result;
        }

        private ModelScope branches(Op op, SchemaPlan[] plans) {
            ModelScope result = op == Op.ALL ? ANY : NEVER;
            for (SchemaPlan branch : plans) result = merge(op, result, visit(branch));
            return result;
        }
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ModelScope)) return false;
        ModelScope scope = (ModelScope) other;
        return op == scope.op && plan == scope.plan && children.equals(scope.children);
    }

    @Override public int hashCode() {
        return 31 * (31 * op.hashCode() + System.identityHashCode(plan)) + children.hashCode();
    }
}
