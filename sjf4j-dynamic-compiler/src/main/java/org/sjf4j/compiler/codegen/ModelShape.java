package org.sjf4j.compiler.codegen;

import org.sjf4j.JsonType;
import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Conservative representation hints over same-instance schema assertions.
 * Type sets describe possible JSON representations, not validation results.
 * Composition remains in the original SchemaPlan.
 */
final class ModelShape {
    static final int STRING = 1;
    static final int BOOLEAN = 2;
    static final int NUMBER = 4;
    static final int ARRAY = 8;
    static final int OBJECT = 16;
    static final int NULL = 32;
    static final int ANY = STRING | BOOLEAN | NUMBER | ARRAY | OBJECT | NULL;

    final Set<Evaluator.PropertiesEvaluator> properties = new LinkedHashSet<>();
    boolean closed;
    boolean rawValue;
    boolean rawMembers;
    boolean rawItems;
    // Names whose presence or value can influence a same-instance assertion.
    final Set<String> observedNames = new LinkedHashSet<>();
    private final Set<String> requiredNames = new LinkedHashSet<>();
    private boolean observesUnknownNames;
    private boolean localCoverage;

    // Observer scopes do not establish an unconditional shape or closure.
    private final Set<Evaluator.PropertiesEvaluator> observedProperties = new LinkedHashSet<>();
    private final Set<SchemaPlan> observed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<SchemaPlan, Boolean> scanned = new IdentityHashMap<>();
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

    static ModelShape inspect(ModelScope scope) {
        ModelShape result = new ModelShape();
        result.closed = result.collectScope(scope);
        // A local unevaluated* predicate may delegate its own subplan to
        // Runtime. That subplan cannot see the absence rules contributed by
        // another child scope. Preserve physical membership at this boundary.
        if (result.localCoverage && (scope.op == ModelScope.Op.ALL
                || scope.op == ModelScope.Op.ALTERNATIVES)) result.rawValue = true;
        return result;
    }

    private boolean collectScope(ModelScope scope) {
        switch (scope.op) {
            case ANY: return false;
            case UNKNOWN:
                observesUnknownNames = true;
                return false;
            case NEVER: return true;
            case PLAN: return collect(scope.plan, true);
            case ALL: case ALTERNATIVES:
                boolean closed = scope.op == ModelScope.Op.ALTERNATIVES;
                for (ModelScope child : scope.children) {
                    boolean childClosed = collectScope(child);
                    if (scope.op == ModelScope.Op.ALL) closed |= childClosed;
                    else closed &= childClosed;
                }
                return closed;
            default: throw new AssertionError(scope.op);
        }
    }

