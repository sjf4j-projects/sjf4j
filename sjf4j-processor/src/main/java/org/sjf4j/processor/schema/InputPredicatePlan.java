package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/**
 * Independent, side-effect-free predicates over one pending value. Unlike a
 * conjunction, every result must be available after the value is consumed,
 * including failures. Static reference edges share a finite plan graph; only
 * instance-descending recursion is admitted. Unproved assertions retain
 * their deferred member boundary.
 */
final class InputPredicatePlan {
    /** A check's observation semantics are part of its identity. */
    static final class Probe {
        final SchemaCheck check;
        final boolean ordinary;

        Probe(SchemaCheck check, boolean ordinary) {
            this.check = check;
            // Scalar and branch alternatives do not have ordinary member
            // occurrences of their own. Their result can be shared.
            this.ordinary = ordinary && !ObjectPredicate.scalar(check)
                    && check.kind != SchemaCheck.Kind.ANY_OF && check.kind != SchemaCheck.Kind.GENERIC_ONE_OF
                    && check.kind != SchemaCheck.Kind.NOT && check.kind != SchemaCheck.Kind.IF_THEN_ELSE;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Probe)) return false;
            Probe probe = (Probe) other;
            return check == probe.check && ordinary == probe.ordinary;
        }
        @Override public int hashCode() {
            return 31 * System.identityHashCode(check) + (ordinary ? 1 : 0);
        }
    }

    final List<Probe> checks;
    boolean helper;
    boolean usesReferences;
    final Map<Probe, ObjectPredicate> objects = new LinkedHashMap<>();
    final Map<Probe, SchemaCheck.ArrayCheck> arrays = new LinkedHashMap<>();
    final Map<String, InputPredicatePlan> members = new LinkedHashMap<>();
    InputSelectorPlan selectors;
    final List<InputPredicatePlan> positions = new ArrayList<>();

    private InputPredicatePlan(List<Probe> checks) {
        this.checks = new ArrayList<>(new LinkedHashSet<>(checks));
    }

    static InputPredicatePlan project(List<Probe> checks) {
        Graph graph = new Graph();
        InputPredicatePlan plan = graph.project(checks);
        if (plan != null) plan.usesReferences = graph.usesReferences;
        return plan;
    }

    /** Memoize the set of independent verdicts, not a reference URI or traversal order. */
    private static final class Graph {
        private final Map<Set<Probe>, InputPredicatePlan> plans = new HashMap<>();
        private final Set<InputPredicatePlan> active = new HashSet<>();
        private boolean usesReferences;

        InputPredicatePlan project(List<Probe> checks) {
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
            for (Probe probe : plan.checks) if (!plan.collect(probe, this)) return null;
            plans.put(key, plan);
            active.add(plan);
            boolean selectors = plan.objects.keySet().stream().anyMatch(probe -> probe.ordinary)
                    || plan.objects.values().stream().anyMatch(predicate -> predicate.hasSelectors()
                    || !predicate.patterns.isEmpty()
                    || predicate.closed.stream().anyMatch(scope -> !scope.patternProperties.isEmpty()));
            if (selectors) {
                Map<ObjectPredicate, Boolean> modes = new LinkedHashMap<>();
                plan.objects.forEach((probe, predicate) -> modes.put(predicate, probe.ordinary));
                plan.selectors = InputSelectorPlan.project(Collections.emptyList(), modes, this::project);
                if (plan.selectors == null) return null;
            } else {
                Map<String, List<Probe>> selected = new LinkedHashMap<>();
                for (ObjectPredicate predicate : plan.objects.values()) {
                    for (SchemaCheck.PropertyCheck property : predicate.values)
                        selected.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(new Probe(property.check, false));
                }
                for (Map.Entry<String, List<Probe>> entry : selected.entrySet()) {
                    InputPredicatePlan child = project(entry.getValue());
                    if (child == null) return null;
                    if (child.structural()) plan.members.put(entry.getKey(), child);
                }
            }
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
                    if (element == null) return null;
                    plan.positions.add(element);
                }
            }
            active.remove(plan);
            return plan;
        }
    }

    boolean structural() {
        return !objects.isEmpty() || !arrays.isEmpty();
    }

    static SchemaCheck itemAt(SchemaCheck.ArrayCheck array, int index) {
        return index < array.prefixItems.size() ? array.prefixItems.get(index) : array.items;
    }

    private boolean collect(Probe probe, Graph graph) {
        SchemaCheck check = probe.check;
        if (ObjectPredicate.scalar(check)) return true;
        switch (check.kind) {
            case REFERENCE:
                SchemaCheck.ReferenceCheck reference = (SchemaCheck.ReferenceCheck) check;
                if (reference.target == null) return false;
                graph.usesReferences = true;
                return collect(new Probe(reference.target, probe.ordinary), graph);
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                if (guard.value.externalAdapter != null) return false;
                if (guard.child.kind == SchemaCheck.Kind.OBJECT) {
                    if (objects.containsKey(probe)) return true;
                    ObjectPredicate predicate = ObjectPredicate.of(check, true);
                    // Do not eagerly run regex/format, runtime coverage or
                    // other potentially throwing probes of unselected arms.
                    if (predicate == null) return false;
                    objects.put(probe, predicate);
                    return true;
                }
                if (guard.child.kind == SchemaCheck.Kind.ARRAY) {
                    SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) guard.child;
                    if (array.uniqueItems) return false;
                    arrays.putIfAbsent(probe, array);
                    return true;
                }
                return false;
            case ALL: case ALL_OF: case ANY_OF: case GENERIC_ONE_OF: case NOT:
                for (SchemaCheck child : ObjectPredicate.children(check)) if (!collect(new Probe(child, probe.ordinary), graph)) return false;
                return true;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck conditional = (SchemaCheck.ConditionalCheck) check;
                return collect(new Probe(conditional.condition, false), graph)
                        && (conditional.thenCheck == null || collect(new Probe(conditional.thenCheck, false), graph))
                        && (conditional.elseCheck == null || collect(new Probe(conditional.elseCheck, false), graph));
            default:
                return false;
        }
    }

    /** A null shape denotes a scalar already read by the caller. */
    static String verdict(Probe probe, JsonType shape, Function<SchemaCheck, String> scalar,
                          Map<Probe, String> guards) {
        SchemaCheck check = probe == null ? null : probe.check;
        if (check == null || check.kind == SchemaCheck.Kind.PASS) return "true";
        if (check.kind == SchemaCheck.Kind.REJECT) return "false";
        if (shape == null && ObjectPredicate.scalar(check)) return scalar.apply(check);
        switch (check.kind) {
            case REFERENCE:
                return verdict(new Probe(((SchemaCheck.ReferenceCheck) check).target, probe.ordinary), shape, scalar, guards);
            case TYPE:
                return Boolean.toString(((SchemaCheck.TypeCheck) check).types.contains(shape == JsonType.OBJECT
                        ? "object" : "array"));
            case LITERAL:
                // Only scalar literals are admitted.
                return "false";
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                return shape != null && shape.name().equals(guard.jsonType) ? guards.get(probe) : "true";
            case NOT:
                return "!(" + verdict(new Probe(ObjectPredicate.children(check).get(0), false), shape, scalar, guards) + ")";
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return "(" + verdict(new Probe(c.condition, false), shape, scalar, guards) + " ? "
                        + verdict(c.thenCheck == null ? null : new Probe(c.thenCheck, false), shape, scalar, guards) + " : "
                        + verdict(c.elseCheck == null ? null : new Probe(c.elseCheck, false), shape, scalar, guards) + ")";
            default:
                boolean one = check.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                boolean any = check.kind == SchemaCheck.Kind.ANY_OF;
                StringJoiner terms = new StringJoiner(one ? " + " : any ? " || " : " && ");
                for (SchemaCheck child : ObjectPredicate.children(check)) {
                    String term = verdict(new Probe(child, probe.ordinary), shape, scalar, guards);
                    terms.add(one ? "(" + term + " ? 1 : 0)" : term);
                }
                if (terms.length() == 0) return Boolean.toString(!one && !any);
                return "(" + terms + (one ? " == 1" : "") + ")";
        }
    }
}
