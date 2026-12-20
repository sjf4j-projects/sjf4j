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
    final Set<Evaluator.ItemsEvaluator> items = new LinkedHashSet<>();
    boolean closed;
    boolean alternatives;
    boolean rawValue;
    boolean rawMembers;
    boolean rawItems;

    // Observer scopes do not establish an unconditional shape or closure.
    private final Set<Evaluator.PropertiesEvaluator> observedProperties = new LinkedHashSet<>();
    private final Set<SchemaPlan> observed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<SchemaPlan, Boolean> scanned = new IdentityHashMap<>();
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

    static ModelShape inspect(SchemaPlan schema) {
        ModelShape result = new ModelShape();
        result.closed = result.collect(schema, true);
        return result;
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
                if (infer) {
                    properties.add(object);
                    if (object.patternProperties().isEmpty() && types(object.additionalPropertiesPlan()) == 0)
                        closed = true;
                } else observedProperties.add(object);
            } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                if (infer) items.add((Evaluator.ItemsEvaluator) evaluator);
                else rawItems = true;
            } else if (evaluator instanceof Evaluator.ContainsEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator
                    && ((Evaluator.ArrayEvaluator) evaluator).uniqueItems()) {
                rawItems = true;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
                // Schema-valued coverage checks observe children, not the
                // enclosing representation. Scalar fields remain lossless.
                rawMembers |= !booleanOrAbsent(unevaluated.unevaluatedPropertiesPlan());
                rawItems |= !booleanOrAbsent(unevaluated.unevaluatedItemsPlan());
            } else if (evaluator instanceof Evaluator.NotEvaluator) {
                collect(((Evaluator.NotEvaluator) evaluator).plan(), false);
            } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) evaluator;
                collect(conditional.ifPlan(), false);
                collect(conditional.thenPlan(), false);
                collect(conditional.elsePlan(), false);
            } else if (evaluator instanceof Evaluator.DependenciesEvaluator) {
                for (SchemaPlan dependent : ((Evaluator.DependenciesEvaluator) evaluator).dependentPlans().values())
                    collect(dependent, false);
            } else if (evaluator instanceof Evaluator.DependentSchemasEvaluator) {
                for (SchemaPlan dependent : ((Evaluator.DependentSchemasEvaluator) evaluator).dependentPlans().values())
                    collect(dependent, false);
            } else if (evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator
                    || evaluator instanceof Evaluator.DynamicRefEvaluator) {
                // Whole-value equality and unresolved rebinding may observe
                // the complete original representation.
                rawValue = true;
            }
        }
        active.remove(schema);
        if (infer) scanned.put(schema, closed);
        else observed.add(schema);
        return infer && closed;
    }

    private static boolean booleanOrAbsent(SchemaPlan plan) {
        return plan == null || plan.schema() instanceof BooleanSchema;
    }

    private boolean collectAlternatives(SchemaPlan[] plans, boolean infer) {
        if (infer) alternatives = true;
        boolean allClosed = plans.length != 0;
        for (SchemaPlan branch : plans) allClosed &= collect(branch, infer);
        return allClosed;
    }

    /**
     * A child can itself be projected only if one unconditional schema
     * determines its scope. Multiple independent child constraints or
     * alternative branches can observe members missing in that projection.
     */
    SchemaPlan soleMember(String name) {
        if (alternatives || rawMembers) return null;
        for (Evaluator.PropertiesEvaluator observer : observedProperties) {
            // An independently evaluated schema may observe the child's
            // complete structure. Keep only that child raw until scopes merge.
            if (!observer.patternProperties().isEmpty()) return null;
            SchemaPlan member = observer.property(name);
            if (!booleanOrAbsent(member != null ? member : observer.additionalPropertiesPlan())) return null;
        }
        SchemaPlan result = null;
        for (Evaluator.PropertiesEvaluator object : properties) {
            if (!object.patternProperties().isEmpty()) return null;
            SchemaPlan member = object.property(name);
            if (member == null) {
                member = object.additionalPropertiesPlan();
                if (member == null || member.schema() instanceof BooleanSchema
                        && ((BooleanSchema) member.schema()).booleanValue()) continue;
                // An additionalProperties constraint may observe the entire
                // value differently from another named-property schema.
                return null;
            }
            member = ModelPlanner.staticTarget(member);
            if (member == null || result != null && result != member) return null;
            result = member;
        }
        return result;
    }

    SchemaPlan soleItem() {
        if (alternatives || rawItems || rawValue) return null;
        SchemaPlan result = null;
        for (Evaluator.ItemsEvaluator item : items) {
            if (item.prefixItemsPlans().length != 0) return null;
            SchemaPlan member = item.itemsPlan();
            if (member == null) continue;
            member = ModelPlanner.staticTarget(member);
            if (member == null || result != null && result != member) return null;
            result = member;
        }
        return result;
    }

    static int types(SchemaPlan schema) {
        return new TypeQuery(null).visit(schema);
    }

    static int memberTypes(SchemaPlan schema, String name) {
        return new TypeQuery(name).visit(schema);
    }

    /**
     * Type possibilities are intersected for simultaneous assertions and
     * unioned across alternatives. The absence of a type assertion is ANY,
     * even for schemas containing object- or array-only keywords.
     */
    private static final class TypeQuery {
        private final String name;
        private final Map<SchemaPlan, Integer> cached = new IdentityHashMap<>();
        private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

        TypeQuery(String name) {
            this.name = name;
        }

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
                } else if (name != null && evaluator instanceof Evaluator.PropertiesEvaluator) {
                    Evaluator.PropertiesEvaluator object = (Evaluator.PropertiesEvaluator) evaluator;
                    SchemaPlan member = object.property(name);
                    if (member != null) result &= types(member);
                    else if (object.patternProperties().isEmpty()) result &= types(object.additionalPropertiesPlan());
                } else if (name == null && evaluator instanceof Evaluator.TypeEvaluator) {
                    int mask = 0;
                    for (String type : ((Evaluator.TypeEvaluator) evaluator).types()) mask |= mask(type);
                    result &= mask;
                } else if (name == null && evaluator instanceof Evaluator.ConstEvaluator) {
                    result &= mask(((Evaluator.ConstEvaluator) evaluator).constValue());
                } else if (name == null && evaluator instanceof Evaluator.EnumEvaluator) {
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
