package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
    final List<SchemaCheck> checks;
    boolean helper;
    boolean usesReferences;
    final Map<SchemaCheck, ObjectPredicate> objects = new LinkedHashMap<>();
    final Map<SchemaCheck, SchemaCheck.ArrayCheck> arrays = new LinkedHashMap<>();
    final Map<String, InputPredicatePlan> members = new LinkedHashMap<>();
    InputSelectorPlan selectors;
    final List<InputPredicatePlan> positions = new ArrayList<>();

    private InputPredicatePlan(List<SchemaCheck> checks) {
        this.checks = new ArrayList<>(new LinkedHashSet<>(checks));
    }

    static InputPredicatePlan project(List<SchemaCheck> checks) {
        Graph graph = new Graph();
        InputPredicatePlan plan = graph.project(checks);
        if (plan != null) plan.usesReferences = graph.usesReferences;
        return plan;
    }

    /** Memoize the set of independent verdicts, not a reference URI or traversal order. */
    private static final class Graph {
        private final Map<Set<SchemaCheck>, InputPredicatePlan> plans = new HashMap<>();
        private final Set<InputPredicatePlan> active = new HashSet<>();
        private final Set<SchemaCheck.ReferenceCheck> checkedReferences = new HashSet<>();
        private boolean usesReferences;

        InputPredicatePlan project(List<SchemaCheck> checks) {
            Set<SchemaCheck> key = new LinkedHashSet<>(checks);
            InputPredicatePlan plan = plans.get(key);
            if (plan != null) {
                if (active.contains(plan)) plan.helper = true;
                return plan;
            }
            plan = new InputPredicatePlan(checks);
            // Bind the node before descending into child values, after the
            // same-instance closure is checked. A back edge can only consume
            // a child through properties/items/selectors.
            for (SchemaCheck check : plan.checks) if (!plan.collect(check, this)) return null;
            plans.put(key, plan);
            active.add(plan);
            boolean selectors = plan.objects.values().stream().anyMatch(predicate -> predicate.hasSelectors()
                    || !predicate.patterns.isEmpty()
                    || predicate.closed.stream().anyMatch(scope -> !scope.patternProperties.isEmpty()));
            if (selectors) {
                plan.selectors = InputSelectorPlan.project(Collections.emptyList(), plan.objects.values(), this::project);
                if (plan.selectors == null) return null;
            } else {
                Map<String, List<SchemaCheck>> selected = new LinkedHashMap<>();
                for (ObjectPredicate predicate : plan.objects.values()) {
                    for (SchemaCheck.PropertyCheck property : predicate.values)
                        selected.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(property.check);
                }
                for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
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
                    List<SchemaCheck> elements = new ArrayList<>();
                    for (SchemaCheck.ArrayCheck array : plan.arrays.values()) {
                        SchemaCheck item = itemAt(array, i);
                        if (item != null) elements.add(item);
                        if (array.contains != null) elements.add(array.contains);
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

    private boolean collect(SchemaCheck check, Graph graph) {
        if (ObjectPredicate.scalar(check)) return true;
        switch (check.kind) {
            case REFERENCE:
                SchemaCheck.ReferenceCheck reference = (SchemaCheck.ReferenceCheck) check;
                if (reference.target == null) return false;
                if (graph.checkedReferences.add(reference)
                        && InputSchemaPlan.sameInstance(reference.target, new IdentityHashMap<>())) return false;
                graph.usesReferences = true;
                return collect(reference.target, graph);
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                if (guard.value.externalAdapter != null) return false;
                if (guard.child.kind == SchemaCheck.Kind.OBJECT) {
                    if (objects.containsKey(check)) return true;
                    ObjectPredicate predicate = ObjectPredicate.of(check, true);
                    // Do not eagerly run regex/format, runtime coverage or
                    // other potentially throwing probes of unselected arms.
                    if (predicate == null) return false;
                    objects.put(check, predicate);
                    return true;
                }
                if (guard.child.kind == SchemaCheck.Kind.ARRAY) {
                    SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) guard.child;
                    if (array.uniqueItems) return false;
                    arrays.putIfAbsent(check, array);
                    return true;
                }
                return false;
            case ALL: case ALL_OF: case ANY_OF: case GENERIC_ONE_OF: case NOT:
                for (SchemaCheck child : ObjectPredicate.children(check)) if (!collect(child, graph)) return false;
                return true;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck conditional = (SchemaCheck.ConditionalCheck) check;
                return collect(conditional.condition, graph)
                        && (conditional.thenCheck == null || collect(conditional.thenCheck, graph))
                        && (conditional.elseCheck == null || collect(conditional.elseCheck, graph));
            default:
                return false;
        }
    }

    /** A null shape denotes a scalar already read by the caller. */
    static String verdict(SchemaCheck check, JsonType shape, Function<SchemaCheck, String> scalar,
                          Map<SchemaCheck, String> guards) {
        if (check == null || check.kind == SchemaCheck.Kind.PASS) return "true";
        if (check.kind == SchemaCheck.Kind.REJECT) return "false";
        if (shape == null && ObjectPredicate.scalar(check)) return scalar.apply(check);
        switch (check.kind) {
            case REFERENCE:
                return verdict(((SchemaCheck.ReferenceCheck) check).target, shape, scalar, guards);
            case TYPE:
                return Boolean.toString(((SchemaCheck.TypeCheck) check).types.contains(shape == JsonType.OBJECT
                        ? "object" : "array"));
            case LITERAL:
                // Only scalar literals are admitted.
                return "false";
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                return shape != null && shape.name().equals(guard.jsonType) ? guards.get(check) : "true";
            case NOT:
                return "!(" + verdict(ObjectPredicate.children(check).get(0), shape, scalar, guards) + ")";
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return "(" + verdict(c.condition, shape, scalar, guards) + " ? "
                        + verdict(c.thenCheck, shape, scalar, guards) + " : "
                        + verdict(c.elseCheck, shape, scalar, guards) + ")";
            default:
                boolean one = check.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                boolean any = check.kind == SchemaCheck.Kind.ANY_OF;
                StringJoiner terms = new StringJoiner(one ? " + " : any ? " || " : " && ");
                for (SchemaCheck child : ObjectPredicate.children(check)) {
                    String term = verdict(child, shape, scalar, guards);
                    terms.add(one ? "(" + term + " ? 1 : 0)" : term);
                }
                if (terms.length() == 0) return Boolean.toString(!one && !any);
                return "(" + terms + (one ? " == 1" : "") + ")";
        }
    }
}
