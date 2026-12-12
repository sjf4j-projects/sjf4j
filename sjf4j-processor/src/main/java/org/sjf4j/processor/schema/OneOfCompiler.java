package org.sjf4j.processor.schema;

import org.sjf4j.annotation.node.NodeIgnore;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.OneOfMetadata;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.property.PropertyAccess;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Compiles each schema branch against the declared Java type first.
 * Known concrete @OneOf subtypes get their own complete oneOf branch set;
 * provably incompatible constant discriminators prune individual branches.
 * Unknown runtime classes retain the generic compiled oneOf branch counting.
 */
final class OneOfCompiler {
    private final CompilationContext context;
    private final SchemaCompiler compiler;

    OneOfCompiler(CompilationContext context, SchemaCompiler compiler) {
        this.context = context;
        this.compiler = compiler;
    }

    SchemaCheck compile(SchemaResourceResolver.Snapshot snapshot, List<SchemaPlan> candidates,
                        SchemaValue value, String uri, int depth) {
        SchemaCheck generic = compileGeneric(snapshot, candidates, value, uri, depth);
        SchemaCheck specialized = generic instanceof SchemaCheck.GenericOneOfCheck
                ? compileSpecialized(snapshot, candidates, value, uri, depth,
                        (SchemaCheck.GenericOneOfCheck) generic)
                : null;
        return specialized != null ? specialized : generic;
    }

    private SchemaCheck compileGeneric(SchemaResourceResolver.Snapshot snapshot, List<SchemaPlan> candidates,
                                       SchemaValue value, String uri, int depth) {
        int count = candidates.size();
        if (count < 1) return null;
        List<SchemaCheck> branches = new ArrayList<SchemaCheck>(count);
        for (int i = 0; i < count; i++) {
            SchemaCheck branch = compiler.compileValue(snapshot, candidates.get(i), value, depth + 1);
            // Do not compose a boolean branch with a stateful fallback. A
            // full oneOf SchemaPlan handles unsupported branches and evaluated tracking.
            if (branch == null || branch.hasFallback()) return null;
            branches.add(branch);
        }
        return new SchemaCheck.GenericOneOfCheck(
                SchemaCompiler.diagnostic(uri, "oneOf"), branches);
    }

