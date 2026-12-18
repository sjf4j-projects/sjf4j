package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Compile-time union of member predicates with independently scoped name selection. */
final class InputSelectorPlan {
    final Set<SchemaCheck.ObjectCheck> scopes;
    final InputPredicatePlan value;

    private InputSelectorPlan(Set<SchemaCheck.ObjectCheck> scopes, InputPredicatePlan value) {
        this.scopes = scopes;
        this.value = value;
    }

    static InputSelectorPlan project(List<SchemaCheck.ObjectCheck> ordinary, Iterable<ObjectPredicate> predicates) {
        return project(ordinary, predicates, InputPredicatePlan::project);
    }

    static InputSelectorPlan project(List<SchemaCheck.ObjectCheck> ordinary, Iterable<ObjectPredicate> predicates,
                                     Function<List<SchemaCheck>, InputPredicatePlan> project) {
        Set<SchemaCheck.ObjectCheck> scopes = new LinkedHashSet<>(ordinary);
        for (ObjectPredicate predicate : predicates) scopes.addAll(predicate.scopes);
        List<SchemaCheck> checks = new ArrayList<>();
        for (SchemaCheck.ObjectCheck scope : scopes) {
            for (SchemaCheck.PropertyCheck property : scope.properties) add(checks, property.check);
            for (SchemaCheck.PatternProperty pattern : scope.patternProperties) add(checks, pattern.check);
            add(checks, scope.additionalPropertiesCheck);
        }
        InputPredicatePlan value = project.apply(checks);
        return value == null ? null : new InputSelectorPlan(scopes, value);
    }

    private static void add(List<SchemaCheck> checks, SchemaCheck check) {
        if (check != null && check.kind != SchemaCheck.Kind.PASS) checks.add(check);
    }
}
