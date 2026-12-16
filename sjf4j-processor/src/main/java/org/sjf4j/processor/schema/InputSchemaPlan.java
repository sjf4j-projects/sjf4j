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
    SchemaCheck.ObjectCheck object;
    SchemaCheck.ArrayCheck array;
    Map<String, InputSchemaPlan> properties;
    List<InputSchemaPlan> prefix;
    InputSchemaPlan items;
    InputSchemaPlan additional;
    InputSchemaPlan pattern;
    private final Map<SchemaCheck, InputSchemaPlan> references;
    InputSchemaPlan target;
    Map<InputSchemaPlan, EnumSet<JsonType>> dispatch;
    boolean scalarPredicate;
    boolean materialize;
    String obstacle;

    InputSchemaPlan(SchemaCheck check, String uri) {
        this(check, uri, new IdentityHashMap<>());
    }

    private InputSchemaPlan(SchemaCheck check, String uri, Map<SchemaCheck, InputSchemaPlan> references) {
        this.check = check;
        this.references = references;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            // Only recursive edges survive SchemaCompiler's static inlining.
            references.put(ref, this);
            target = new InputSchemaPlan(checkedTarget(ref), ref.uri, references);
            obstacle = target.obstacle;
            return;
        }
        if (check.kind == SchemaCheck.Kind.ANY_OF || check.kind == SchemaCheck.Kind.GENERIC_ONE_OF) {
            choices(check.kind == SchemaCheck.Kind.ANY_OF ? ((SchemaCheck.ApplicatorCheck) check).branches
                    : ((SchemaCheck.GenericOneOfCheck) check).branches, uri);
            return;
        }
        collect(check, uri);
        if (materialize && shapes(check).stream().allMatch(JsonType::isValue)) {
            // The original predicate can evaluate all siblings on the same scalar.
            materialize = false;
            scalarPredicate = true;
            obstacle = null;
        }
        if (materialize || scalarPredicate || literal != null) return;
        if (object != null) {
            properties = new LinkedHashMap<>();
            for (SchemaCheck.PropertyCheck property : object.properties) {
                String name = property.name.replace("~", "~0").replace("/", "~1");
                properties.put(property.name, child(property.check, uri, "properties/" + name));
            }
            additional = child(object.additionalPropertiesCheck, uri, "additionalProperties");
            if (!object.patternProperties.isEmpty()) {
                pattern = child(object.patternProperties.get(0).check, uri, "patternProperties");
            }
        }
        if (array != null) {
            prefix = new ArrayList<>();
            for (SchemaCheck item : array.prefixItems) {
                prefix.add(child(item, uri, "prefixItems/" + prefix.size()));
            }
            items = child(array.items, uri, "items");
        }
    }

    private InputSchemaPlan child(SchemaCheck check, String uri, String keyword) {
        if (check == null) return null;
        InputSchemaPlan bound = references.get(check);
        if (bound != null) return bound;
        InputSchemaPlan child = new InputSchemaPlan(check, SchemaCompiler.keywordUri(uri, keyword), references);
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

    // A container needs a unique candidate before consumption. Overlapping
    // scalar candidates reuse the original anyOf/oneOf predicate on one read.
    private void choices(List<SchemaCheck> branches, String uri) {
        Map<SchemaCheck, EnumSet<JsonType>> candidates = new LinkedHashMap<>();
        EnumSet<JsonType> seen = EnumSet.noneOf(JsonType.class);
        EnumSet<JsonType> overlap = EnumSet.noneOf(JsonType.class);
        for (SchemaCheck branch : branches) {
            EnumSet<JsonType> types = shapes(branch);
            candidates.put(branch, types);
            for (JsonType type : types) if (!seen.add(type)) overlap.add(type);
        }
        if (overlap.contains(JsonType.OBJECT) || overlap.contains(JsonType.ARRAY)) {
            buffer(check.diagnostic, uri, check.diagnostic.keyword);
            return;
        }
        dispatch = new LinkedHashMap<>();
        int index = 0;
        for (Map.Entry<SchemaCheck, EnumSet<JsonType>> entry : candidates.entrySet()) {
            EnumSet<JsonType> types = entry.getValue();
            types.removeAll(overlap);
            if (!types.isEmpty()) {
                dispatch.put(child(entry.getKey(), uri, check.diagnostic.keyword + "/" + index), types);
            }
            index++;
        }
        if (!overlap.isEmpty()) dispatch.put(null, overlap);
    }

    /** Only explicit exclusions narrow the set. Shape-specific keywords are conditional. */
    static EnumSet<JsonType> shapes(SchemaCheck check) {
        EnumSet<JsonType> types = EnumSet.noneOf(JsonType.class);
        switch (check.kind) {
            case REJECT:
                return types;
            case REFERENCE:
                return shapes(checkedTarget((SchemaCheck.ReferenceCheck) check));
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
                        if (array != null) buffer(null, uri, "combined array checks");
                        array = (SchemaCheck.ArrayCheck) assertion;
                        if (array.uniqueItems) buffer(array.uniqueItemsDiagnostic, uri, "uniqueItems");
                        if (array.contains != null) buffer(null, uri, "contains");
                        return;
                    case OBJECT:
                        if (object != null) buffer(null, uri, "combined object checks");
                        object = (SchemaCheck.ObjectCheck) assertion;
                        if (!object.dependentSchemas.isEmpty()) buffer(null, uri, "dependentSchemas");
                        // A named schema and a pattern, or several patterns, may
                        // select the same member. Never consume it twice.
                        if (object.patternProperties.size() > 1 ||
                                (!object.patternProperties.isEmpty() && !object.properties.isEmpty())) {
                            buffer(null, uri, "patternProperties");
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
