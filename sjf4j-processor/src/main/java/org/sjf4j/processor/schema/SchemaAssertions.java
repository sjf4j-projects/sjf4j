package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.util.Numbers;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Boolean-only normalization of assertions on the same instance and projection. */
final class SchemaAssertions {
    private SchemaAssertions() {}

    static SchemaCheck normalize(SchemaCheck check, boolean input) {
        List<SchemaCheck> parts = new ArrayList<>();
        flatten(check, parts);
        boolean changed = false;
        int typeIndex = -1, literalIndex = -1;
        for (int i = 0; i < parts.size(); i++) {
            SchemaCheck part = parts.get(i);
            if (part.kind == SchemaCheck.Kind.TYPE) {
                if (typeIndex < 0) typeIndex = i;
                else {
                    SchemaCheck.TypeCheck first = (SchemaCheck.TypeCheck) parts.get(typeIndex);
                    EnumSet<JsonType> domain = SchemaTypeDomain.types(first.types);
                    domain.retainAll(SchemaTypeDomain.types(((SchemaCheck.TypeCheck) part).types));
                    if (domain.isEmpty()) return new SchemaCheck.Reject(first.diagnostic);
                    parts.set(typeIndex, new SchemaCheck.TypeCheck(SchemaTypeDomain.names(domain), first.diagnostic));
                    parts.remove(i--);
                    changed = true;
                }
            } else if (input && part.kind == SchemaCheck.Kind.LITERAL && scalar((SchemaCheck.LiteralCheck) part)) {
                if (literalIndex < 0) literalIndex = i;
                else {
                    SchemaCheck.LiteralCheck first = (SchemaCheck.LiteralCheck) parts.get(literalIndex);
                    List<Object> values = new ArrayList<>(first.values);
                    values.removeIf(value -> ((SchemaCheck.LiteralCheck) part).values.stream()
                            .noneMatch(other -> Nodes.equals(value, other)));
                    if (values.isEmpty()) return new SchemaCheck.Reject(first.diagnostic);
                    parts.set(literalIndex, new SchemaCheck.LiteralCheck(values, first.diagnostic));
                    parts.remove(i--);
                    changed = true;
                }
            } else if (part.kind == SchemaCheck.Kind.SHAPE_GUARD) {
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) part;
                SchemaCheck child = guard.child;
                if (child.kind == SchemaCheck.Kind.NUMBER) {
                    SchemaCheck.NumberCheck number = (SchemaCheck.NumberCheck) child;
                    List<SchemaCheck.NumericBound> bounds = strongest(number.bounds);
                    if (bounds.size() != number.bounds.size()) {
                        guard = new SchemaCheck.ShapeGuard(guard.jsonType, guard.value, new SchemaCheck.NumberCheck(
                                number.integer, bounds, number.multipleOf, number.typeDiagnostic, number.multipleOfDiagnostic));
                        parts.set(i, guard);
                        changed = true;
                    }
                }
                for (int j = 0; j < i; j++) {
                    if (parts.get(j).kind != SchemaCheck.Kind.SHAPE_GUARD) continue;
                    SchemaCheck.ShapeGuard first = (SchemaCheck.ShapeGuard) parts.get(j);
                    SchemaCheck.ShapeGuard merged = merge(first, guard);
                    if (merged != null) {
                        parts.set(j, merged);
                        parts.remove(i--);
                        changed = true;
                        break;
                    }
                }
            }
        }
        // Serialized JSON has a single scalar representation. Avoid assuming
        // that arbitrary Node codecs and Java equality have the same type facts.
        if (typeIndex >= 0 && literalIndex >= 0) {
            SchemaCheck.TypeCheck type = (SchemaCheck.TypeCheck) parts.get(typeIndex);
            SchemaCheck.LiteralCheck literal = (SchemaCheck.LiteralCheck) parts.get(literalIndex);
            EnumSet<JsonType> domain = SchemaTypeDomain.types(type.types);
            List<Object> values = new ArrayList<>(literal.values);
            values.removeIf(value -> !domain.contains(SchemaTypeDomain.literal(value)));
            if (values.isEmpty()) return new SchemaCheck.Reject(literal.diagnostic);
            parts.set(literalIndex, new SchemaCheck.LiteralCheck(values, literal.diagnostic));
            parts.remove(typeIndex);
            changed = true;
        }
        if (!changed) return check;
        return parts.size() == 1 ? parts.get(0) : new SchemaCheck.AllCheck(parts);
    }

    static void flatten(SchemaCheck check, List<SchemaCheck> parts) {
        if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) flatten(child, parts);
        } else if (check.kind == SchemaCheck.Kind.ALL_OF) {
            for (SchemaCheck child : ((SchemaCheck.ApplicatorCheck) check).branches) flatten(child, parts);
        } else parts.add(check);
    }

    private static boolean scalar(SchemaCheck.LiteralCheck check) {
        return check.values.stream().allMatch(value -> JsonType.of(value).isValue());
    }

    private static SchemaCheck.ShapeGuard merge(SchemaCheck.ShapeGuard a, SchemaCheck.ShapeGuard b) {
        if (!a.jsonType.equals(b.jsonType) || a.value.externalAdapter != null || b.value.externalAdapter != null
                || a.value.shape != b.value.shape
                || !java.util.Objects.equals(a.value.type, b.value.type)) return null;
        SchemaCheck child;
        if (a.child.kind == SchemaCheck.Kind.NUMBER && b.child.kind == SchemaCheck.Kind.NUMBER) {
            SchemaCheck.NumberCheck x = (SchemaCheck.NumberCheck) a.child, y = (SchemaCheck.NumberCheck) b.child;
            if (x.multipleOf != null && y.multipleOf != null && Numbers.compare(x.multipleOf, y.multipleOf) != 0) return null;
            List<SchemaCheck.NumericBound> bounds = new ArrayList<>(x.bounds);
            bounds.addAll(y.bounds);
            child = new SchemaCheck.NumberCheck(x.integer || y.integer, strongest(bounds),
                    x.multipleOf != null ? x.multipleOf : y.multipleOf, x.typeDiagnostic,
                    x.multipleOf != null ? x.multipleOfDiagnostic : y.multipleOfDiagnostic);
        } else if (a.child.kind == SchemaCheck.Kind.STRING && b.child.kind == SchemaCheck.Kind.STRING) {
            SchemaCheck.StringCheck x = (SchemaCheck.StringCheck) a.child, y = (SchemaCheck.StringCheck) b.child;
            // Pattern/format execution may have a guard or custom validator;
            // leave those independent predicates in their original order.
            if (x.choices != null || y.choices != null || x.pattern != null || y.pattern != null
                    || x.format != null || y.format != null) return null;
            Integer min = x.minLength == null ? y.minLength : y.minLength == null ? x.minLength
                    : Integer.valueOf(Math.max(x.minLength, y.minLength));
            Integer max = x.maxLength == null ? y.maxLength : y.maxLength == null ? x.maxLength
                    : Integer.valueOf(Math.min(x.maxLength, y.maxLength));
            child = new SchemaCheck.StringCheck(min, max, null, null, null, x.typeDiagnostic,
                    x.minLengthDiagnostic, x.maxLengthDiagnostic, null, x.formatDiagnostic, x.patternDiagnostic);
        } else return null;
        return new SchemaCheck.ShapeGuard(a.jsonType, a.value, child);
    }

    private static List<SchemaCheck.NumericBound> strongest(List<SchemaCheck.NumericBound> bounds) {
        SchemaCheck.NumericBound lower = null, upper = null;
        for (SchemaCheck.NumericBound bound : bounds) {
            if (bound.keyword.equals("minimum") || bound.keyword.equals("exclusiveMinimum")) {
                if (stronger(bound, lower, true)) lower = bound;
            } else if (stronger(bound, upper, false)) upper = bound;
        }
        List<SchemaCheck.NumericBound> result = new ArrayList<>(2);
        if (lower != null) result.add(lower);
        if (upper != null) result.add(upper);
        return result;
    }

    private static boolean stronger(SchemaCheck.NumericBound candidate, SchemaCheck.NumericBound previous, boolean lower) {
        if (previous == null) return true;
        int comparison = Numbers.compare(candidate.limit, previous.limit);
        return (lower ? comparison > 0 : comparison < 0)
                || comparison == 0 && candidate.keyword.startsWith("exclusive");
    }
}
