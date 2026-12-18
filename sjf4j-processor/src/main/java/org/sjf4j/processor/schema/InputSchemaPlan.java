package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finalized consuming plan for one pending value. The compiler builds and links
 * nodes (including recursive edges); the emitter only reads them.
 */
final class InputSchemaPlan {
    final SchemaCheck check;
    SchemaCheck.TypeCheck type;
    SchemaCheck.LiteralCheck literal;
    SchemaCheck.StringCheck string;
    SchemaCheck.NumberCheck number;
    final List<SchemaCheck.ObjectCheck> objects = new ArrayList<>();
    final List<ObjectPredicate> predicates = new ArrayList<>();
    final Map<String, InputPredicatePlan> projections = new LinkedHashMap<>();
    InputSelectorPlan selectors;
    InputPredicatePlan referenceProjection;
    final List<SchemaCheck.ArrayCheck> arrays = new ArrayList<>();
    SchemaCheck.ArrayCheck contains;
    Map<InputSchemaPlan, InputPredicatePlan> containsProjections;
    Map<String, InputSchemaPlan> properties;
    List<InputSchemaPlan> prefix;
    InputSchemaPlan items;
    InputSchemaPlan additional;
    InputSchemaPlan pattern;
    boolean patternMembers;
    InputSchemaPlan patternedValue;
    InputSchemaPlan target;
    Map<InputSchemaPlan, EnumSet<JsonType>> dispatch;
    boolean scalarPredicate;
    boolean materialize;
    String obstacle;

    InputSchemaPlan(SchemaCheck check) {
        this.check = check;
    }

    InputSchemaPlan observedMember(String name) {
        return properties.containsKey(name) ? properties.get(name) : additional;
    }

    InputPredicatePlan containsProjection(InputSchemaPlan item) {
        return containsProjections == null ? null : containsProjections.get(item);
    }

    static EnumSet<JsonType> candidateShapes(SchemaCheck contains, InputSchemaPlan item) {
        EnumSet<JsonType> types = shapes(contains);
        if (item != null) types.retainAll(shapes(item.check));
        return types;
    }

    static boolean tokenPredicate(SchemaCheck check) {
        if (check.kind == SchemaCheck.Kind.PASS || check.kind == SchemaCheck.Kind.REJECT) return true;
        if (check.kind != SchemaCheck.Kind.TYPE) return false;
        List<String> types = ((SchemaCheck.TypeCheck) check).types;
        return !types.contains("integer") || types.contains("number");
    }

    /** Inspect only the finalized, reachable consuming plans. */
    String firstObstacle() {
        return firstObstacle(Collections.newSetFromMap(new IdentityHashMap<InputSchemaPlan, Boolean>()));
    }

    private String firstObstacle(Set<InputSchemaPlan> visited) {
        if (!visited.add(this) || referenceProjection != null || scalarPredicate) return null;
        if (obstacle != null) return obstacle;
        List<InputSchemaPlan> children = new ArrayList<>();
        if (target != null) children.add(target);
        else if (dispatch != null) children.addAll(dispatch.keySet());
        else {
            if (properties != null) {
                for (Map.Entry<String, InputSchemaPlan> entry : properties.entrySet())
                    if (!projections.containsKey(entry.getKey())) children.add(entry.getValue());
            }
            children.add(additional);
            children.add(pattern);
            children.add(patternedValue);
            if (prefix != null) children.addAll(prefix);
            children.add(items);
        }
        for (InputSchemaPlan child : children) {
            String reason = child == null ? null : child.firstObstacle(visited);
            if (reason != null) return reason;
        }
        return null;
    }

    /** Only explicit exclusions narrow the set. Shape-specific keywords are conditional. */
    static EnumSet<JsonType> shapes(SchemaCheck check) {
        EnumSet<JsonType> types = EnumSet.noneOf(JsonType.class);
        switch (check.kind) {
            case REJECT:
                return types;
            case REFERENCE:
                return shapes(((SchemaCheck.ReferenceCheck) check).target);
            case TYPE:
                for (String name : ((SchemaCheck.TypeCheck) check).types) {
                    JsonType type = JsonType.ofSchema(name);
                    types.add(type == JsonType.INTEGER ? JsonType.NUMBER : type);
                }
                return types;
            case LITERAL:
                for (Object value : ((SchemaCheck.LiteralCheck) check).values) types.add(JsonType.of(value));
                return types;
            default:
                types.addAll(EnumSet.of(JsonType.OBJECT, JsonType.ARRAY, JsonType.STRING,
                        JsonType.NUMBER, JsonType.BOOLEAN, JsonType.NULL));
                if (check.kind == SchemaCheck.Kind.ALL || check.kind == SchemaCheck.Kind.ALL_OF) {
                    List<SchemaCheck> parts = check.kind == SchemaCheck.Kind.ALL
                            ? ((SchemaCheck.AllCheck) check).checks : ((SchemaCheck.ApplicatorCheck) check).branches;
                    for (SchemaCheck part : parts) types.retainAll(shapes(part));
                }
                return types;
        }
    }
}
