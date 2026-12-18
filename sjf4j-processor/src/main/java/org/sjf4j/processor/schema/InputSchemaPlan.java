package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    final List<ObjectPredicate> predicates = new ArrayList<>();
    final Map<String, InputPredicatePlan> projections = new LinkedHashMap<>();
    InputSelectorPlan selectors;
    InputPredicatePlan referenceProjection;
    private final boolean booleanMethod;
    private final boolean patternPresence;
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
    private final Map<SchemaCheck, InputSchemaPlan> references;
    InputSchemaPlan target;
    Map<InputSchemaPlan, EnumSet<JsonType>> dispatch;
    boolean scalarPredicate;
    boolean materialize;
    String obstacle;

    InputSchemaPlan(SchemaCheck check, String uri, boolean booleanMethod, boolean patternPresence) {
        this(check, uri, new IdentityHashMap<>(), booleanMethod, patternPresence);
    }

    private InputSchemaPlan(SchemaCheck check, String uri, Map<SchemaCheck, InputSchemaPlan> references, boolean booleanMethod, boolean patternPresence) {
        this.booleanMethod = booleanMethod;
        this.patternPresence = patternPresence;
        this.check = check;
        this.references = references;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            // Only recursive edges survive SchemaCompiler's static inlining.
            references.put(ref, this);
            target = new InputSchemaPlan(checkedTarget(ref), ref.uri, references, booleanMethod, patternPresence);
            obstacle = target.obstacle;
            return;
        }
        if ((check.kind == SchemaCheck.Kind.ANY_OF || check.kind == SchemaCheck.Kind.GENERIC_ONE_OF)
                && !(booleanMethod && usablePredicate(ObjectPredicate.of(check, true)))) {
            choices(check.kind == SchemaCheck.Kind.ANY_OF ? ((SchemaCheck.ApplicatorCheck) check).branches
                    : ((SchemaCheck.GenericOneOfCheck) check).branches, uri);
            tryReferenceProjection();
            return;
        }
        collect(check, uri);
        if (materialize && shapes(check).stream().allMatch(JsonType::isValue)) {
            // The original predicate can evaluate all siblings on the same scalar.
            materialize = false;
            scalarPredicate = true;
            obstacle = null;
        }
        if (materialize || scalarPredicate || literal != null) {
            tryReferenceProjection();
            return;
        }
        boolean branchSelectors = predicates.stream().anyMatch(ObjectPredicate::hasSelectors);
        boolean competingSelectors = (patternMembers || predicates.stream().anyMatch(predicate -> !predicate.values.isEmpty()))
                && objects.stream().anyMatch(object -> object.patternProperties.stream()
                .anyMatch(pattern -> pattern.check.kind != SchemaCheck.Kind.PASS));
        if (patternPresence && booleanMethod && (branchSelectors || competingSelectors)) {
            selectors = InputSelectorPlan.project(objects, predicates);
            if (selectors != null) {
                if (!arrays.isEmpty()) planArray(uri);
                return;
            }
            if (branchSelectors) {
                buffer(null, uri, "object selector predicate");
                tryReferenceProjection();
                return;
            }
        }
        if (objects.isEmpty() && !predicates.isEmpty()) planObject(uri);
        if (!objects.isEmpty()) {
            SchemaCheck.ObjectCheck first = objects.get(0);
            // Coverage-only selectors can share the named-member dispatch
            // with observed conditional properties (no competing value read).
            if (!patternMembers && !first.patternProperties.isEmpty()
                    && first.patternProperties.stream().allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS)
                    && predicates.stream().anyMatch(predicate -> !predicate.values.isEmpty())) {
                patternMembers = true;
            }
            if (patternMembers) {
                planPatternedObject(uri);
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
        planObservedMembers(uri);
        tryReferenceProjection();
    }

    // A same-instance reference plus adjacent assertions, or competing
    // recursive candidates, cannot use a fail-fast single-result helper.
    // Recover the entire pure verdict only if an existing boundary failed.
    private void tryReferenceProjection() {
        if (!materialize || obstacle == null || !booleanMethod || !patternPresence) return;
        InputPredicatePlan projection = InputPredicatePlan.project(Collections.singletonList(check));
        if (projection == null || !projection.usesReferences || !projection.structural()) return;
        referenceProjection = projection;
        materialize = false;
        obstacle = null;
    }

    private void planObservedMembers(String uri) {
        Map<String, List<SchemaCheck>> selected = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (SchemaCheck.PropertyCheck property : predicate.values)
                selected.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(property.check);
        }
        for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
            String name = entry.getKey();
            InputSchemaPlan ordinary = observedMember(name);
            if (pattern != null || patternMembers && !properties.containsKey(name)) {
                buffer(null, uri, "conditional member " + name);
                return;
            }
            List<SchemaCheck> checks = entry.getValue();
            boolean structural = checks.stream().anyMatch(check -> !ObjectPredicate.scalar(check, true));
            boolean ordinaryStructural = ordinary != null && !ObjectPredicate.scalar(ordinary.check);
            if (patternPresence && (structural || ordinaryStructural)) {
                if (ordinary != null) checks.add(ordinary.check);
                InputPredicatePlan projection = InputPredicatePlan.project(checks);
                if (projection != null && projection.structural()) {
                    projections.put(name, projection);
                    continue;
                }
            }
            // Competing selectors and unproved structural checks retain the
            // previous boundary. A deferred member never buffers its siblings.
            if (ordinaryStructural) {
                buffer(null, uri, "conditional member " + name);
                return;
            }
            if (structural && obstacle == null)
                obstacle = "conditional member at " + SchemaCompiler.keywordUri(uri,
                        "properties/" + name.replace("~", "~0").replace("/", "~1"));
        }
    }

    InputSchemaPlan observedMember(String name) {
        return properties.containsKey(name) ? properties.get(name) : additional;
    }

    private void planPatternedObject(String uri) {
        // Only value-bearing patterns can compete with a named assertion.
        // Coverage-only patterns matter solely to their local unmatched check.
        boolean coverageOnly = objects.stream().allMatch(object -> object.patternProperties.stream()
                .allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS));
        if (coverageOnly) planObject(uri);
        else properties = new LinkedHashMap<>();

        List<SchemaCheck> remaining = new ArrayList<>();
        for (SchemaCheck.ObjectCheck object : objects) {
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (!properties.containsKey(property.name)) remaining.add(property.check);
            }
            for (SchemaCheck.PatternProperty pattern : object.patternProperties) {
                if (pattern.check.kind != SchemaCheck.Kind.PASS) remaining.add(pattern.check);
            }
            if (object.additionalPropertiesCheck != null
                    && object.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS)
                remaining.add(object.additionalPropertiesCheck);
        }
        if (remaining.size() == 1) {
            patternedValue = child(remaining.get(0), uri, "patternProperties");
        } else if (remaining.size() > 1 && obstacle == null) {
            obstacle = "patternProperties member at " + uri;
        }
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
        Set<String> conditional = new HashSet<>();
        for (SchemaCheck.ObjectCheck object : objects) {
            SchemaCheck other = object.additionalPropertiesFalse
                    ? new SchemaCheck.Reject(object.additionalPropertiesDiagnostic) : object.additionalPropertiesCheck;
            if (other != null) unmatched.add(other);
            for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
                if (!object.allowedNames.contains(entry.getKey())) {
                    if (other != null) {
                        if (object.patternProperties.isEmpty()) entry.getValue().add(other);
                        else conditional.add(entry.getKey());
                    }
                }
            }
            for (SchemaCheck.PropertyCheck property : object.properties) {
                selected.get(property.name).add(property.check);
            }
        }
        for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
            String name = entry.getKey();
            if (conditional.contains(name)) continue;
            SchemaCheck member = conjunction(entry.getValue());
            if (patternMembers || member != null || !unmatched.isEmpty()) {
                properties.put(name, child(member, uri,
                        "properties/" + name.replace("~", "~0").replace("/", "~1")));
            }
        }
        if (!patternMembers) additional = child(conjunction(unmatched), uri, "additionalProperties");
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
            List<InputSchemaPlan> candidates = new ArrayList<>(prefix);
            candidates.add(items);
            for (InputSchemaPlan item : candidates) {
                if (!containerCandidate(item)) continue;
                if (booleanMethod && patternPresence) {
                    List<SchemaCheck> checks = new ArrayList<>();
                    checks.add(contains.contains);
                    if (item != null) checks.add(item.check);
                    InputPredicatePlan projection = InputPredicatePlan.project(checks);
                    if (projection != null && projection.usesReferences && projection.structural()) {
                        if (containsProjections == null) containsProjections = new IdentityHashMap<>();
                        containsProjections.put(item, projection);
                        continue;
                    }
                }
                if (obstacle == null) obstacle = "contains candidate at " + SchemaCompiler.keywordUri(uri, "contains");
            }
        }
    }

    InputPredicatePlan containsProjection(InputSchemaPlan item) {
        return containsProjections == null ? null : containsProjections.get(item);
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
        if (bound != null) {
            if (obstacle == null) obstacle = bound.obstacle;
            return bound;
        }
        InputSchemaPlan child = new InputSchemaPlan(check, SchemaCompiler.keywordUri(uri, keyword), references, booleanMethod, patternPresence);
        if (check.sharedReference) references.put(check, child);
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

    static boolean sameInstance(SchemaCheck part, Map<SchemaCheck, Boolean> active) {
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

    private boolean usablePredicate(ObjectPredicate predicate) {
        // A custom regex engine can reject a match at runtime. Do not eagerly
        // probe names or widen deferred value boundaries with such an engine.
        return predicate != null && (patternPresence || !predicate.hasSelectors() && predicate.patterns.isEmpty()
                && predicate.closed.stream().allMatch(object -> object.patternProperties.isEmpty())
                && predicate.values.stream().allMatch(property -> ObjectPredicate.scalar(property.check)));
    }

    private void collect(SchemaCheck part, String uri) {
        if (materialize) return;
        if (booleanMethod && ObjectPredicate.applicator(part)) {
            ObjectPredicate predicate = ObjectPredicate.of(part, true);
            // Conjunctive structural checks already have a direct consuming
            // plan. Only alternatives/guards need deferred branch results.
            if (usablePredicate(predicate) && (part.kind != SchemaCheck.Kind.ALL_OF
                    || !predicate.hasSelectors() && predicate.closed.isEmpty() && predicate.values.stream()
                    .allMatch(property -> ObjectPredicate.scalar(property.check)))) {
                predicates.add(predicate);
                return;
            }
        }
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
                        for (SchemaCheck.DependentSchema dependency : object.dependentSchemas) {
                            ObjectPredicate predicate = booleanMethod ? ObjectPredicate.ofDependency(dependency) : null;
                            if (!usablePredicate(predicate)) buffer(null, uri, "dependentSchemas");
                            else predicates.add(predicate);
                        }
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
