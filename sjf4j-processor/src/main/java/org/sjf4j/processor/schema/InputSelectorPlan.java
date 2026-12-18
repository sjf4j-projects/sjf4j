package org.sjf4j.processor.schema;

import java.util.Map;
import java.util.Set;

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

    InputSelectorPlan(Set<Scope> scopes, InputPredicatePlan value, Map<ObjectPredicate, Boolean> modes) {
        this.scopes = scopes;
        this.value = value;
        this.modes = modes;
    }

    // A dependent schema is a separate predicate even inside an ordinary object.
    static Scope scope(ObjectPredicate predicate, SchemaCheck.ObjectCheck scope, boolean ordinary) {
        return new Scope(scope, ordinary && predicate.check.kind == SchemaCheck.Kind.SHAPE_GUARD
                && ((SchemaCheck.ShapeGuard) predicate.check).child == scope);
    }

    Scope scope(ObjectPredicate predicate, SchemaCheck.ObjectCheck scope) {
        return scope(predicate, scope, modes.get(predicate));
    }
}
