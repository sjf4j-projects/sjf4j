package org.sjf4j.processor.schema;

import org.sjf4j.processor.schema.InputPredicatePlan.Probe;
import org.sjf4j.processor.schema.InputSelectorPlan.Scope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.sjf4j.processor.schema.InputPredicatePlan.itemAt;

/** Builds a finite projection graph for independent verdicts over one pending value. */
final class InputPredicateCompiler {
    static InputPredicatePlan compile(List<Probe> checks) {
        return new InputPredicateCompiler().project(checks);
    }

    /** Admit a projection as a replacement for a recursive materialization boundary. */
    static InputPredicatePlan compileReferenceProjection(List<Probe> checks) {
        InputPredicateCompiler compiler = new InputPredicateCompiler();
        InputPredicatePlan plan = compiler.project(checks);
        return plan != null && compiler.usesReferences && plan.structural() ? plan : null;
    }

    // Memoize the set of independent verdicts, not a reference URI or traversal order.
    private final Map<Set<Probe>, InputPredicatePlan> plans = new HashMap<>();
    private final Set<InputPredicatePlan> active = new HashSet<>();
    private boolean usesReferences;

    private InputPredicateCompiler() {
    }

    private InputPredicatePlan project(List<Probe> checks) {
        Set<Probe> key = new LinkedHashSet<>(checks);
        InputPredicatePlan plan = plans.get(key);
        if (plan != null) {
            if (active.contains(plan)) plan.helper = true;
            return plan;
        }
        plan = new InputPredicatePlan(checks);
        // Bind the node before descending into child values, after the
        // same-instance closure is checked. A back edge can only consume
        // a child through properties/items/selectors.
        for (Probe probe : plan.checks) if (!collect(plan, probe)) return null;
        plans.put(key, plan);
        active.add(plan);
        if (!projectObject(plan) || !projectArray(plan)) return null;
        active.remove(plan);
        return plan;
    }

    private boolean projectObject(InputPredicatePlan plan) {
        boolean selectors = plan.objects.keySet().stream().anyMatch(probe -> probe.ordinary)
                || plan.objects.values().stream().anyMatch(predicate -> predicate.hasSelectors()
                || !predicate.patterns.isEmpty()
                || predicate.closed.stream().anyMatch(scope -> !scope.patternProperties.isEmpty()));
        if (selectors) {
            Map<ObjectPredicate, Boolean> modes = new LinkedHashMap<>();
            plan.objects.forEach((probe, predicate) -> modes.put(predicate, probe.ordinary));
            plan.selectors = selectors(Collections.emptyList(), modes);
            if (plan.selectors == null) return false;
        } else {
            Map<String, List<Probe>> selected = new LinkedHashMap<>();
            for (ObjectPredicate predicate : plan.objects.values()) {
                for (SchemaCheck.PropertyCheck property : predicate.values)
                    selected.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(new Probe(property.check, false));
            }
            for (Map.Entry<String, List<Probe>> entry : selected.entrySet()) {
                InputPredicatePlan child = project(entry.getValue());
                if (child == null) return false;
                if (child.structural()) plan.members.put(entry.getKey(), child);
            }
        }
        return true;
    }

    private boolean projectArray(InputPredicatePlan plan) {
        if (!plan.arrays.isEmpty()) {
            int prefixes = 0;
            for (SchemaCheck.ArrayCheck array : plan.arrays.values())
                prefixes = Math.max(prefixes, array.prefixItems.size());
            for (int i = 0; i <= prefixes; i++) {
                List<Probe> elements = new ArrayList<>();
                for (Map.Entry<Probe, SchemaCheck.ArrayCheck> entry : plan.arrays.entrySet()) {
                    SchemaCheck.ArrayCheck array = entry.getValue();
                    SchemaCheck item = itemAt(array, i);
                    if (item != null) elements.add(new Probe(item, entry.getKey().ordinary));
                    if (array.contains != null) elements.add(new Probe(array.contains, false));
                }
                InputPredicatePlan element = project(elements);
                if (element == null) return false;
                plan.positions.add(element);
            }
        }
        return true;
    }

    private boolean collect(InputPredicatePlan plan, Probe probe) {
        SchemaCheck check = probe.check;
        if (InputPredicatePlan.scalarOrShape(check)) return true;
        switch (check.kind) {
            case REFERENCE:
                SchemaCheck.ReferenceCheck reference = (SchemaCheck.ReferenceCheck) check;
                if (reference.target == null) return false;
                usesReferences = true;
                return collect(plan, new Probe(reference.target, probe.ordinary));
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                if (guard.value.externalAdapter != null) return false;
                if (guard.child.kind == SchemaCheck.Kind.OBJECT) {
                    if (plan.objects.containsKey(probe)) return true;
                    ObjectPredicate predicate = ObjectPredicate.of(check, true);
                    // Do not eagerly run regex/format, runtime coverage or
                    // other potentially throwing probes of unselected arms.
                    if (predicate == null) return false;
                    plan.objects.put(probe, predicate);
                    return true;
                }
                if (guard.child.kind == SchemaCheck.Kind.ARRAY) {
                    SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) guard.child;
                    if (array.uniqueItems) return false;
                    plan.arrays.putIfAbsent(probe, array);
                    return true;
                }
                return false;
            case ALL: case ALL_OF: case ANY_OF: case GENERIC_ONE_OF: case NOT:
                for (SchemaCheck child : SchemaCheck.logicalChildren(check)) if (!collect(plan, new Probe(child, probe.ordinary))) return false;
                return true;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck conditional = (SchemaCheck.ConditionalCheck) check;
                return collect(plan, new Probe(conditional.condition, false))
                        && (conditional.thenCheck == null || collect(plan, new Probe(conditional.thenCheck, false)))
                        && (conditional.elseCheck == null || collect(plan, new Probe(conditional.elseCheck, false)));
            default:
                return false;
        }
    }

    static InputSelectorPlan compileSelectors(List<SchemaCheck.ObjectCheck> ordinary, Iterable<ObjectPredicate> predicates) {
        Map<ObjectPredicate, Boolean> modes = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) modes.put(predicate, false);
        return new InputPredicateCompiler().selectors(ordinary, modes);
    }

    private InputSelectorPlan selectors(List<SchemaCheck.ObjectCheck> ordinary, Map<ObjectPredicate, Boolean> modes) {
        Set<Scope> scopes = new LinkedHashSet<>();
        for (SchemaCheck.ObjectCheck object : ordinary) scopes.add(new Scope(object, true));
        modes.forEach((predicate, mode) -> {
            for (SchemaCheck.ObjectCheck scope : predicate.scopes) scopes.add(InputSelectorPlan.scope(predicate, scope, mode));
        });
        List<Probe> checks = new ArrayList<>();
        for (Scope scope : scopes) {
            for (SchemaCheck.PropertyCheck property : scope.check.properties) add(checks, property.check, scope.ordinary);
            for (SchemaCheck.PatternProperty pattern : scope.check.patternProperties) add(checks, pattern.check, scope.ordinary);
            add(checks, scope.check.additionalPropertiesCheck, scope.ordinary);
        }
        InputPredicatePlan value = project(checks);
        return value == null ? null : new InputSelectorPlan(scopes, value, modes);
    }

    private static void add(List<Probe> checks, SchemaCheck check, boolean ordinary) {
        if (check != null && check.kind != SchemaCheck.Kind.PASS) checks.add(new Probe(check, ordinary));
    }
}
