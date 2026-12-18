package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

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
    final Map<Probe, ObjectPredicate> objects = new LinkedHashMap<>();
    final Map<Probe, SchemaCheck.ArrayCheck> arrays = new LinkedHashMap<>();
    final Map<String, InputPredicatePlan> members = new LinkedHashMap<>();
    InputSelectorPlan selectors;
    final List<InputPredicatePlan> positions = new ArrayList<>();

    InputPredicatePlan(List<Probe> checks) {
        this.checks = new ArrayList<>(new LinkedHashSet<>(checks));
    }

    boolean structural() {
        return !objects.isEmpty() || !arrays.isEmpty();
    }

    static SchemaCheck itemAt(SchemaCheck.ArrayCheck array, int index) {
        return index < array.prefixItems.size() ? array.prefixItems.get(index) : array.items;
    }
}
