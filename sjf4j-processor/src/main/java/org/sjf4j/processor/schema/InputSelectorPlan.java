package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Compile-time union of member predicates with independently scoped name selection. */
final class InputSelectorPlan {
    static final class Scope {
        final SchemaCheck.ObjectCheck check;
        final boolean ordinary;

        Scope(SchemaCheck.ObjectCheck check, boolean ordinary) {
            this.check = check;
            this.ordinary = ordinary;
        }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Scope)) return false;
            Scope scope = (Scope) other;
            return check == scope.check && ordinary == scope.ordinary;
        }
        @Override public int hashCode() {
            return 31 * System.identityHashCode(check) + (ordinary ? 1 : 0);
        }
    }

    final Set<Scope> scopes;
    final InputPredicatePlan value;
    final Map<ObjectPredicate, Boolean> modes;

    private InputSelectorPlan(Set<Scope> scopes, InputPredicatePlan value, Map<ObjectPredicate, Boolean> modes) {
        this.scopes = scopes;
        this.value = value;
        this.modes = modes;
    }

    static InputSelectorPlan project(List<SchemaCheck.ObjectCheck> ordinary, Iterable<ObjectPredicate> predicates) {
        Map<ObjectPredicate, Boolean> modes = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) modes.put(predicate, false);
        return project(ordinary, modes, InputPredicatePlan::project);
    }

    static InputSelectorPlan project(List<SchemaCheck.ObjectCheck> ordinary, Map<ObjectPredicate, Boolean> modes,
                                     Function<List<InputPredicatePlan.Probe>, InputPredicatePlan> project) {
        Set<Scope> scopes = new LinkedHashSet<>();
        for (SchemaCheck.ObjectCheck object : ordinary) scopes.add(new Scope(object, true));
        modes.forEach((predicate, mode) -> {
            for (SchemaCheck.ObjectCheck scope : predicate.scopes) scopes.add(scope(predicate, scope, mode));
        });
        List<InputPredicatePlan.Probe> checks = new ArrayList<>();
        for (Scope scope : scopes) {
            for (SchemaCheck.PropertyCheck property : scope.check.properties) add(checks, property.check, scope.ordinary);
            for (SchemaCheck.PatternProperty pattern : scope.check.patternProperties) add(checks, pattern.check, scope.ordinary);
            add(checks, scope.check.additionalPropertiesCheck, scope.ordinary);
        }
        InputPredicatePlan value = project.apply(checks);
        return value == null ? null : new InputSelectorPlan(scopes, value, modes);
    }

    // A dependent schema is a separate predicate even inside an ordinary object.
    private static Scope scope(ObjectPredicate predicate, SchemaCheck.ObjectCheck scope, boolean ordinary) {
        return new Scope(scope, ordinary && predicate.check.kind == SchemaCheck.Kind.SHAPE_GUARD
                && ((SchemaCheck.ShapeGuard) predicate.check).child == scope);
    }

    Scope scope(ObjectPredicate predicate, SchemaCheck.ObjectCheck scope) {
        return scope(predicate, scope, modes.get(predicate));
    }

    private static void add(List<InputPredicatePlan.Probe> checks, SchemaCheck check, boolean ordinary) {
        if (check != null && check.kind != SchemaCheck.Kind.PASS) checks.add(new InputPredicatePlan.Probe(check, ordinary));
    }
}