    private SchemaCheck compileSpecialized(SchemaResourceResolver.Snapshot snapshot, List<SchemaPlan> candidates,
                        SchemaValue value, String uri, int depth,
                        SchemaCheck.GenericOneOfCheck generic) {
        if (value.type == null || generic == null || !context.types.isOneOfType(value.type)) return null;
        OneOfMetadata oneOf;
        try {
            oneOf = context.metadata.oneOf(value.type);
        } catch (IllegalArgumentException e) {
            // Java dispatch metadata is only an optimization hint here.
            // The generic schema plan does not consume the declaration.
            return null;
        }
        if (oneOf == null || oneOf.scope != OneOf.Scope.CURRENT
                || oneOf.discriminatorKey.isEmpty() || !oneOf.discriminatorPath.isEmpty()) return null;

        int count = candidates.size();
        if (count < 2) return null;

        String discriminator = oneOf.discriminatorKey;
        // The schema itself (not @OneOfCase) must prove that exactly one
        // branch can match any given discriminator. Any unknown/overlapping
        // branch disables guarded dispatch, not generic oneOf compilation.
        String[] schemaValues = new String[count];
        Set<String> distinctValues = new HashSet<>();
        boolean disjoint = true;
        for (int i = 0; i < count; i++) {
            String expected = schemaDiscriminator(candidates.get(i), discriminator);
            if (expected == null || !distinctValues.add(expected)) {
                disjoint = false;
                break;
            }
            schemaValues[i] = expected;
        }
        List<SchemaCheck.OneOfCheck.Subtype> compiled = new ArrayList<>();
        Set<String> seenTypes = new HashSet<>();
        for (OneOfMetadata.Case candidate : oneOf.cases) {
            TypeMirror subtype = candidate.type;
            if (!seenTypes.add(subtype.toString())) return null;
            TypeElement owner = context.types.typeElement(subtype);
            // Generated code has to reference and cast the exact concrete type.
            if (owner == null || !owner.getModifiers().contains(Modifier.PUBLIC)
                    || !owner.getModifiers().contains(Modifier.FINAL)) return null;
            for (Element enclosing = owner.getEnclosingElement();
                    enclosing instanceof TypeElement; enclosing = enclosing.getEnclosingElement()) {
                if (!enclosing.getModifiers().contains(Modifier.PUBLIC)) return null;
            }

            SchemaValue subtypeValue = compiler.schemaValue(subtype);
            String constant = publicConstant(subtype, discriminator);
            List<SchemaCheck> branches = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                SchemaPlan branchPlan = candidates.get(i);
                String childUri = branchPlan.schemaUri().toString();
                // Only prune when we can prove the JSON-visible discriminator
                // is a constant and the branch requires a different value.
                String expected = constant == null ? null
                        : schemaDiscriminator(branchPlan, discriminator);
                if (expected != null && !expected.equals(constant)) {
                    branches.add(new SchemaCheck.Reject(SchemaCompiler.diagnostic(childUri, "oneOf")));
                    continue;
                }
                SchemaCheck check = compiler.compileValue(snapshot, branchPlan, subtypeValue, depth + 1);
                // Never silently drop an uncompiled branch: that would change
                // oneOf's exactly-one-match semantics.
                if (check == null || check.hasFallback()) return null;
                branches.add(check);
            }
            PropertyAccess guardAccess = null;
            String guardValue = null;
            int guardIndex = -1;
            if (disjoint && candidate.when.length == 1) {
                String expected = candidate.when[0];
                for (int i = 0; i < count; i++) {
                    if (!expected.equals(schemaValues[i])) continue;
                    Property property = context.properties.resolve(subtype).get(discriminator);
                    if (property != null && property.read() != null && !property.explicitCodec()) {
                        PropertyAccess access = property.read();
                        Element member = access.member();
                        if (member.getModifiers().contains(Modifier.PUBLIC)
                                && !member.getModifiers().contains(Modifier.STATIC)
                                && member.getAnnotation(NodeIgnore.class) == null
                                && "java.lang.String".equals(access.type().toString())) {
                            guardAccess = access;
                            guardValue = expected;
                            guardIndex = i;
                        }
                    }
                    break;
                }
            }
            compiled.add(new SchemaCheck.OneOfCheck.Subtype(subtype.toString(),
                    subtypeValue, new SchemaCheck.GenericOneOfCheck(
                    SchemaCompiler.diagnostic(uri, "oneOf"), branches),
                    guardAccess, guardValue, guardIndex));
        }
        return new SchemaCheck.OneOfCheck(uri,
                SchemaCompiler.diagnostic(uri, "oneOf"), compiled, generic);
    }

    private String publicConstant(TypeMirror subtype, String name) {
        TypeElement owner = context.types.typeElement(subtype);
        if (owner == null || !owner.getModifiers().contains(Modifier.FINAL)) return null;
        for (Element enclosing = owner;
             enclosing instanceof TypeElement; enclosing = enclosing.getEnclosingElement()) {
            if (!enclosing.getModifiers().contains(Modifier.PUBLIC)) return null;
        }
        Property property = context.properties.resolve(subtype).get(name);
        if (property == null || property.read() == null || property.explicitCodec()) return null;
        PropertyAccess access = property.read();
        if (!(access.member() instanceof VariableElement)
                || !access.member().getModifiers().contains(Modifier.PUBLIC)
                || !access.member().getModifiers().contains(Modifier.FINAL)
                || access.member().getModifiers().contains(Modifier.STATIC)) return null;
        Object constant = ((VariableElement) access.member()).getConstantValue();
        return constant instanceof String ? (String) constant : null;
    }

    private static String schemaDiscriminator(SchemaPlan plan, String name) {
        // A static reference is a conjunct; its target can prove a required
        // discriminator regardless of additional sibling assertions.
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) {
                return requiredDiscriminator(((Evaluator.RefEvaluator) evaluator).target(), name);
            }
        }
        return requiredDiscriminator(plan, name);
    }

    private static String requiredDiscriminator(SchemaPlan plan, String name) {
        if (plan == null || !hasType(plan, "object")) return null;
        boolean required = false;
        SchemaPlan property = null;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RequiredEvaluator) {
                required = ((Evaluator.RequiredEvaluator) evaluator).requires(name);
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                property = ((Evaluator.PropertiesEvaluator) evaluator).property(name);
            }
        }
        if (!required || property == null || !hasType(property, "string")) return null;
        for (Evaluator evaluator : property.evaluators()) {
            if (evaluator instanceof Evaluator.EnumEvaluator) {
                Object[] values = ((Evaluator.EnumEvaluator) evaluator).enumValues();
                return values.length == 1 && values[0] instanceof String ? (String) values[0] : null;
            }
        }
        return null;
    }

    private static boolean hasType(SchemaPlan plan, String type) {
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.TypeEvaluator) {
                List<String> types = ((Evaluator.TypeEvaluator) evaluator).types();
                return types.size() == 1 && type.equals(types.get(0));
            }
        }
        return false;
    }
}
