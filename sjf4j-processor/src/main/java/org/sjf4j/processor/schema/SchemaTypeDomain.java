package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.util.Numbers;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

/** Conservative same-instance type facts, independent of Java representation. */
final class SchemaTypeDomain {
    // NUMBER denotes non-integral numbers here; INTEGER is the other numeric partition.
    private static EnumSet<JsonType> all() {
        return EnumSet.complementOf(EnumSet.of(JsonType.UNKNOWN));
    }

    static EnumSet<JsonType> types(List<String> names) {
        EnumSet<JsonType> result = EnumSet.noneOf(JsonType.class);
        for (String name : names) {
            JsonType type = JsonType.ofSchema(name);
            result.add(type);
            if (type == JsonType.NUMBER) result.add(JsonType.INTEGER);
        }
        return result;
    }

    static List<String> names(EnumSet<JsonType> domain) {
        List<String> result = new ArrayList<>();
        for (JsonType type : domain) {
            if (type != JsonType.INTEGER || !domain.contains(JsonType.NUMBER))
                result.add(type.name().toLowerCase(Locale.ROOT));
        }
        return result;
    }

    static JsonType literal(Object value) {
        JsonType type = JsonType.of(value);
        return type == JsonType.NUMBER && Numbers.isSemanticInteger((Number) value)
                ? JsonType.INTEGER : type;
    }

    static EnumSet<JsonType> shapes(SchemaCheck check) {
        EnumSet<JsonType> result = domain(check, new IdentityHashMap<>());
        if (result.remove(JsonType.INTEGER)) result.add(JsonType.NUMBER);
        return result;
    }

    private static EnumSet<JsonType> domain(SchemaCheck check, IdentityHashMap<SchemaCheck, Boolean> active) {
        if (check == null || active.put(check, Boolean.TRUE) != null) return all();
        try {
            switch (check.kind) {
                case REJECT:
                    return EnumSet.noneOf(JsonType.class);
                case TYPE:
                    return types(((SchemaCheck.TypeCheck) check).types);
                case LITERAL:
                    EnumSet<JsonType> literals = EnumSet.noneOf(JsonType.class);
                    for (Object value : ((SchemaCheck.LiteralCheck) check).values) literals.add(literal(value));
                    return literals;
                case REFERENCE:
                    return domain(((SchemaCheck.ReferenceCheck) check).target, active);
                case ALL:
                    return intersect(((SchemaCheck.AllCheck) check).checks, active);
                case ALL_OF:
                    return intersect(((SchemaCheck.ApplicatorCheck) check).branches, active);
                case ANY_OF:
                    return union(((SchemaCheck.ApplicatorCheck) check).branches, active);
                case GENERIC_ONE_OF:
                    // Upper bound only: overlapping types do not prove exactly one match.
                    return union(((SchemaCheck.GenericOneOfCheck) check).branches, active);
                case IF_THEN_ELSE:
                    SchemaCheck.ConditionalCheck conditional = (SchemaCheck.ConditionalCheck) check;
                    EnumSet<JsonType> arms = domain(conditional.thenCheck, active);
                    arms.addAll(domain(conditional.elseCheck, active));
                    return arms;
                case NOT:
                    SchemaCheck child = ((SchemaCheck.ApplicatorCheck) check).branches.get(0);
                    // Only a pure type test proves that every value in its domain matches.
                    if (child.kind == SchemaCheck.Kind.TYPE) {
                        EnumSet<JsonType> result = all();
                        result.removeAll(types(((SchemaCheck.TypeCheck) child).types));
                        return result;
                    }
                    return all();
                default:
                    // Shape-specific keywords are vacuously true on other JSON types.
                    return all();
            }
        } finally {
            active.remove(check);
        }
    }

    private static EnumSet<JsonType> intersect(List<SchemaCheck> checks, IdentityHashMap<SchemaCheck, Boolean> active) {
        EnumSet<JsonType> result = all();
        for (SchemaCheck check : checks) result.retainAll(domain(check, active));
        return result;
    }

    private static EnumSet<JsonType> union(List<SchemaCheck> checks, IdentityHashMap<SchemaCheck, Boolean> active) {
        EnumSet<JsonType> result = EnumSet.noneOf(JsonType.class);
        for (SchemaCheck check : checks) result.addAll(domain(check, active));
        return result;
    }
}
