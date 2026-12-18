package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** A same-instance applicator over object member presence, local coverage and value predicates. */
final class ObjectPredicate {
    final SchemaCheck check;
    final Set<String> names = new LinkedHashSet<>();
    final Set<String> patterns = new LinkedHashSet<>();
    final List<SchemaCheck.PropertyCheck> values = new ArrayList<>();
    final List<SchemaCheck.ObjectCheck> closed = new ArrayList<>();
    final List<SchemaCheck.ObjectCheck> scopes = new ArrayList<>();
    private final boolean streaming;
    private String trigger;

    private ObjectPredicate(SchemaCheck check, boolean streaming) {
        this.check = check;
        this.streaming = streaming;
    }

    static ObjectPredicate of(SchemaCheck check, boolean streaming) {
        ObjectPredicate predicate = new ObjectPredicate(check, streaming);
        return predicate.collect(check) && (!predicate.names.isEmpty() || !predicate.patterns.isEmpty()
                || !predicate.values.isEmpty() || !predicate.closed.isEmpty() || predicate.hasSelectors()) ? predicate : null;
    }

    /** A triggered schema is a predicate of the containing object's presence state. */
    static ObjectPredicate ofDependency(SchemaCheck.DependentSchema dependency) {
        ObjectPredicate predicate = new ObjectPredicate(dependency.check, true);
        if (!predicate.collect(dependency.check)) return null;
        predicate.trigger = dependency.trigger;
        predicate.names.add(dependency.trigger);
        return predicate;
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
                if (!object.dynamic || object.typeRequired || (!streaming && object.additionalPropertiesFalse)
                        || (!streaming && object.additionalPropertiesCheck != null) || object.propertyNamesCheck != null
                        || object.minProperties != null || object.maxProperties != null) return false;
                scopes.add(object);
                if (object.additionalPropertiesFalse) closed.add(object);
                for (SchemaCheck.Required name : object.required) names.add(name.name);
                for (SchemaCheck.PropertyCheck property : object.properties) {
                    if (property.check.kind == SchemaCheck.Kind.REJECT) names.add(property.name);
                    else {
                        if (!streaming) return false;
                        values.add(property);
                    }
                }
                for (SchemaCheck.PatternProperty pattern : object.patternProperties) {
                    if (pattern.check.kind == SchemaCheck.Kind.PASS) continue;
                    if (pattern.check.kind != SchemaCheck.Kind.REJECT) {
                        if (!streaming) return false;
                    } else patterns.add(pattern.expression);
                }
                for (SchemaCheck.DependentRequired dependency : object.dependentRequired) {
                    names.add(dependency.trigger);
                    names.addAll(dependency.dependencies);
                }
                for (SchemaCheck.DependentSchema dependency : object.dependentSchemas) {
                    names.add(dependency.trigger);
                    if (!collect(dependency.check)) return false;
                }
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

    boolean hasSelectors() {
        return scopes.stream().anyMatch(scope -> scope.additionalPropertiesCheck != null
                || scope.patternProperties.stream().anyMatch(pattern -> pattern.check.kind != SchemaCheck.Kind.PASS
                        && pattern.check.kind != SchemaCheck.Kind.REJECT));
    }

    /** Only checks that can be evaluated on a scalar or a container shape.
     * No speculative regex, format, deep equality or container traversal. */
    static boolean scalar(SchemaCheck check) {
        return scalar(check, false);
    }

    /** Deferred scalar predicates may use regex/format without inspecting containers. */
    static boolean scalar(SchemaCheck check, boolean deferred) {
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
                return children(check).stream().allMatch(child -> scalar(child, deferred));
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return scalar(c.condition, deferred) && (c.thenCheck == null || scalar(c.thenCheck, deferred))
                        && (c.elseCheck == null || scalar(c.elseCheck, deferred));
            default:
                return false;
        }
    }

    static List<SchemaCheck> children(SchemaCheck part) {
        if (part.kind == SchemaCheck.Kind.ALL) return ((SchemaCheck.AllCheck) part).checks;
        if (part.kind == SchemaCheck.Kind.GENERIC_ONE_OF) return ((SchemaCheck.GenericOneOfCheck) part).branches;
        return ((SchemaCheck.ApplicatorCheck) part).branches;
    }

    String test(boolean object, Function<List<String>, String> all, Function<List<String>, String> any,
                Function<String, String> patternMatched,
                Function<SchemaCheck.PropertyCheck, String> valueMatched,
                Function<SchemaCheck.ObjectCheck, String> closedMatched,
                Function<List<String>, String> countMatches) {
        return test(object, all, any, patternMatched, valueMatched, closedMatched, countMatches, null);
    }

    String test(boolean object, Function<List<String>, String> all, Function<List<String>, String> any,
                Function<String, String> patternMatched, Function<SchemaCheck.PropertyCheck, String> valueMatched,
                Function<SchemaCheck.ObjectCheck, String> closedMatched, Function<List<String>, String> countMatches,
                Function<SchemaCheck.ObjectCheck, String> scopeMatched) {
        if (trigger != null && !object) return "true";
        String verdict = test(check, object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched);
        return trigger == null ? verdict : implies(all.apply(Collections.singletonList(trigger)), verdict);
    }