    private boolean collect(SchemaPlan schema, boolean infer) {
        if (schema == null) return false;
        if (schema.schema() instanceof BooleanSchema) return infer && !((BooleanSchema) schema.schema()).booleanValue();
        if (infer) {
            Boolean cached = scanned.get(schema);
            if (cached != null) return cached;
        } else if (observed.contains(schema)) return false;
        if (!active.add(schema)) {
            rawValue = true;
            return false;
        }
        boolean closed = false;
        for (Evaluator evaluator : schema.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) {
                closed |= collect(((Evaluator.RefEvaluator) evaluator).target(), infer);
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                for (SchemaPlan member : ((Evaluator.AllOfEvaluator) evaluator).plans()) closed |= collect(member, infer);
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                closed |= collectAlternatives(((Evaluator.AnyOfEvaluator) evaluator).plans(), infer);
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                closed |= collectAlternatives(((Evaluator.OneOfEvaluator) evaluator).plans(), infer);
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator object = (Evaluator.PropertiesEvaluator) evaluator;
                observedNames.addAll(object.properties().keySet());
                observesUnknownNames |= !trueOrAbsent(object.additionalPropertiesPlan());
                // Pattern matching itself may invoke a configured regex engine.
                observesUnknownNames |= !object.patternProperties().isEmpty();
                if (infer) {
                    properties.add(object);
                    if (object.patternProperties().isEmpty() && types(object.additionalPropertiesPlan()) == 0)
                        closed = true;
                } else observedProperties.add(object);
            } else if (evaluator instanceof Evaluator.RequiredEvaluator) {
                Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) evaluator;
                Collections.addAll(observedNames, required.required());
                if (infer) Collections.addAll(requiredNames, required.required());
                observeDependencies(required.dependentRequired(), infer);
            } else if (evaluator instanceof Evaluator.ObjectEvaluator) {
                Evaluator.ObjectEvaluator object = (Evaluator.ObjectEvaluator) evaluator;
                observesUnknownNames |= object.minProperties() > 0 || object.maxProperties() >= 0;
            } else if (evaluator instanceof Evaluator.PropertyNamesEvaluator) {
                observesUnknownNames = true;
            } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                if (!infer || ((Evaluator.ItemsEvaluator) evaluator).prefixItemsPlans().length != 0) rawItems = true;
            } else if (evaluator instanceof Evaluator.ContainsEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator
                    && ((Evaluator.ArrayEvaluator) evaluator).uniqueItems()) {
                rawItems = true;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
                // Schema-valued coverage checks observe children, not the
                // enclosing representation. Scalar fields remain lossless.
                localCoverage |= unevaluated.unevaluatedPropertiesPlan() != null
                        || unevaluated.unevaluatedItemsPlan() != null;
                observesUnknownNames |= unevaluated.unevaluatedPropertiesPlan() != null;
                rawMembers |= !booleanOrAbsent(unevaluated.unevaluatedPropertiesPlan());
                rawItems |= !booleanOrAbsent(unevaluated.unevaluatedItemsPlan());
            } else if (evaluator instanceof Evaluator.NotEvaluator) {
                collect(((Evaluator.NotEvaluator) evaluator).plan(), false);
            } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) evaluator;
                collect(conditional.ifPlan(), false);
                // The condition observes the original value. Only exhaustive
                // arms contribute a representation, as ordinary alternatives.
                if (infer && conditional.thenPlan() != null && conditional.elsePlan() != null) {
                    closed |= collectAlternatives(
                            new SchemaPlan[]{conditional.thenPlan(), conditional.elsePlan()}, true);
                } else {
                    collect(conditional.thenPlan(), false);
                    collect(conditional.elsePlan(), false);
                }
            } else if (evaluator instanceof Evaluator.DependenciesEvaluator) {
                Evaluator.DependenciesEvaluator dependencies = (Evaluator.DependenciesEvaluator) evaluator;
                observeDependencies(dependencies.dependentRequired(), infer);
                observedNames.addAll(dependencies.dependentPlans().keySet());
                for (SchemaPlan dependent : dependencies.dependentPlans().values())
                    collect(dependent, false);
            } else if (evaluator instanceof Evaluator.DependentSchemasEvaluator) {
                Map<String, SchemaPlan> dependencies = ((Evaluator.DependentSchemasEvaluator) evaluator).dependentPlans();
                observedNames.addAll(dependencies.keySet());
                for (SchemaPlan dependent : dependencies.values()) collect(dependent, false);
            } else if (evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator
                    || evaluator instanceof Evaluator.DynamicRefEvaluator) {
                // Whole-value equality and unresolved rebinding may observe
                // the complete original representation.
                rawValue = true;
            } else if (!(evaluator instanceof Evaluator.TypeEvaluator
                    || evaluator instanceof Evaluator.NumberEvaluator
                    || evaluator instanceof Evaluator.MultipleOfEvaluator
                    || evaluator instanceof Evaluator.StringEvaluator
                    || evaluator instanceof Evaluator.PatternEvaluator
                    || evaluator instanceof Evaluator.FormatEvaluator
                    || evaluator instanceof Evaluator.ContentEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator)) {
                // Unknown evaluators do not establish an elision proof.
                observesUnknownNames = true;
            }
        }
        active.remove(schema);
        if (infer) scanned.put(schema, closed);
        else observed.add(schema);
        return infer && closed;
    }

    private void observeDependencies(Map<String, String[]> dependencies, boolean infer) {
        dependencies.forEach((name, required) -> {
            observedNames.add(name);
            Collections.addAll(observedNames, required);
            if (infer) Collections.addAll(requiredNames, required);
        });
    }

    /** Only assertions that cannot observe any unlisted name admit elision. */
    boolean canSkipUnobserved() {
        return !rawValue && !observesUnknownNames;
    }

    /** Guard a sparse optional member only at a finite, coverage-independent object boundary. */
    boolean canGuardUnprojected(String name) {
        return closed && !rawValue && !localCoverage && !requiredNames.contains(name);
    }

    private static boolean trueOrAbsent(SchemaPlan plan) {
        return plan == null || plan.schema() instanceof BooleanSchema
                && ((BooleanSchema) plan.schema()).booleanValue();
    }

    private static boolean booleanOrAbsent(SchemaPlan plan) {
        return plan == null || plan.schema() instanceof BooleanSchema;
    }

    private boolean collectAlternatives(SchemaPlan[] plans, boolean infer) {
        boolean allClosed = plans.length != 0;
        for (SchemaPlan branch : plans) allClosed &= collect(branch, infer);
        return allClosed;
    }

    /**
     * Overlapping unconditional named scopes can be merged by ModelScope.
     * Independently observed structured children and unanalysed patterns
     * still need the original representation.
     */
    boolean canProjectMember(String name) {
        if (rawMembers) return false;
        for (Evaluator.PropertiesEvaluator observer : observedProperties) {
            if (hasStructuredPattern(observer, name, false)) return false;
            SchemaPlan member = observer.property(name);
            if (!booleanOrAbsent(member != null ? member : observer.additionalPropertiesPlan())) return false;
        }
        for (Evaluator.PropertiesEvaluator object : properties)
            if (hasStructuredPattern(object, name, true)) return false;
        return true;
    }

    private static boolean hasStructuredPattern(Evaluator.PropertiesEvaluator object,
                                                String name, boolean infer) {
        for (Map.Entry<String, SchemaPlan> pattern : object.patternProperties().entrySet()) {
            if (booleanOrAbsent(pattern.getValue())) continue;
            Boolean matches = ModelExtensions.literalMatch(pattern.getKey(), name);
            if (Boolean.FALSE.equals(matches)) continue;
            // A known, same-instance pattern that only observes the child's
            // names can be combined with its explicit value schema. Arbitrary
            // regexes and independent structural observers retain raw storage.
            if (infer && Boolean.TRUE.equals(matches) && nameOnly(pattern.getValue())) continue;
            return true;
        }
        return false;
    }

    private static boolean nameOnly(SchemaPlan plan) {
        for (Evaluator evaluator : plan.evaluators())
            if (!(evaluator instanceof Evaluator.PropertyNamesEvaluator)
                    && !(evaluator instanceof Evaluator.TypeEvaluator)
                    && !(evaluator instanceof Evaluator.RequiredEvaluator)
                    && !(evaluator instanceof Evaluator.ObjectEvaluator)) return false;
        return true;
    }

    static int types(SchemaPlan schema) {
        return new TypeQuery().visit(schema);
    }

    /**
     * Type possibilities are intersected for simultaneous assertions and
     * unioned across alternatives. The absence of a type assertion is ANY,
     * even for schemas containing object- or array-only keywords.
     */
    private static final class TypeQuery {
        private final Map<SchemaPlan, Integer> cached = new IdentityHashMap<>();
        private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

        int visit(SchemaPlan schema) {
            if (schema == null) return ANY;
            if (schema.schema() instanceof BooleanSchema) return ((BooleanSchema) schema.schema()).booleanValue() ? ANY : 0;
            Integer prior = cached.get(schema);
            if (prior != null) return prior;
            if (!active.add(schema)) return ANY;
            int result = ANY;
            for (Evaluator evaluator : schema.evaluators()) {
                if (evaluator instanceof Evaluator.RefEvaluator) {
                    result &= visit(((Evaluator.RefEvaluator) evaluator).target());
                } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                    for (SchemaPlan member : ((Evaluator.AllOfEvaluator) evaluator).plans()) result &= visit(member);
                } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                    result &= union(((Evaluator.AnyOfEvaluator) evaluator).plans());
                } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                    result &= union(((Evaluator.OneOfEvaluator) evaluator).plans());
                } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                    Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) evaluator;
                    result &= visit(conditional.thenPlan()) | visit(conditional.elsePlan());
                } else if (evaluator instanceof Evaluator.TypeEvaluator) {
                    int mask = 0;
                    for (String type : ((Evaluator.TypeEvaluator) evaluator).types()) mask |= mask(type);
                    result &= mask;
                } else if (evaluator instanceof Evaluator.ConstEvaluator) {
                    result &= mask(((Evaluator.ConstEvaluator) evaluator).constValue());
                } else if (evaluator instanceof Evaluator.EnumEvaluator) {
                    int mask = 0;
                    for (Object value : ((Evaluator.EnumEvaluator) evaluator).enumValues()) mask |= mask(value);
                    result &= mask;
                }
            }
            active.remove(schema);
            cached.put(schema, result);
            return result;
        }

        private int union(SchemaPlan[] plans) {
            int result = 0;
            for (SchemaPlan branch : plans) result |= visit(branch);
            return result;
        }
    }

    private static int mask(String type) {
        switch (type) {
            case "string": return STRING;
            case "boolean": return BOOLEAN;
            case "integer":
            case "number": return NUMBER;
            case "array": return ARRAY;
            case "object": return OBJECT;
            case "null": return NULL;
            default: return ANY;
        }
    }

    private static int mask(Object value) {
        // Do not confuse a string literal such as "object" with a type name.
        switch (JsonType.of(value)) {
            case STRING: return STRING;
            case BOOLEAN: return BOOLEAN;
            case NUMBER: return NUMBER;
            case ARRAY: return ARRAY;
            case OBJECT: return OBJECT;
            case NULL: return NULL;
            default: return ANY;
        }
    }
}
