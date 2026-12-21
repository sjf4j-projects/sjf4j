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
    boolean rawContainers;
    boolean rawItems;

    private final Map<SchemaPlan, Boolean> scanned = new IdentityHashMap<>();
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

    static ModelShape inspect(SchemaPlan schema) {
        ModelShape result = new ModelShape();
        result.closed = result.collect(schema);
        return result;
    }

    private boolean collect(SchemaPlan schema) {
        if (schema == null) return false;
        if (schema.schema() instanceof BooleanSchema) return !((BooleanSchema) schema.schema()).booleanValue();
        Boolean cached = scanned.get(schema);
        if (cached != null) return cached;
        if (!active.add(schema)) {
            rawContainers = true;
            return false;
        }
        boolean closed = false;
        for (Evaluator evaluator : schema.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) {
                closed |= collect(((Evaluator.RefEvaluator) evaluator).target());
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                for (SchemaPlan member : ((Evaluator.AllOfEvaluator) evaluator).plans()) closed |= collect(member);
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                closed |= collectAlternatives(((Evaluator.AnyOfEvaluator) evaluator).plans());
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                closed |= collectAlternatives(((Evaluator.OneOfEvaluator) evaluator).plans());
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator object = (Evaluator.PropertiesEvaluator) evaluator;
                properties.add(object);
                if (object.patternProperties().isEmpty() && types(object.additionalPropertiesPlan()) == 0)
                    closed = true;
            } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                items.add((Evaluator.ItemsEvaluator) evaluator);
            } else if (evaluator instanceof Evaluator.ContainsEvaluator
                    || evaluator instanceof Evaluator.ArrayEvaluator
                    && ((Evaluator.ArrayEvaluator) evaluator).uniqueItems()) {
                rawItems = true;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
                // Boolean coverage checks do not inspect an unevaluated
                // member's representation. Keep unknown members dynamic
                // unless a separate closure proof already exists.
                rawContainers |= !booleanOrAbsent(unevaluated.unevaluatedPropertiesPlan())
                        || !booleanOrAbsent(unevaluated.unevaluatedItemsPlan());
            } else if (evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator
                    || evaluator instanceof Evaluator.DynamicRefEvaluator
                    || evaluator instanceof Evaluator.NotEvaluator
                    || evaluator instanceof Evaluator.IfThenElseEvaluator
                    || evaluator instanceof Evaluator.DependenciesEvaluator
                    || evaluator instanceof Evaluator.DependentSchemasEvaluator) {
                // These can inspect raw equality, rebind the scope or apply
                // additional constraints not represented by this analysis.
                rawContainers = true;
            }
        }
        active.remove(schema);
        scanned.put(schema, closed);
        return closed;
    }

    private static boolean booleanOrAbsent(SchemaPlan plan) {
        return plan == null || plan.schema() instanceof BooleanSchema;
    }

    private boolean collectAlternatives(SchemaPlan[] plans) {
        alternatives = true;
        boolean allClosed = plans.length != 0;
        for (SchemaPlan branch : plans) allClosed &= collect(branch);
        return allClosed;
    }

    /**
     * A child can itself be projected only if one unconditional schema
     * determines its scope. Multiple independent child constraints or
     * alternative branches can observe members missing in that projection.
     */
    SchemaPlan soleMember(String name) {
        if (alternatives) return null;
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
        if (alternatives || rawItems || rawContainers) return null;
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

    static Set<String> requiredProperties(SchemaPlan schema) {
        return new RequiredQuery().visit(schema);
    }

    private static final class RequiredQuery {
        private final Map<SchemaPlan, Set<String>> cached = new IdentityHashMap<>();
        private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());

        Set<String> visit(SchemaPlan schema) {
            if (schema == null || schema.schema() instanceof BooleanSchema) return Collections.emptySet();
            Set<String> prior = cached.get(schema);
            if (prior != null) return prior;
            if (!active.add(schema)) return Collections.emptySet();
            Set<String> result = new LinkedHashSet<>();
            for (Evaluator evaluator : schema.evaluators()) {
                if (evaluator instanceof Evaluator.RequiredEvaluator) {
                    result.addAll(java.util.Arrays.asList(((Evaluator.RequiredEvaluator) evaluator).required()));
                } else if (evaluator instanceof Evaluator.RefEvaluator) {
                    result.addAll(visit(((Evaluator.RefEvaluator) evaluator).target()));
                } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                    for (SchemaPlan member : ((Evaluator.AllOfEvaluator) evaluator).plans())
                        result.addAll(visit(member));
                } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                    result.addAll(intersection(((Evaluator.AnyOfEvaluator) evaluator).plans()));
                } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                    result.addAll(intersection(((Evaluator.OneOfEvaluator) evaluator).plans()));
                } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                    Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) evaluator;
                    result.addAll(intersection(conditional.thenPlan(), conditional.elsePlan()));
                }
            }
            active.remove(schema);
            Set<String> immutable = Collections.unmodifiableSet(result);
            cached.put(schema, immutable);
            return immutable;
        }

        private Set<String> intersection(SchemaPlan[] plans) {
            if (plans.length == 0) return Collections.emptySet();
            Set<String> common = new LinkedHashSet<>(visit(plans[0]));
            for (int i = 1; i < plans.length; i++) common.retainAll(visit(plans[i]));
            return common;
        }

        private Set<String> intersection(SchemaPlan first, SchemaPlan second) {
            Set<String> common = new LinkedHashSet<>(visit(first));
            common.retainAll(visit(second));
            return common;
        }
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
