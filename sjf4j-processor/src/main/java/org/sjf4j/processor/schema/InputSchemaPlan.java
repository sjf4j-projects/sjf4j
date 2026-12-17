package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groups existing compiled checks by the single parser operation that can
 * consume their instance. Decide any materialization before entering a container.
 */
final class InputSchemaPlan {
    final SchemaCheck check;
    SchemaCheck.TypeCheck type;
    SchemaCheck.LiteralCheck literal;
    SchemaCheck.StringCheck string;
    SchemaCheck.NumberCheck number;
    final List<SchemaCheck.ObjectCheck> objects = new ArrayList<>();
    final List<SchemaCheck.ArrayCheck> arrays = new ArrayList<>();
    SchemaCheck.ArrayCheck contains;
    Map<String, InputSchemaPlan> properties;
    List<InputSchemaPlan> prefix;
    InputSchemaPlan items;
    InputSchemaPlan additional;
    InputSchemaPlan pattern;
    boolean patternMembers;
    private final Map<SchemaCheck, InputSchemaPlan> references;
    private final boolean normalizeAssertions;
    InputSchemaPlan target;
    Map<InputSchemaPlan, EnumSet<JsonType>> dispatch;
    boolean scalarPredicate;
    boolean materialize;
    String obstacle;

    InputSchemaPlan(SchemaCheck check, String uri, boolean normalizeAssertions) {
        this(check, uri, new IdentityHashMap<>(), normalizeAssertions);
    }

