package org.sjf4j.processor.schema;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.annotation.node.NodeIgnore;
import org.sjf4j.annotation.node.NodeObject;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Compiles direct object checks for statically readable POJOs and dynamic
 * object nodes, retaining full-scope fallback for unsupported root keywords.
 */
final class ObjectCompiler {
    private final CompilationContext context;
    private final SchemaCompiler schemaCompiler;

    ObjectCompiler(CompilationContext context, SchemaCompiler schemaCompiler) {
        this.context = context;
        this.schemaCompiler = schemaCompiler;
    }

    /** Compiles a concrete nested object without changing root schema selection. */
    SchemaCheck compileNested(TypeMirror type, SchemaPlan plan, StaticCoverage coverage,
                                           int depth) {
        if (!useDynamicAccess(type) && context.types.nodeKind(type) != CompiledNodeKind.OBJECT_POJO)
            return null;
        return compileResolved(type, plan, coverage, depth);
    }

    private SchemaCheck compileResolved(TypeMirror type,
                    SchemaPlan plan,
                    StaticCoverage coverage, int depth) {
        String rootUri = plan.schemaUri().toString();
        boolean dynamic = useDynamicAccess(type);
        SchemaValue owner = schemaCompiler.schemaValue(type);
        TypeMirror childType = owner.externalAdapter == null ? null : owner.childType;
        SchemaValue elementValue = schemaCompiler.schemaValue(childType);
        SchemaValue dependentValue = owner.externalAdapter == null ? schemaCompiler.schemaValue(null) : owner;
        Evaluator.ObjectEvaluator size = null;
        Evaluator.RequiredEvaluator requiredEvaluator = null;
        Evaluator.PropertiesEvaluator propertyEvaluator = null;
        Evaluator.DependenciesEvaluator legacy = null;
        Evaluator.DependentSchemasEvaluator dependent = null;
        SchemaPlan propertyNames = null;
        SchemaPlan unevaluated = null;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.ObjectEvaluator) size = (Evaluator.ObjectEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.RequiredEvaluator) requiredEvaluator = (Evaluator.RequiredEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.PropertiesEvaluator) propertyEvaluator = (Evaluator.PropertiesEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.DependenciesEvaluator) legacy = (Evaluator.DependenciesEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.DependentSchemasEvaluator) dependent = (Evaluator.DependentSchemasEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.PropertyNamesEvaluator)
                propertyNames = ((Evaluator.PropertyNamesEvaluator) evaluator).plan();
            else if (evaluator instanceof Evaluator.UnevaluatedEvaluator)
                unevaluated = ((Evaluator.UnevaluatedEvaluator) evaluator).unevaluatedPropertiesPlan();
        }
        Map<String, SchemaPlan> propertyMap = propertyEvaluator == null
                ? Collections.emptyMap() : propertyEvaluator.properties();
        Map<String, SchemaPlan> patternMap = propertyEvaluator == null
                ? Collections.emptyMap() : propertyEvaluator.patternProperties();
        SchemaPlan additional = propertyEvaluator == null ? null : propertyEvaluator.additionalPropertiesPlan();
        String additionalKeyword = additional == null ? "unevaluatedProperties" : "additionalProperties";
        Set<String> coveredNames = propertyMap.keySet();
        Set<String> coveredPatterns = patternMap.keySet();
        if (additional == null && unevaluated != null) {
            if (coverage != null && coverage.object) {
                if (coverage.kind == StaticCoverage.Kind.ALL) unevaluated = null;
                else {
                    coveredNames = new LinkedHashSet<>(coveredNames);
                    coveredNames.addAll(coverage.names);
                    coveredNames.addAll(coverage.guardedNames.keySet());
                    coveredPatterns = new LinkedHashSet<>(coveredPatterns);
                    coveredPatterns.addAll(coverage.patterns);
                }
            }
            additional = unevaluated;
        }
        boolean rejectAdditional = additional != null && additional.schema() instanceof BooleanSchema
                && !((BooleanSchema) additional.schema()).booleanValue();
        if (coverage != null && !coverage.guardedNames.isEmpty()
                && (!dynamic || owner.externalAdapter != null || type != null)) return null;
        if (!dynamic && hasHiddenNodeMembers(type)) return null;
        if (!dynamic && (!coveredPatterns.isEmpty() || propertyNames != null
                || dependent != null || legacy != null
                || (additional != null && !(additional.schema() instanceof BooleanSchema)))) return null;

        List<SchemaCheck.PatternProperty> patternChecks = new ArrayList<>();
        for (String expression : coveredPatterns) {
            SchemaPlan child = patternMap.get(expression);
            SchemaCheck check = child == null ? new SchemaCheck.Pass()
                    : schemaCompiler.compileDynamicMember(propertyEvaluator, child, elementValue, depth + 1, false);
            if (check == null || check.hasFallback()) return null;
            patternChecks.add(new SchemaCheck.PatternProperty(expression, check));
        }
        SchemaCheck propertyNamesCheck = propertyNames == null ? null
                : schemaCompiler.compileValue(propertyNames, schemaCompiler.schemaValue(null), depth + 1);
        if (propertyNames != null && (propertyNamesCheck == null || propertyNamesCheck.hasFallback())) return null;
        List<SchemaCheck.DependentSchema> dependentSchemaChecks = new ArrayList<>();
        if (dependent != null && !compileDependentSchemas(dependent.dependentPlans(),
                dependentValue, depth, dependentSchemaChecks)) return null;
        if (legacy != null && !compileDependentSchemas(legacy.dependentPlans(),
                dependentValue, depth, dependentSchemaChecks)) return null;
        if (coverage != null && !coverage.guardedNames.isEmpty()
                && !compileGuardedCoverage(coverage, rootUri, depth, dependentSchemaChecks)) return null;
        // JOJO is open even when its Java class is final. Only its proven
        // declared members can use the ordinary static property projection.
        boolean staticJojo = dynamic && type != null
                && context.types.nodeKind(type) == CompiledNodeKind.OBJECT_JOJO
                && hasStaticProjection(type);
        Map<String, Property> javaProperties = dynamic && !staticJojo ? Collections.emptyMap()
                : context.properties.resolve(type);

        Map<String, PropertyAccess> projected = new java.util.LinkedHashMap<>();
        org.sjf4j.schema.SchemaNullability.Projection projection = schemaCompiler.propertyProjection(plan);
        boolean staticProjection = !dynamic || staticJojo;
        if (staticProjection && projection != null) {
            for (Map.Entry<String, Property> entry : javaProperties.entrySet()) {
                if (!projection.test(entry.getKey())) continue;
                PropertyAccess read = entry.getValue().read();
                if (read == null || !read.member().getModifiers().contains(Modifier.PUBLIC)
                        || (read.isMethod() && !((ExecutableElement) read.member()).getThrownTypes().isEmpty())) {
                    // Do not mix a partial static projection with the full dynamic
                    // missing set (which also counts these static members).
                    if (staticJojo) {
                        staticProjection = false;
                        projected.clear();
                        break;
                    }
                } else if (!read.type().getKind().isPrimitive()) {
                    projected.put(entry.getKey(), read);
                }
            }
        }
        Integer minProperties = size == null || size.minProperties() < 0 ? null : size.minProperties();
        Integer maxProperties = size == null || size.maxProperties() < 0 ? null : size.maxProperties();
        String[] required = requiredEvaluator == null ? new String[0] : requiredEvaluator.required();
        if (!dynamic) {
            for (String name : required) {
                if (!javaProperties.containsKey(name)) return missingObjectConstraint(rootUri, "required");
            }
        }
        List<SchemaCheck.DependentRequired> dependencies = new ArrayList<>();
        if (requiredEvaluator != null && !compileDependentRequired(requiredEvaluator.dependentRequired(),
                dynamic, javaProperties, projected, rootUri, "dependentRequired", dependencies))
            return missingObjectConstraint(rootUri, "dependentRequired");
        if (legacy != null && !compileDependentRequired(legacy.dependentRequired(),
                dynamic, javaProperties, projected, rootUri, "dependencies", dependencies))
            return missingObjectConstraint(rootUri, "dependencies");
        SchemaCheck additionalCheck = null;
        if (additional != null) {
            if (additional.schema() instanceof BooleanSchema) {
                if (!dynamic && rejectAdditional) {
                    for (String name : javaProperties.keySet())
                        if (!coveredNames.contains(name) && !projected.containsKey(name))
                            return missingObjectConstraint(rootUri, additionalKeyword);
                }
            } else {
                additionalCheck = schemaCompiler.compileDynamicMember(propertyEvaluator, additional, elementValue, depth + 1, true);
                if (additionalCheck == null || additionalCheck.hasFallback()) return null;
            }
        }
        // The semantic coverage is already computed from SchemaPlans. A
        // successful pattern with no local additional restriction has no
        // assertion to perform and needs no name scan in either compiled mode.
        if (additionalCheck != null && additionalCheck.kind == SchemaCheck.Kind.PASS) additionalCheck = null;
        if (!rejectAdditional && additionalCheck == null)
            patternChecks.removeIf(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS);
        if (!dynamic) {
            for (Property property : javaProperties.values()) {
                if (property.read() == null ||
                        !property.read().member().getModifiers().contains(Modifier.PUBLIC) ||
                        (property.read().isMethod() &&
                                !((ExecutableElement) property.read().member()).getThrownTypes().isEmpty())) return null;
            }
        }

        List<SchemaCheck.Required> requiredChecks = new ArrayList<>();
        for (String name : required) {
            Property property = dynamic ? null : javaProperties.get(name);
            if (!dynamic && (property == null || property.read() == null))
                return new SchemaCheck.Reject(SchemaCompiler.diagnostic(rootUri, "required"));
            requiredChecks.add(new SchemaCheck.Required(name));
        }

        List<SchemaCheck.PropertyCheck> properties = new ArrayList<SchemaCheck.PropertyCheck>();
        int directCount = (propertyNamesCheck != null && propertyNamesCheck.kind != SchemaCheck.Kind.PASS ? 1 : 0)
                + (!dependentSchemaChecks.isEmpty() ? 1 : 0)
                + (additionalCheck != null ? 1 : 0)
                + (!patternChecks.isEmpty() ? 1 : 0)
                + (required.length != 0 ? 1 : 0)
                + (!dependencies.isEmpty() ? 1 : 0)
                + (rejectAdditional ? 1 : 0)
                + (minProperties != null || maxProperties != null ? 1 : 0);
        for (String name : propertyMap.keySet()) {
            Property property = javaProperties.get(name);
            if (dynamic && property != null
                    && (property.read() == null
                        || !property.read().member().getModifiers().contains(Modifier.PUBLIC)
                        || (property.read().isMethod()
                            && !((ExecutableElement) property.read().member()).getThrownTypes().isEmpty()))) {
                property = null;
            }
            if (!dynamic && property == null) continue;
            TypeMirror declared = property == null ? childType : property.read().type();
            PropertyAccess access = property == null ? null : property.read();
            SchemaPlan propertySchema = propertyMap.get(name);
            String uri = propertySchema.schemaUri().toString();
            boolean explicitCodec = property != null && property.explicitCodec();
            // Property-specific codecs override type defaults. Compile scalar
            // assertions against their raw encoding, not the Java domain type.
            // Structural keywords must remain on the original parent path:
            // a codec's raw Map/List is an atomic value, not an OBNT container.
            if (explicitCodec && !supportsCodecProperty(propertySchema)) return null;
            SchemaValue value = schemaCompiler.schemaValue(declared);
            // A compile-time constant field is non-null even when its declared
            // Java type is nullable. Do not infer this for getters or codecs.
            if (!explicitCodec && property != null
                    && value.shape == SchemaValue.Shape.STRING
                    && property.read().member() instanceof VariableElement
                    && ((VariableElement) property.read().member()).getConstantValue() instanceof String) {
                value = value.nonNull();
            }
            SchemaCheck check = explicitCodec
                    ? schemaCompiler.compilePropertyCodec(propertySchema, declared,
                            property.valueFormat(), property.valuePattern(), depth + 1)
                    : schemaCompiler.compileMember(name, propertySchema, value, depth + 1);
            // A fallback on just the child value loses @NodeProperty codec selection.
            if (explicitCodec && (check == null || check.hasFallback())) return null;
            if (check == null) check = new SchemaCheck.Fallback(uri);
            else directCount++;
            // A trivially valid subschema has no assertions to emit or property to read.
            if (check.kind == SchemaCheck.Kind.PASS) continue;
            properties.add(new SchemaCheck.PropertyCheck(name, access, value, check));
        }
        // A child requiring fallback must remain visible even when no direct
        // checks were emitted. It is never a trivially valid object schema.
        if (directCount == 0 && properties.isEmpty()) return new SchemaCheck.Pass();
        // JOJO inherits the public JsonObject operations, so generated code
        // can bypass generic Nodes dispatch while preserving dynamic keys.
        boolean jsonObject = dynamic && type != null && (context.types.nodeKind(type) == CompiledNodeKind.OBJECT_JSON_OBJECT
                || context.types.nodeKind(type) == CompiledNodeKind.OBJECT_JOJO);
        SchemaCheck.ObjectCheck result = new SchemaCheck.ObjectCheck(dynamic, jsonObject, false,
                rejectAdditional, additionalCheck, patternChecks,
                propertyNamesCheck, dependentSchemaChecks,
                elementValue, minProperties, maxProperties, dynamic ? -1 : javaProperties.size(),
                new ArrayList<String>(coveredNames), requiredChecks, dependencies, properties,
                null, // type is compiled independently
                minProperties == null ? null : SchemaCompiler.diagnostic(rootUri, "minProperties"),
                maxProperties == null ? null : SchemaCompiler.diagnostic(rootUri, "maxProperties"),
                required.length == 0 ? null : SchemaCompiler.diagnostic(rootUri, "required"),
                rejectAdditional
                        ? SchemaCompiler.diagnostic(rootUri, additionalKeyword) : null,
                propertyNamesCheck == null ? null : SchemaCompiler.diagnostic(rootUri, "propertyNames"));
        if (dynamic && !staticProjection && owner.externalAdapter == null
                && (type == null || context.types.nodeKind(type) != CompiledNodeKind.OBJECT_MAP)) {
            result.dynamicProjection = projection;
        }
        result.nullablePresence.putAll(projected);
        result.declaredNames.addAll(javaProperties.keySet());
        // No declared key can violate this local closed-object assertion.
        // Pattern/property-name checks still use the full object view.
        result.dynamicOnlyAdditional = staticJojo && staticProjection && rejectAdditional
                && patternChecks.isEmpty() && coveredNames.containsAll(javaProperties.keySet())
                && javaProperties.values().stream().allMatch(property -> property.read() != null)
                && inheritsJojoKeyViews(type);
        return result;
    }

    /** A conditionally covered name is admissible only when at least one
     * of its coverage paths is active. Reuse dependent-schema lowering. */
    private boolean compileGuardedCoverage(StaticCoverage coverage, String uri, int depth,
                                           List<SchemaCheck.DependentSchema> checks) {
        Map<StaticCoverage.Guard, SchemaCheck> guards = new IdentityHashMap<>();
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.diagnostic(uri, "unevaluatedProperties");
        for (Map.Entry<String, List<List<StaticCoverage.Guard>>> entry : coverage.guardedNames.entrySet()) {
            List<SchemaCheck> alternatives = new ArrayList<>();
            for (List<StaticCoverage.Guard> path : entry.getValue()) {
                List<SchemaCheck> conjunction = new ArrayList<>();
                for (StaticCoverage.Guard guard : path) {
                    SchemaCheck check = guards.get(guard);
                    if (check == null) {
                        check = guard.condition == null ? requiredGuard(guard.trigger, diagnostic)
                                : schemaCompiler.compileValue(guard.condition, SchemaValue.dynamic(), depth + 1);
                        if (check == null || check.hasFallback()) return false;
                        if (guard.negated) check = new SchemaCheck.ApplicatorCheck(SchemaCheck.Kind.NOT,
                                diagnostic, Collections.singletonList(check));
                        guards.put(guard, check);
                    }
                    conjunction.add(check);
                }
                alternatives.add(conjunction.size() == 1 ? conjunction.get(0) : new SchemaCheck.AllCheck(conjunction));
            }
            SchemaCheck predicate = alternatives.size() == 1 ? alternatives.get(0)
                    : new SchemaCheck.ApplicatorCheck(SchemaCheck.Kind.ANY_OF, diagnostic, alternatives);
            checks.add(new SchemaCheck.DependentSchema(entry.getKey(), predicate));
        }
        return true;
    }

    private static SchemaCheck requiredGuard(String name, SchemaCheck.Diagnostic diagnostic) {
        SchemaValue value = SchemaValue.dynamic();
        SchemaCheck.ObjectCheck object = new SchemaCheck.ObjectCheck(true, false, false,
                false, null, Collections.emptyList(), null, Collections.emptyList(),
                value, null, null, -1, Collections.emptyList(),
                Collections.singletonList(new SchemaCheck.Required(name)), Collections.emptyList(),
                Collections.emptyList(), null, null, null, diagnostic, null, null);
        return new SchemaCheck.ShapeGuard("OBJECT", value, object);
    }

    private boolean compileDependentSchemas(Map<String, SchemaPlan> plans, SchemaValue value,
                                            int depth, List<SchemaCheck.DependentSchema> checks) {
        for (Map.Entry<String, SchemaPlan> entry : plans.entrySet()) {
            SchemaCheck child = schemaCompiler.compileValue(entry.getValue(), value, depth + 1);
            if (child == null || child.hasFallback()) return false;
            if (child.kind != SchemaCheck.Kind.PASS)
                checks.add(new SchemaCheck.DependentSchema(entry.getKey(), child));
        }
        return true;
    }

    private static boolean compileDependentRequired(Map<String, String[]> plans, boolean dynamic,
                                                   Map<String, Property> javaProperties, Map<String, PropertyAccess> projected, String uri,
                                                   String keyword, List<SchemaCheck.DependentRequired> checks) {
        for (Map.Entry<String, String[]> entry : plans.entrySet()) {
            if (dynamic) {
                if (entry.getValue().length != 0)
                    checks.add(new SchemaCheck.DependentRequired(entry.getKey(), Arrays.asList(entry.getValue()),
                            SchemaCompiler.diagnostic(uri, keyword)));
            } else if (javaProperties.containsKey(entry.getKey())) {
                for (String name : entry.getValue()) {
                    if (!javaProperties.containsKey(name) && !projected.containsKey(entry.getKey())) return false;
                }
                checks.add(new SchemaCheck.DependentRequired(entry.getKey(), Arrays.asList(entry.getValue()),
                        SchemaCompiler.diagnostic(uri, keyword)));
            }
        }
        return true;
    }

    private static SchemaCheck missingObjectConstraint(String uri, String keyword) {
        // The object shape guard excludes non-objects. A complete POJO
        // projection with a missing required key cannot satisfy the assertion.
        return new SchemaCheck.TypeCheck(Collections.singletonList("null"),
                SchemaCompiler.diagnostic(uri, keyword));
    }

    /**
     * A raw encoded value can be inspected with scalar/literal checks and
     * applicators whose branches remain scalar-only. Object/array traversal
     * would violate the atomic @NodeValue semantics and is not permitted.
     */
    private static boolean supportsCodecProperty(SchemaPlan plan) {
        if (plan == null) return true;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.TypeEvaluator) {
                for (String type : ((Evaluator.TypeEvaluator) evaluator).types()) {
                    if ("object".equals(type) || "array".equals(type)) return false;
                }
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                if (!supportsCodecBranches(((Evaluator.AllOfEvaluator) evaluator).plans())) return false;
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                if (!supportsCodecBranches(((Evaluator.AnyOfEvaluator) evaluator).plans())) return false;
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                if (!supportsCodecBranches(((Evaluator.OneOfEvaluator) evaluator).plans())) return false;
            } else if (evaluator instanceof Evaluator.NotEvaluator) {
                if (!supportsCodecProperty(((Evaluator.NotEvaluator) evaluator).plan())) return false;
            } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator condition = (Evaluator.IfThenElseEvaluator) evaluator;
                if (!supportsCodecProperty(condition.ifPlan()) || !supportsCodecProperty(condition.thenPlan())
                        || !supportsCodecProperty(condition.elsePlan())) return false;
            } else if (!(evaluator instanceof Evaluator.StringEvaluator
                    || evaluator instanceof Evaluator.PatternEvaluator
                    || evaluator instanceof Evaluator.FormatEvaluator
                    || evaluator instanceof Evaluator.NumberEvaluator
                    || evaluator instanceof Evaluator.MultipleOfEvaluator
                    || evaluator instanceof Evaluator.ConstEvaluator
                    || evaluator instanceof Evaluator.EnumEvaluator)) return false;
        }
        return true;
    }

    private static boolean supportsCodecBranches(SchemaPlan[] plans) {
        for (SchemaPlan child : plans) if (!supportsCodecProperty(child)) return false;
        return true;
    }

    /**
     * Only a public final POJO with an unambiguous public projection can use
     * static property access. Everything else uses Nodes, including interfaces,
     * extensible classes, maps and Object-typed values. Dynamic access is not
     * a SchemaPlan fallback.
     */
    private boolean useDynamicAccess(TypeMirror type) {
        if (type == null) return true;
        if ("java.lang.Object".equals(type.toString())) return true;
        CompiledNodeKind kind = context.types.nodeKind(type);
        // Logical values are atomic, including container-encoded codecs.
        if (kind.isValueCodec()) return true;
        // Scalar and array expressions may be primitive values.
        if (kind.isValue() || kind.isArray()) return false;
        if (kind != CompiledNodeKind.OBJECT_POJO) return true;
        return !hasStaticProjection(type);
    }

    private boolean hasStaticProjection(TypeMirror type) {
        TypeElement owner = context.types.typeElement(type);
        return owner != null && owner.getModifiers().contains(Modifier.PUBLIC)
                && owner.getModifiers().contains(Modifier.FINAL)
                && owner.getAnnotation(NodeObject.class) == null
                && !hasHiddenNodeMembers(type);
    }

    /** Only standard JsonObject key views admit the dynamic-members shortcut. */
    private boolean inheritsJojoKeyViews(TypeMirror type) {
        for (TypeElement current = context.types.typeElement(type); current != null; ) {
            if (current.getQualifiedName().contentEquals("org.sjf4j.JsonObject")) return true;
            for (Element member : current.getEnclosedElements()) {
                if (member instanceof ExecutableElement
                        && ((ExecutableElement) member).getParameters().isEmpty()
                        && (member.getSimpleName().contentEquals("keySet")
                            || member.getSimpleName().contentEquals("dynamicMembers"))) return false;
            }
            TypeMirror parent = current.getSuperclass();
            current = parent.getKind() == TypeKind.NONE ? null : context.types.typeElement(parent);
        }
        return false;
    }

    private boolean hasHiddenNodeMembers(TypeMirror type) {
        TypeElement owner = context.types.typeElement(type);
        for (TypeElement current = owner; current != null; ) {
            for (Element member : current.getEnclosedElements()) {
                if (member.getModifiers().contains(Modifier.STATIC)) continue;
                if (member.getAnnotation(NodeProperty.class) != null
                        && !member.getModifiers().contains(Modifier.PUBLIC)
                        && !accessibleGetterForAnnotatedField(type, member)) return true;
                if (member.getAnnotation(NodeIgnore.class) != null) return true;
            }
            TypeMirror parent = current.getSuperclass();
            current = parent.getKind() == TypeKind.NONE
                    ? null : context.types.typeElement(parent);
        }
        return false;
    }

    /**
     * An annotated private backing field is visible through its public bean
     * getter when both belong to the same runtime property family.
     * The generated code uses the getter, never the private field.
     */
    private boolean accessibleGetterForAnnotatedField(TypeMirror owner,
            Element field) {
        String javaName = field.getSimpleName().toString();
        String mappedName = context.annotations.explicitPropertyName(field);
        Property property = context.properties.resolve(owner)
                .get(mappedName == null ? javaName : mappedName);
        if (property == null || property.read() == null || !property.read().isMethod()) return false;
        // An ignored accessor cannot provide the runtime-visible property.
        Element getter = property.read().member();
        if (getter.getAnnotation(NodeIgnore.class) != null) return false;
        String accessor = property.read().memberName();
        if (accessor.equals(javaName)) return true; // record component
        String suffix = javaName.isEmpty() ? javaName
                : Character.toUpperCase(javaName.charAt(0)) + javaName.substring(1);
        return accessor.equals("get" + suffix) || accessor.equals("is" + suffix);
    }

}

