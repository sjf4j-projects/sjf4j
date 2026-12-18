package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.schema.InputPredicatePlan.Probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.sjf4j.processor.schema.InputSchemaPlan.candidateShapes;
import static org.sjf4j.processor.schema.InputSchemaPlan.shapes;
import static org.sjf4j.processor.schema.InputSchemaPlan.tokenPredicate;

/** Chooses consuming operations and materialization boundaries before emission. */
final class InputSchemaCompiler {
    private final boolean booleanMethod;
    private final boolean patternPresence;
    private final Map<SchemaCheck, InputSchemaPlan> references = new IdentityHashMap<>();

    private InputSchemaCompiler(boolean booleanMethod, boolean patternPresence) {
        this.booleanMethod = booleanMethod;
        this.patternPresence = patternPresence;
    }

    static InputSchemaPlan compile(SchemaCheck check, String uri, boolean booleanMethod, boolean patternPresence) {
        return new InputSchemaCompiler(booleanMethod, patternPresence).compileNode(check, uri);
    }

    private InputSchemaPlan compileNode(SchemaCheck check, String uri) {
        InputSchemaPlan plan = new InputSchemaPlan(check);
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            // Only recursive edges survive SchemaCompiler's static inlining.
            references.put(ref, plan);
            plan.target = compileNode(ref.target, ref.uri);
            return plan;
        }
        if ((check.kind == SchemaCheck.Kind.ANY_OF || check.kind == SchemaCheck.Kind.GENERIC_ONE_OF)
                && !(booleanMethod && usablePredicate(ObjectPredicate.of(check, true)))) {
            choices(plan, check.kind == SchemaCheck.Kind.ANY_OF ? ((SchemaCheck.ApplicatorCheck) check).branches
                    : ((SchemaCheck.GenericOneOfCheck) check).branches, uri);
            tryReferenceProjection(plan);
            return plan;
        }
        collect(plan, check, uri);
        if (plan.materialize && shapes(check).stream().allMatch(JsonType::isValue)) {
            // The original predicate can evaluate all siblings on the same scalar.
            plan.materialize = false;
            plan.scalarPredicate = true;
            plan.obstacle = null;
        }
        if (plan.materialize || plan.scalarPredicate || plan.literal != null) {
            tryReferenceProjection(plan);
            return plan;
        }
        boolean branchSelectors = plan.predicates.stream().anyMatch(ObjectPredicate::hasSelectors);
        boolean competingSelectors = (plan.patternMembers || plan.predicates.stream().anyMatch(predicate -> !predicate.values.isEmpty()))
                && plan.objects.stream().anyMatch(object -> object.patternProperties.stream()
                .anyMatch(pattern -> pattern.check.kind != SchemaCheck.Kind.PASS));
        if (patternPresence && booleanMethod && (branchSelectors || competingSelectors)) {
            plan.selectors = InputPredicateCompiler.compileSelectors(plan.objects, plan.predicates);
            if (plan.selectors != null) {
                if (!plan.arrays.isEmpty()) planArray(plan, uri);
                return plan;
            }
            if (branchSelectors) {
                buffer(plan, null, uri, "object selector predicate");
                tryReferenceProjection(plan);
                return plan;
            }
        }
        planObjectMembers(plan, uri);
        if (!plan.arrays.isEmpty()) planArray(plan, uri);
        planObservedMembers(plan, uri);
        tryReferenceProjection(plan);
        return plan;
    }

    // A same-instance reference plus adjacent assertions, or competing
    // recursive candidates, cannot use a fail-fast single-result helper.
    // Recover the entire pure verdict only if an existing boundary failed.
    private void tryReferenceProjection(InputSchemaPlan plan) {
        if (!plan.materialize || plan.obstacle == null || !booleanMethod || !patternPresence) return;
        InputPredicatePlan projection = InputPredicateCompiler.compileReferenceProjection(
                Collections.singletonList(new Probe(plan.check, false)));
        if (projection == null) return;
        plan.referenceProjection = projection;
        plan.materialize = false;
        plan.obstacle = null;
    }

    private void planObjectMembers(InputSchemaPlan plan, String uri) {
        if (plan.objects.isEmpty() && !plan.predicates.isEmpty()) planNamedMembers(plan, uri);
        if (!plan.objects.isEmpty()) {
            SchemaCheck.ObjectCheck first = plan.objects.get(0);
            // Coverage-only selectors can share the named-member dispatch
            // with observed conditional properties (no competing value read).
            if (!plan.patternMembers && !first.patternProperties.isEmpty()
                    && first.patternProperties.stream().allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS)
                    && plan.predicates.stream().anyMatch(predicate -> !predicate.values.isEmpty())) {
                plan.patternMembers = true;
            }
            if (plan.patternMembers) {
                planPatternedObject(plan, uri);
            } else if (first.patternProperties.isEmpty()) planNamedMembers(plan, uri);
            else {
                plan.properties = new LinkedHashMap<>();
                for (SchemaCheck.PropertyCheck property : first.properties)
                    plan.properties.put(property.name, child(property.check, uri, "properties/" + property.name));
                plan.additional = child(first.additionalPropertiesCheck, uri, "additionalProperties");
                plan.pattern = child(first.patternProperties.get(0).check, uri, "patternProperties");
            }
        }
    }

    private void planObservedMembers(InputSchemaPlan plan, String uri) {
        Map<String, List<SchemaCheck>> selected = new LinkedHashMap<>();
        for (ObjectPredicate predicate : plan.predicates) {
            for (SchemaCheck.PropertyCheck property : predicate.values)
                selected.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(property.check);
        }
        for (Map.Entry<String, List<SchemaCheck>> entry : selected.entrySet()) {
            String name = entry.getKey();
            InputSchemaPlan ordinary = plan.observedMember(name);
            if (plan.pattern != null || plan.patternMembers && !plan.properties.containsKey(name)) {
                buffer(plan, null, uri, "conditional member " + name);
                return;
            }
            List<SchemaCheck> checks = entry.getValue();
            boolean structural = checks.stream().anyMatch(check -> !InputPredicatePlan.scalarOrShape(check, true));
            boolean ordinaryStructural = ordinary != null && !InputPredicatePlan.scalarOrShape(ordinary.check);
            if (patternPresence && (structural || ordinaryStructural)) {
                List<Probe> probes = new ArrayList<>();
                for (SchemaCheck candidate : checks) probes.add(new Probe(candidate, false));
                if (ordinary != null) probes.add(new Probe(ordinary.check, true));
                InputPredicatePlan projection = InputPredicateCompiler.compile(probes);
                if (projection != null && projection.structural()) {
                    plan.projections.put(name, projection);
                    continue;
                }
            }
            // Competing selectors and unproved structural checks retain the
            // previous boundary. A deferred member never buffers its siblings.
            if (ordinaryStructural) {
                buffer(plan, null, uri, "conditional member " + name);
                return;
            }
            if (structural && plan.obstacle == null)
                plan.obstacle = "conditional member at " + SchemaCompiler.keywordUri(uri,
                        "properties/" + name.replace("~", "~0").replace("/", "~1"));
        }
    }

    private void planPatternedObject(InputSchemaPlan plan, String uri) {
        // Only value-bearing patterns can compete with a named assertion.
        // Coverage-only patterns matter solely to their local unmatched check.
        boolean coverageOnly = plan.objects.stream().allMatch(object -> object.patternProperties.stream()
                .allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS));
        if (coverageOnly) planNamedMembers(plan, uri);
        else plan.properties = new LinkedHashMap<>();

        List<SchemaCheck> remaining = new ArrayList<>();
        for (SchemaCheck.ObjectCheck object : plan.objects) {
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (!plan.properties.containsKey(property.name)) remaining.add(property.check);
            }
            for (SchemaCheck.PatternProperty pattern : object.patternProperties) {
                if (pattern.check.kind != SchemaCheck.Kind.PASS) remaining.add(pattern.check);
            }
            if (object.additionalPropertiesCheck != null
                    && object.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS)
                remaining.add(object.additionalPropertiesCheck);
        }
        if (remaining.size() == 1) {
            plan.patternedValue = child(remaining.get(0), uri, "patternProperties");
        } else if (remaining.size() > 1 && plan.obstacle == null) {
            plan.obstacle = "patternProperties member at " + uri;
        }
    }

    private void planNamedMembers(InputSchemaPlan plan, String uri) {
        plan.properties = new LinkedHashMap<>();
        // Each scope keeps its own additionalProperties boundary. A projected
        // unevaluatedProperties check already carries its proven covered names.
        Map<String, List<SchemaCheck>> selected = new LinkedHashMap<>();
        for (SchemaCheck.ObjectCheck object : plan.objects) {
            for (String name : object.allowedNames) selected.putIfAbsent(name, new ArrayList<>());
        }
        List<SchemaCheck> unmatched = new ArrayList<>();
        Set<String> conditional = new HashSet<>();
        for (SchemaCheck.ObjectCheck object : plan.objects) {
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
            if (plan.patternMembers || member != null || !unmatched.isEmpty()) {
                plan.properties.put(name, child(member, uri,
                        "properties/" + name.replace("~", "~0").replace("/", "~1")));
            }
        }
        if (!plan.patternMembers) plan.additional = child(conjunction(unmatched), uri, "additionalProperties");
    }

    private void planArray(InputSchemaPlan plan, String uri) {
        plan.prefix = new ArrayList<>();
        int length = 0;
        for (SchemaCheck.ArrayCheck array : plan.arrays) length = Math.max(length, array.prefixItems.size());
        for (int i = 0; i <= length; i++) {
            List<SchemaCheck> checks = new ArrayList<>();
            for (SchemaCheck.ArrayCheck array : plan.arrays) {
                SchemaCheck check = i < array.prefixItems.size() ? array.prefixItems.get(i) : array.items;
                if (check != null) checks.add(check);
            }
            SchemaCheck check = conjunction(checks);
            boolean last = i == length;
            InputSchemaPlan item = child(check, uri, last ? "items" : "prefixItems/" + i);
            if (last) plan.items = item;
            else plan.prefix.add(item);
        }
        if (plan.contains != null && !tokenPredicate(plan.contains.contains)) {
            List<InputSchemaPlan> candidates = new ArrayList<>(plan.prefix);
            candidates.add(plan.items);
            for (InputSchemaPlan item : candidates) {
                if (!containerCandidate(plan, item)) continue;
                if (booleanMethod && patternPresence) {
                    List<Probe> checks = new ArrayList<>();
                    checks.add(new Probe(plan.contains.contains, false));
                    if (item != null) checks.add(new Probe(item.check, true));
                    InputPredicatePlan projection = InputPredicateCompiler.compileReferenceProjection(checks);
                    if (projection != null) {
                        if (plan.containsProjections == null) plan.containsProjections = new IdentityHashMap<>();
                        plan.containsProjections.put(item, projection);
                        continue;
                    }
                }
                if (plan.obstacle == null) plan.obstacle = "contains candidate at " + SchemaCompiler.keywordUri(uri, "contains");
            }
        }
    }

    private boolean containerCandidate(InputSchemaPlan plan, InputSchemaPlan item) {
        EnumSet<JsonType> types = candidateShapes(plan.contains.contains, item);
        return types.contains(JsonType.OBJECT) || types.contains(JsonType.ARRAY);
    }

    private static SchemaCheck conjunction(List<SchemaCheck> checks) {
        checks.removeIf(check -> check.kind == SchemaCheck.Kind.PASS);
        // A rejection makes the entire conjunction fail, before reading it.
        for (SchemaCheck check : checks) if (check.kind == SchemaCheck.Kind.REJECT) return check;
        return checks.isEmpty() ? null : checks.size() == 1 ? checks.get(0) : new SchemaCheck.AllCheck(checks);
    }

    private InputSchemaPlan child(SchemaCheck check, String uri, String keyword) {
        if (check == null) return null;
        InputSchemaPlan bound = references.get(check);
        if (bound != null) return bound;
        InputSchemaPlan child = compileNode(check, SchemaCompiler.keywordUri(uri, keyword));
        if (check.sharedReference) references.put(check, child);
        return child;
    }

    // A container needs a unique candidate before consumption. Overlapping
    // scalar candidates reuse the original anyOf/oneOf predicate on one read.
    private void choices(InputSchemaPlan plan, List<SchemaCheck> branches, String uri) {
        Map<SchemaCheck, EnumSet<JsonType>> candidates = new LinkedHashMap<>();
        EnumSet<JsonType> seen = EnumSet.noneOf(JsonType.class);
        EnumSet<JsonType> overlap = EnumSet.noneOf(JsonType.class);
        for (SchemaCheck branch : branches) {
            EnumSet<JsonType> types = shapes(branch);
            candidates.put(branch, types);
            for (JsonType type : types) if (!seen.add(type)) overlap.add(type);
        }
        if (overlap.contains(JsonType.OBJECT) || overlap.contains(JsonType.ARRAY)) {
            buffer(plan, plan.check.diagnostic, uri, plan.check.diagnostic.keyword);
            return;
        }
        plan.dispatch = new LinkedHashMap<>();
        int index = 0;
        for (Map.Entry<SchemaCheck, EnumSet<JsonType>> entry : candidates.entrySet()) {
            EnumSet<JsonType> types = entry.getValue();
            types.removeAll(overlap);
            if (!types.isEmpty()) {
                plan.dispatch.put(child(entry.getKey(), uri, plan.check.diagnostic.keyword + "/" + index), types);
            }
            index++;
        }
        if (!overlap.isEmpty()) plan.dispatch.put(null, overlap);
    }

    private boolean usablePredicate(ObjectPredicate predicate) {
        // A custom regex engine can reject a match at runtime. Do not eagerly
        // probe names or widen deferred value boundaries with such an engine.
        return predicate != null && (patternPresence || !predicate.hasSelectors() && predicate.patterns.isEmpty()
                && predicate.closed.stream().allMatch(object -> object.patternProperties.isEmpty())
                && predicate.values.stream().allMatch(property -> InputPredicatePlan.scalarOrShape(property.check)));
    }

    private void collect(InputSchemaPlan plan, SchemaCheck part, String uri) {
        if (plan.materialize) return;
        if (booleanMethod && ObjectPredicate.applicator(part)) {
            ObjectPredicate predicate = ObjectPredicate.of(part, true);
            // Conjunctive structural checks already have a direct consuming
            // plan. Only alternatives/guards need deferred branch results.
            if (usablePredicate(predicate) && (part.kind != SchemaCheck.Kind.ALL_OF
                    || !predicate.hasSelectors() && predicate.closed.isEmpty() && predicate.values.stream()
                    .allMatch(property -> InputPredicatePlan.scalarOrShape(property.check)))) {
                plan.predicates.add(predicate);
                return;
            }
        }
        switch (part.kind) {
            case PASS:
            case REJECT:
                if (part != plan.check) buffer(plan, part.diagnostic, uri, "combined assertions");
                return;
            case ALL_OF:
                for (SchemaCheck branch : ((SchemaCheck.ApplicatorCheck) part).branches) collect(plan, branch, uri);
                return;
            case ALL:
                for (SchemaCheck sibling : ((SchemaCheck.AllCheck) part).checks) collect(plan, sibling, uri);
                return;
            case TYPE:
                if (plan.type != null) buffer(plan, part.diagnostic, uri, "type");
                plan.type = (SchemaCheck.TypeCheck) part;
                return;
            case LITERAL:
                plan.literal = (SchemaCheck.LiteralCheck) part;
                for (Object candidate : plan.literal.values) {
                    if (!JsonType.of(candidate).isValue()) buffer(plan, part.diagnostic, uri, "literal");
                }
                return;
            case SHAPE_GUARD:
                SchemaCheck assertion = ((SchemaCheck.ShapeGuard) part).child;
                switch (assertion.kind) {
                    case STRING:
                        if (plan.string != null) buffer(plan, null, uri, "combined string checks");
                        plan.string = (SchemaCheck.StringCheck) assertion;
                        return;
                    case NUMBER:
                        if (plan.number != null) buffer(plan, null, uri, "combined number checks");
                        plan.number = (SchemaCheck.NumberCheck) assertion;
                        return;
                    case ARRAY:
                        SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) assertion;
                        plan.arrays.add(array);
                        if (array.uniqueItems) buffer(plan, array.uniqueItemsDiagnostic, uri, "uniqueItems");
                        if (array.contains != null && (array.minContains > 0 || array.maxContains != null)) {
                            if (plan.contains != null) buffer(plan, null, uri, "combined contains checks");
                            plan.contains = array;
                        }
                        return;
                    case OBJECT:
                        SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) assertion;
                        if (!plan.objects.isEmpty() && (!object.patternProperties.isEmpty()
                                || !plan.objects.get(0).patternProperties.isEmpty())) {
                            plan.patternMembers = true;
                        }
                        plan.objects.add(object);
                        for (SchemaCheck.DependentSchema dependency : object.dependentSchemas) {
                            ObjectPredicate predicate = booleanMethod ? ObjectPredicate.ofDependency(dependency) : null;
                            if (!usablePredicate(predicate)) buffer(plan, null, uri, "dependentSchemas");
                            else plan.predicates.add(predicate);
                        }
                        // Multiple selectors may select the same member.
                        // Switch to a shared read at that member boundary.
                        if (object.patternProperties.size() > 1 ||
                                (!object.patternProperties.isEmpty() && !object.properties.isEmpty())) {
                            plan.patternMembers = true;
                        }
                        return;
                    default:
                        throw new IllegalStateException("Unexpected schema shape: " + assertion.kind);
                }
            default:
                buffer(plan, part.diagnostic, uri, part.kind == SchemaCheck.Kind.IF_THEN_ELSE ? "if" : part.kind.name());
        }
    }

    private void buffer(InputSchemaPlan plan, SchemaCheck.Diagnostic diagnostic, String uri, String keyword) {
        plan.materialize = true;
        if (plan.obstacle == null) {
            plan.obstacle = diagnostic == null ? keyword + " at " + uri
                    : diagnostic.keyword + " at " + diagnostic.resourceUri + "#" + diagnostic.keywordPointer;
        }
    }
}