    private InputSchemaPlan(SchemaCheck check, String uri, Map<SchemaCheck, InputSchemaPlan> references, boolean normalizeAssertions) {
        this.check = check;
        this.normalizeAssertions = normalizeAssertions;
        this.references = references;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            // Only recursive edges survive SchemaCompiler's static inlining.
            references.put(ref, this);
            target = new InputSchemaPlan(checkedTarget(ref), ref.uri, references, normalizeAssertions);
            obstacle = target.obstacle;
            return;
        }
        if (check.kind == SchemaCheck.Kind.ANY_OF || check.kind == SchemaCheck.Kind.GENERIC_ONE_OF) {
            choices(check.kind == SchemaCheck.Kind.ANY_OF ? ((SchemaCheck.ApplicatorCheck) check).branches
                    : ((SchemaCheck.GenericOneOfCheck) check).branches, uri);
            return;
        }
        if (normalizeAssertions && siblingChoice(uri)) return;
        collect(check, uri);
        if (materialize && shapes(check).stream().allMatch(JsonType::isValue)) {
            // The original predicate can evaluate all siblings on the same scalar.
            materialize = false;
            scalarPredicate = true;
            obstacle = null;
        }
        if (materialize || scalarPredicate || literal != null) return;
        if (!objects.isEmpty()) {
            SchemaCheck.ObjectCheck first = objects.get(0);
            if (patternMembers) {
                // Match all selectors before reading their shared value.
                // A coverage-only pattern never needs a node.
                for (SchemaCheck.ObjectCheck object : objects) {
                    if (!object.properties.isEmpty() || object.additionalPropertiesCheck != null
                            || object.patternProperties.stream().anyMatch(pattern -> pattern.check.kind != SchemaCheck.Kind.PASS)) {
                        if (obstacle == null) obstacle = "patternProperties member at " + uri;
                    }
                }
                properties = new LinkedHashMap<>();
            } else if (first.patternProperties.isEmpty()) planObject(uri);
            else {
                properties = new LinkedHashMap<>();
                for (SchemaCheck.PropertyCheck property : first.properties)
                    properties.put(property.name, child(property.check, uri, "properties/" + property.name));
                additional = child(first.additionalPropertiesCheck, uri, "additionalProperties");
                pattern = child(first.patternProperties.get(0).check, uri, "patternProperties");
            }
        }
        if (!arrays.isEmpty()) planArray(uri);
    }

    private void planObject(String uri) {
        properties = new LinkedHashMap<>();
        // Each scope keeps its own additionalProperties boundary. A projected
        // unevaluatedProperties check already carries its proven covered names.
        Map<String, List<SchemaCheck>> selected = new LinkedHashMap<>();
        for (SchemaCheck.ObjectCheck object : objects) {
            for (String name : object.allowedNames) selected.putIfAbsent(name, new ArrayList<>());
        }
        List<SchemaCheck> unmatched = new ArrayList<>();
        for (SchemaCheck.ObjectCheck object : objects) {
            SchemaCheck other = object.additionalPropertiesFalse
                    ? new SchemaCheck.Reject(object.additionalPropertiesDiagnostic) : object.additionalPropertiesCheck;
            if (other != null) unmatched.add(other);
            for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
                if (!object.allowedNames.contains(entry.getKey())) {
                    if (other != null) entry.getValue().add(other);
                }
            }
            for (SchemaCheck.PropertyCheck property : object.properties) {
                selected.get(property.name).add(property.check);
            }
        }
        for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
            String name = entry.getKey();
            SchemaCheck member = conjunction(entry.getValue());
            if (member != null || !unmatched.isEmpty()) {
                properties.put(name, child(member, uri,
                        "properties/" + name.replace("~", "~0").replace("/", "~1")));
            }
        }
        additional = child(conjunction(unmatched), uri, "additionalProperties");
    }

    private void planArray(String uri) {
        prefix = new ArrayList<>();
        int length = 0;
        for (SchemaCheck.ArrayCheck array : arrays) length = Math.max(length, array.prefixItems.size());
        for (int i = 0; i <= length; i++) {
            List<SchemaCheck> checks = new ArrayList<>();
            for (SchemaCheck.ArrayCheck array : arrays) {
                SchemaCheck check = i < array.prefixItems.size() ? array.prefixItems.get(i) : array.items;
                if (check != null) checks.add(check);
            }
            SchemaCheck check = conjunction(checks);
            boolean last = i == length;
            InputSchemaPlan item = child(check, uri, last ? "items" : "prefixItems/" + i);
            if (last) items = item;
            else prefix.add(item);
        }
        if (contains != null && !tokenPredicate(contains.contains)) {
            if (containerCandidate(items) || prefix.stream().anyMatch(this::containerCandidate)) {
                if (obstacle == null) obstacle = "contains candidate at " + SchemaCompiler.keywordUri(uri, "contains");
            }
        }
    }

    private boolean containerCandidate(InputSchemaPlan item) {
        EnumSet<JsonType> types = candidateShapes(contains.contains, item);
        return types.contains(JsonType.OBJECT) || types.contains(JsonType.ARRAY);
    }

    static EnumSet<JsonType> candidateShapes(SchemaCheck contains, InputSchemaPlan item) {
        EnumSet<JsonType> types = shapes(contains);
        if (item != null) types.retainAll(shapes(item.check));
        return types;
    }

    private static SchemaCheck conjunction(List<SchemaCheck> checks) {
        checks.removeIf(check -> check.kind == SchemaCheck.Kind.PASS);
        // A rejection makes the entire conjunction fail, before reading it.
        for (SchemaCheck check : checks) if (check.kind == SchemaCheck.Kind.REJECT) return check;
        return checks.isEmpty() ? null : checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    static boolean tokenPredicate(SchemaCheck check) {
        if (check.kind == SchemaCheck.Kind.PASS || check.kind == SchemaCheck.Kind.REJECT) return true;
        if (check.kind != SchemaCheck.Kind.TYPE) return false;
        List<String> types = ((SchemaCheck.TypeCheck) check).types;
        return !types.contains("integer") || types.contains("number");
    }

    private InputSchemaPlan child(SchemaCheck check, String uri, String keyword) {
        if (check == null) return null;
        InputSchemaPlan bound = references.get(check);
        if (bound != null) return bound;
        InputSchemaPlan child = new InputSchemaPlan(normalizeAssertions ? SchemaAssertions.normalize(check, true) : check,
                SchemaCompiler.keywordUri(uri, keyword), references, normalizeAssertions);
        // A child boundary never forces the parent to buffer its siblings.
        if (obstacle == null) obstacle = child.obstacle;
        return child;
    }

    // A recursive helper must consume a child before calling itself again.
    private static SchemaCheck checkedTarget(SchemaCheck.ReferenceCheck ref) {
        if (sameInstance(ref.target, new IdentityHashMap<>())) {
            throw new IllegalArgumentException("Recursive reference without instance descent at " + ref.uri);
        }
        return ref.target;
    }

    private static boolean sameInstance(SchemaCheck part, Map<SchemaCheck, Boolean> active) {
        List<SchemaCheck> branches;
        switch (part.kind) {
            case REFERENCE:
                if (active.put(part, Boolean.TRUE) != null) return true;
                boolean cyclic = sameInstance(((SchemaCheck.ReferenceCheck) part).target, active);
                active.remove(part);
                return cyclic;
            case ALL:
                branches = ((SchemaCheck.AllCheck) part).checks;
                break;
            case GENERIC_ONE_OF:
                branches = ((SchemaCheck.GenericOneOfCheck) part).branches;
                break;
            case ALL_OF:
            case ANY_OF:
            case NOT:
                branches = ((SchemaCheck.ApplicatorCheck) part).branches;
                break;
            case SHAPE_GUARD:
                SchemaCheck assertion = ((SchemaCheck.ShapeGuard) part).child;
                if (assertion.kind == SchemaCheck.Kind.OBJECT) {
                    for (SchemaCheck.DependentSchema dep : ((SchemaCheck.ObjectCheck) assertion).dependentSchemas) {
                        if (sameInstance(dep.check, active)) return true;
                    }
                }
                return false;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck condition = (SchemaCheck.ConditionalCheck) part;
                return sameInstance(condition.condition, active)
                        || condition.thenCheck != null && sameInstance(condition.thenCheck, active)
                        || condition.elseCheck != null && sameInstance(condition.elseCheck, active);
            default:
                return false;
        }
        for (SchemaCheck branch : branches) if (sameInstance(branch, active)) return true;
        return false;
    }

    // Distribute same-instance siblings only when they remove container
    // ambiguity. Scalar overlaps still evaluate the original complete predicate.
    private boolean siblingChoice(String uri) {
        if (check.kind != SchemaCheck.Kind.ALL && check.kind != SchemaCheck.Kind.ALL_OF) return false;
        List<SchemaCheck> shared = new ArrayList<>();
        SchemaAssertions.flatten(check, shared);
        SchemaCheck choice = null;
        for (SchemaCheck part : shared) {
            if (part.kind == SchemaCheck.Kind.ANY_OF || part.kind == SchemaCheck.Kind.GENERIC_ONE_OF) {
                if (choice != null) return false;
                choice = part;
            }
        }
        if (choice == null || shared.size() < 2) return false;
        shared.remove(choice);
        EnumSet<JsonType> allowed = shapes(new SchemaCheck.AllCheck(shared));
        List<SchemaCheck> branches = choice.kind == SchemaCheck.Kind.ANY_OF
                ? ((SchemaCheck.ApplicatorCheck) choice).branches : ((SchemaCheck.GenericOneOfCheck) choice).branches;
        EnumSet<JsonType> seen = EnumSet.noneOf(JsonType.class);
        for (SchemaCheck branch : branches) {
            EnumSet<JsonType> types = shapes(branch);
            types.retainAll(allowed);
            for (JsonType type : types) {
                if (!seen.add(type) && !type.isValue()) return false;
            }
        }
        // Conjoining each candidate with the shared siblings is valid for
        // both anyOf and oneOf. A false sibling makes every candidate false.
        List<SchemaCheck> combined = new ArrayList<>();
        for (SchemaCheck branch : branches) {
            List<SchemaCheck> parts = new ArrayList<>(shared);
            parts.add(branch);
            combined.add(SchemaAssertions.normalize(new SchemaCheck.AllCheck(parts), true));
        }
        choices(combined, uri, choice.diagnostic);
        return true;
    }

    // A container needs a unique candidate before consumption. Overlapping
    // scalar candidates reuse the original anyOf/oneOf predicate on one read.
    private void choices(List<SchemaCheck> branches, String uri) {
        choices(branches, uri, check.diagnostic);
    }

    private void choices(List<SchemaCheck> branches, String uri, SchemaCheck.Diagnostic diagnostic) {
        List<EnumSet<JsonType>> candidates = new ArrayList<>();
        EnumSet<JsonType> seen = EnumSet.noneOf(JsonType.class);
        EnumSet<JsonType> overlap = EnumSet.noneOf(JsonType.class);
        for (SchemaCheck branch : branches) {
            EnumSet<JsonType> types = shapes(branch);
            candidates.add(types);
            for (JsonType type : types) if (!seen.add(type)) overlap.add(type);
        }
        if (overlap.contains(JsonType.OBJECT) || overlap.contains(JsonType.ARRAY)) {
            buffer(diagnostic, uri, diagnostic.keyword);
            return;
        }
        dispatch = new LinkedHashMap<>();
        for (int i = 0; i < branches.size(); i++) {
            EnumSet<JsonType> types = candidates.get(i);
            types.removeAll(overlap);
            if (!types.isEmpty()) {
                dispatch.put(child(branches.get(i), uri, diagnostic.keyword + "/" + i), types);
            }
        }
        if (!overlap.isEmpty()) dispatch.put(null, overlap);
    }

    static EnumSet<JsonType> shapes(SchemaCheck check) {
        return SchemaTypeDomain.shapes(check);
    }

    private void collect(SchemaCheck part, String uri) {
        if (materialize) return;
        switch (part.kind) {
            case PASS:
            case REJECT:
                if (part != check) buffer(part.diagnostic, uri, "combined assertions");
                return;
            case ALL_OF:
                for (SchemaCheck branch : ((SchemaCheck.ApplicatorCheck) part).branches) collect(branch, uri);
                return;
            case ALL:
                for (SchemaCheck sibling : ((SchemaCheck.AllCheck) part).checks) collect(sibling, uri);
                return;
            case TYPE:
                if (type != null) buffer(part.diagnostic, uri, "type");
                type = (SchemaCheck.TypeCheck) part;
                return;
            case LITERAL:
                literal = (SchemaCheck.LiteralCheck) part;
                for (Object candidate : literal.values) {
                    if (!JsonType.of(candidate).isValue()) buffer(part.diagnostic, uri, "literal");
                }
                return;
            case SHAPE_GUARD:
                SchemaCheck assertion = ((SchemaCheck.ShapeGuard) part).child;
                switch (assertion.kind) {
                    case STRING:
                        if (string != null) buffer(null, uri, "combined string checks");
                        string = (SchemaCheck.StringCheck) assertion;
                        return;
                    case NUMBER:
                        if (number != null) buffer(null, uri, "combined number checks");
                        number = (SchemaCheck.NumberCheck) assertion;
                        return;
                    case ARRAY:
                        SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) assertion;
                        arrays.add(array);
                        if (array.uniqueItems) buffer(array.uniqueItemsDiagnostic, uri, "uniqueItems");
                        if (array.contains != null && (array.minContains > 0 || array.maxContains != null)) {
                            if (contains != null) buffer(null, uri, "combined contains checks");
                            contains = array;
                        }
                        return;
                    case OBJECT:
                        SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) assertion;
                        if (!objects.isEmpty() && (!object.patternProperties.isEmpty()
                                || !objects.get(0).patternProperties.isEmpty())) {
                            patternMembers = true;
                        }
                        objects.add(object);
                        if (!object.dependentSchemas.isEmpty()) buffer(null, uri, "dependentSchemas");
                        // Multiple selectors may select the same member.
                        // Switch to a shared read at that member boundary.
                        if (object.patternProperties.size() > 1 ||
                                (!object.patternProperties.isEmpty() && !object.properties.isEmpty())) {
                            patternMembers = true;
                        }
                        return;
                    default:
                        throw new IllegalStateException("Unexpected schema shape: " + assertion.kind);
                }
            default:
                buffer(part.diagnostic, uri, part.kind == SchemaCheck.Kind.IF_THEN_ELSE ? "if" : part.kind.name());
        }
    }

    private void buffer(SchemaCheck.Diagnostic diagnostic, String uri, String keyword) {
        materialize = true;
        if (obstacle == null) {
            obstacle = diagnostic == null ? keyword + " at " + uri
                    : diagnostic.keyword + " at " + diagnostic.resourceUri + "#" + diagnostic.keywordPointer;
        }
    }
}
