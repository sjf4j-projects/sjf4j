package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** A same-instance applicator whose only inputs are object member presence and shape. */
final class PresencePredicate {
    final SchemaCheck check;
    final Set<String> names = new LinkedHashSet<>();

    private PresencePredicate(SchemaCheck check) { this.check = check; }

    static PresencePredicate of(SchemaCheck check) {
        PresencePredicate predicate = new PresencePredicate(check);
        return predicate.collect(check) && !predicate.names.isEmpty() ? predicate : null;
    }

    static boolean applicator(SchemaCheck check) {
        switch (check.kind) {
            case ANY_OF: case GENERIC_ONE_OF: case ALL_OF: case NOT: case IF_THEN_ELSE:
                return true;
            default: return false;
        }
    }

    private boolean collect(SchemaCheck part) {
        if (part == null) return true;
        switch (part.kind) {
            case PASS: case REJECT:
                return true;
            case TYPE:
                // No other shape (including integer) can be inferred from presence.
                List<String> types = ((SchemaCheck.TypeCheck) part).types;
                return types.size() == 1 && types.contains("object");
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) part;
                if (guard.child.kind != SchemaCheck.Kind.OBJECT || guard.value.externalAdapter != null) return false;
                SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) guard.child;
                if (!object.dynamic || object.typeRequired || object.additionalPropertiesFalse
                        || object.additionalPropertiesCheck != null || !object.patternProperties.isEmpty()
                        || object.propertyNamesCheck != null || !object.dependentSchemas.isEmpty()
                        || !object.dependentRequired.isEmpty() || !object.properties.isEmpty()
                        || object.minProperties != null || object.maxProperties != null) return false;
                for (SchemaCheck.Required name : object.required) names.add(name.name);
                return true;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck conditional = (SchemaCheck.ConditionalCheck) part;
                return collect(conditional.condition) && collect(conditional.thenCheck) && collect(conditional.elseCheck);
            case ALL: case ALL_OF: case ANY_OF: case GENERIC_ONE_OF: case NOT:
                for (SchemaCheck child : children(part)) if (!collect(child)) return false;
                return true;
            default:
                return false;
        }
    }

    private static List<SchemaCheck> children(SchemaCheck part) {
        if (part.kind == SchemaCheck.Kind.ALL) return ((SchemaCheck.AllCheck) part).checks;
        if (part.kind == SchemaCheck.Kind.GENERIC_ONE_OF) return ((SchemaCheck.GenericOneOfCheck) part).branches;
        return ((SchemaCheck.ApplicatorCheck) part).branches;
    }

    String test(boolean object, Function<List<String>, String> all, Function<List<String>, String> any) {
        return test(check, object, all, any);
    }

    private static String test(SchemaCheck part, boolean object, Function<List<String>, String> all,
                               Function<List<String>, String> any) {
        if (part == null || part.kind == SchemaCheck.Kind.PASS) return "true";
        switch (part.kind) {
            case REJECT: return "false";
            case TYPE: return Boolean.toString(object);
            case SHAPE_GUARD:
                if (!object) return "true";
                return all.apply(required(part));
            case NOT:
                return negate(test(children(part).get(0), object, all, any));
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) part;
                String condition = test(c.condition, object, all, any);
                String yes = test(c.thenCheck, object, all, any), no = test(c.elseCheck, object, all, any);
                if ("true".equals(condition)) return yes;
                if ("false".equals(condition)) return no;
                return "(" + condition + " ? " + yes + " : " + no + ")";
            default:
                List<SchemaCheck> branches = children(part);
                boolean disjunction = part.kind == SchemaCheck.Kind.ANY_OF;
                boolean exactlyOne = part.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                if (object && !exactlyOne && branches.stream().allMatch(b -> b.kind == SchemaCheck.Kind.SHAPE_GUARD
                        && (!disjunction || required(b).size() == 1))) {
                    List<String> names = new ArrayList<>();
                    for (SchemaCheck branch : branches) names.addAll(required(branch));
                    return disjunction ? any.apply(names) : all.apply(names);
                }
                List<String> terms = new ArrayList<>();
                int matches = 0;
                for (SchemaCheck branch : branches) {
                    String term = test(branch, object, all, any);
                    if (exactlyOne) {
                        if ("true".equals(term)) matches++;
                        else if (!"false".equals(term)) terms.add("(" + term + " ? 1 : 0)");
                    } else {
                        if (term.equals(disjunction ? "true" : "false")) return term;
                        if (!term.equals(disjunction ? "false" : "true")) terms.add(term);
                    }
                }
                if (exactlyOne) {
                    if (matches > 1) return "false";
                    if (terms.isEmpty()) return Boolean.toString(matches == 1);
                    return "(" + String.join(" + ", terms) + " == " + (1 - matches) + ")";
                }
                return terms.isEmpty() ? Boolean.toString(!disjunction)
                        : "(" + String.join(disjunction ? " || " : " && ", terms) + ")";
        }
    }

    private static List<String> required(SchemaCheck guard) {
        List<String> names = new ArrayList<>();
        for (SchemaCheck.Required name : ((SchemaCheck.ObjectCheck) ((SchemaCheck.ShapeGuard) guard).child).required)
            names.add(name.name);
        return names;
    }

    private static String negate(String term) {
        if ("true".equals(term)) return "false";
        if ("false".equals(term)) return "true";
        return "!(" + term + ")";
    }
}
