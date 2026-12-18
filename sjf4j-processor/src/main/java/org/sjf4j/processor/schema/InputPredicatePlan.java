package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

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
            this.ordinary = ordinary && !scalarOrShape(check)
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

    /** Only checks that can be evaluated on a scalar or a container shape.
     * No speculative regex, format, deep equality or container traversal. */
    static boolean scalarOrShape(SchemaCheck check) {
        return scalarOrShape(check, false);
    }

    /** Deferred scalar predicates may use regex/format without inspecting containers. */
    static boolean scalarOrShape(SchemaCheck check, boolean deferred) {
        switch (check.kind) {
            case PASS: case REJECT: case TYPE:
                return true;
            case LITERAL:
                return ((SchemaCheck.LiteralCheck) check).values.stream().allMatch(v -> JsonType.of(v).isValue());
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                if (guard.value.externalAdapter != null) return false;
                if (guard.child.kind == SchemaCheck.Kind.NUMBER) return true;
                if (guard.child.kind != SchemaCheck.Kind.STRING) return false;
                SchemaCheck.StringCheck string = (SchemaCheck.StringCheck) guard.child;
                return deferred || string.pattern == null && string.format == null;
            case ALL: case ALL_OF: case ANY_OF: case GENERIC_ONE_OF: case NOT:
                return SchemaCheck.logicalChildren(check).stream().allMatch(child -> scalarOrShape(child, deferred));
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return scalarOrShape(c.condition, deferred) && (c.thenCheck == null || scalarOrShape(c.thenCheck, deferred))
                        && (c.elseCheck == null || scalarOrShape(c.elseCheck, deferred));
            default:
                return false;
        }
    }

    static SchemaCheck itemAt(SchemaCheck.ArrayCheck array, int index) {
        return index < array.prefixItems.size() ? array.prefixItems.get(index) : array.items;
    }
}