    private static String test(SchemaCheck part, boolean object, Function<List<String>, String> all,
                               Function<List<String>, String> any, Function<String, String> patternMatched,
                Function<SchemaCheck.PropertyCheck, String> valueMatched,
                Function<SchemaCheck.ObjectCheck, String> closedMatched,
                Function<List<String>, String> countMatches, Function<SchemaCheck.ObjectCheck, String> scopeMatched) {
        if (part == null || part.kind == SchemaCheck.Kind.PASS) return "true";
        switch (part.kind) {
            case REJECT: return "false";
            case TYPE: return Boolean.toString(object);
            case SHAPE_GUARD:
                if (!object) return "true";
                SchemaCheck.ObjectCheck assertion = objectCheck(part);
                List<String> conjuncts = new ArrayList<>();
                conjuncts.add(all.apply(required(part)));
                if (scopeMatched != null) conjuncts.add(scopeMatched.apply(assertion));
                else {
                    if (assertion.additionalPropertiesFalse) conjuncts.add(closedMatched.apply(assertion));
                    for (SchemaCheck.PropertyCheck property : assertion.properties)
                        conjuncts.add(property.check.kind == SchemaCheck.Kind.REJECT
                                ? negate(all.apply(Collections.singletonList(property.name))) : valueMatched.apply(property));
                    for (SchemaCheck.PatternProperty pattern : assertion.patternProperties) {
                        if (pattern.check.kind == SchemaCheck.Kind.REJECT)
                            conjuncts.add(negate(patternMatched.apply(pattern.expression)));
                    }
                }
                for (SchemaCheck.DependentRequired dependency : assertion.dependentRequired)
                    conjuncts.add(implies(all.apply(Collections.singletonList(dependency.trigger)),
                            all.apply(dependency.dependencies)));
                for (SchemaCheck.DependentSchema dependency : assertion.dependentSchemas)
                    conjuncts.add(implies(all.apply(Collections.singletonList(dependency.trigger)),
                            test(dependency.check, true, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched)));
                conjuncts.removeIf("true"::equals);
                return conjuncts.isEmpty() ? "true" : conjuncts.size() == 1 ? conjuncts.get(0)
                        : "(" + String.join(" && ", conjuncts) + ")";
            case NOT:
                return negate(test(children(part).get(0), object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched));
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) part;
                String condition = test(c.condition, object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched);
                String yes = test(c.thenCheck, object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched), no = test(c.elseCheck, object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched);
                if ("true".equals(condition)) return yes;
                if ("false".equals(condition)) return no;
                return "(" + condition + " ? " + yes + " : " + no + ")";
            default:
                List<SchemaCheck> branches = children(part);
                boolean disjunction = part.kind == SchemaCheck.Kind.ANY_OF;
                boolean exactlyOne = part.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                if (object && !exactlyOne && branches.stream().allMatch(b -> requiredOnly(b)
                        && (!disjunction || required(b).size() == 1))) {
                    List<String> names = new ArrayList<>();
                    for (SchemaCheck branch : branches) names.addAll(required(branch));
                    return disjunction ? any.apply(names) : all.apply(names);
                }
                List<String> terms = new ArrayList<>();
                int matches = 0;
                for (SchemaCheck branch : branches) {
                    String term = test(branch, object, all, any, patternMatched, valueMatched, closedMatched, countMatches, scopeMatched);
                    if (exactlyOne) {
                        if (countMatches != null) terms.add(term);
                        else if ("true".equals(term)) matches++;
                        else if (!"false".equals(term)) terms.add("(" + term + " ? 1 : 0)");
                    } else {
                        if (term.equals(disjunction ? "true" : "false")) {
                            if (countMatches == null || terms.isEmpty()) return term;
                            // Deferred checks retain left-to-right short circuit.
                            terms.add(term);
                            break;
                        }
                        if (!term.equals(disjunction ? "false" : "true")) terms.add(term);
                    }
                }
                if (exactlyOne) {
                    if (countMatches != null) return countMatches.apply(terms);
                    if (matches > 1) return "false";
                    if (terms.isEmpty()) return Boolean.toString(matches == 1);
                    return "(" + String.join(" + ", terms) + " == " + (1 - matches) + ")";
                }
                return terms.isEmpty() ? Boolean.toString(!disjunction)
                        : "(" + String.join(disjunction ? " || " : " && ", terms) + ")";
        }
    }

    private static SchemaCheck.ObjectCheck objectCheck(SchemaCheck guard) {
        return (SchemaCheck.ObjectCheck) ((SchemaCheck.ShapeGuard) guard).child;
    }

    private static boolean requiredOnly(SchemaCheck check) {
        if (check.kind != SchemaCheck.Kind.SHAPE_GUARD) return false;
        SchemaCheck.ObjectCheck object = objectCheck(check);
        return !object.additionalPropertiesFalse && object.properties.isEmpty() && object.patternProperties.isEmpty()
                && object.additionalPropertiesCheck == null && object.dependentSchemas.isEmpty() && object.dependentRequired.isEmpty();
    }

    private static List<String> required(SchemaCheck guard) {
        List<String> names = new ArrayList<>();
        for (SchemaCheck.Required name : objectCheck(guard).required)
            names.add(name.name);
        return names;
    }

    private static String implies(String premise, String verdict) {
        if ("true".equals(verdict) || "false".equals(premise)) return "true";
        if ("true".equals(premise)) return verdict;
        if ("false".equals(verdict)) return negate(premise);
        return "(" + negate(premise) + " || " + verdict + ")";
    }

    private static String negate(String term) {
        if ("true".equals(term)) return "false";
        if ("false".equals(term)) return "true";
        return "!(" + term + ")";
    }
}
