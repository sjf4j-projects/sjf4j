package org.sjf4j.processor.schema;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;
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
        TypeMirror childType = owner.childType;
        SchemaValue elementValue = schemaCompiler.schemaValue(childType);
        // A final JOJO's declared namespace remains known in same-instance
        // dependencies and coverage guards. Dictionaries keep their key view.
        boolean staticJojo = dynamic && type != null
                && context.types.nodeKind(type) == CompiledNodeKind.OBJECT_JOJO
                && hasStaticProjection(type);
        boolean typedMap = owner.externalAdapter == null && childType != null;
        SchemaValue dependentValue = owner.externalAdapter != null || staticJojo || typedMap
                ? owner : schemaCompiler.schemaValue(null);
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
                && (!dynamic || owner.externalAdapter != null
                        || type != null && !staticJojo && !typedMap)) return null;
        if (!dynamic && (propertyNames != null
                || dependent != null || legacy != null
                || (additional != null && !(additional.schema() instanceof BooleanSchema)))) return null;

        Map<String, List<SchemaPlan>> namedPatterns = new java.util.LinkedHashMap<>();
        List<SchemaCheck.PatternProperty> patternChecks = new ArrayList<>();
        for (String expression : coveredPatterns) {
            SchemaPlan child = patternMap.get(expression);
            if (child != null && owner.externalAdapter == null && schemaCompiler.finitePatternNamesEnabled()
                    && nameConstraintsOnly(child) && !propertyMap.isEmpty()) {
                Set<String> candidates = finitePatternNames(expression);
                if (candidates != null) {
                    List<String> named = new ArrayList<>();
                    List<String> remaining = new ArrayList<>();
                    for (String name : candidates) {
                        if (propertyMap.containsKey(name)) named.add(name);
                        else remaining.add(name);
                    }
                    if (!named.isEmpty() && schemaCompiler.sameMemberProjection(remaining)) {
                        // Retain the original regex for residual matches and
                        // coverage. The explicit names have exact member scopes.
                        SchemaCheck remainder = remaining.isEmpty() ? new SchemaCheck.Pass()
                                : schemaCompiler.compileMember(remaining.get(0), child, elementValue, depth + 1);
                        if (remainder == null || remainder.hasFallback()) return null;
                        for (String name : named)
                            namedPatterns.computeIfAbsent(name, ignored -> new ArrayList<>()).add(child);
                        patternChecks.add(new SchemaCheck.PatternProperty(expression, remainder, named));
                        continue;
                    }
                }
            }
            SchemaCheck check = child == null ? new SchemaCheck.Pass()
                    : schemaCompiler.compileDynamicMember(propertyEvaluator, child, elementValue, depth + 1, false);
            if (check == null || check.hasFallback()) return null;
            patternChecks.add(new SchemaCheck.PatternProperty(expression, check));
        }
        SchemaCheck propertyNamesCheck = propertyNames == null ? null
                : schemaCompiler.compileValue(propertyNames, schemaCompiler.schemaValue(null), depth + 1);
        if (propertyNames != null && (propertyNamesCheck == null || propertyNamesCheck.hasFallback())) return null;
        org.sjf4j.schema.SchemaNullability.Projection projection = schemaCompiler.propertyProjection(plan);
        // JOJO is open even when its Java class is final. Only its proven
        // declared members can use the ordinary static property projection.
        Map<String, Property> javaProperties = dynamic && !staticJojo ? Collections.emptyMap()
                : context.properties.resolve(type);

        // A pattern whose value predicate is always true cannot observe a
        // statically declared field. If closure is already proved by explicit
        // names, no runtime pattern scan is needed for a finite POJO.
        if (!dynamic && !patternChecks.isEmpty()) {
            for (SchemaCheck.PatternProperty pattern : patternChecks)
                if (pattern.check.kind != SchemaCheck.Kind.PASS) return null;
            if (rejectAdditional && !coveredNames.containsAll(javaProperties.keySet())) return null;
            patternChecks.clear();
        }

        Map<String, PropertyAccess> projected = new java.util.LinkedHashMap<>();
        boolean staticProjection = !dynamic || staticJojo;
        if (staticProjection && projection != null) {
            for (Map.Entry<String, Property> entry : javaProperties.entrySet()) {
                if (!projection.test(entry.getKey())) continue;
                PropertyAccess read = entry.getValue().read();
                if (!read.type().getKind().isPrimitive()) projected.put(entry.getKey(), read);
            }
        }
        List<SchemaCheck.DependentSchema> dependentSchemaChecks = new ArrayList<>();
        if (dependent != null && !compileDependentSchemas(dependent.dependentPlans(),
                dependentValue, depth, dependentSchemaChecks)) return null;
        if (legacy != null && !compileDependentSchemas(legacy.dependentPlans(),
                dependentValue, depth, dependentSchemaChecks)) return null;
        if (coverage != null && !coverage.guardedNames.isEmpty()
                && !compileGuardedCoverage(coverage, rootUri, depth, projection, dependentValue,
                        staticJojo, typedMap, projected, dependentSchemaChecks)) return null;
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
            List<SchemaPlan> namedAssertions = namedPatterns.get(name);
            if (namedAssertions != null) {
                // A pattern's name-only constraints concern the selected
                // structural value, not a property-specific encoded value.
                if (explicitCodec) return null;
                List<SchemaCheck> conjunction = new ArrayList<>();
                if (check.kind != SchemaCheck.Kind.PASS) conjunction.add(check);
                for (SchemaPlan assertion : namedAssertions) {
                    SchemaCheck constraint = schemaCompiler.compileMember(name, assertion, value, depth + 1);
                    if (constraint == null || constraint.hasFallback()) return null;
                    if (constraint.kind != SchemaCheck.Kind.PASS) conjunction.add(constraint);
                }
                check = conjunction.isEmpty() ? new SchemaCheck.Pass() : conjunction.size() == 1
                        ? conjunction.get(0) : new SchemaCheck.AllCheck(conjunction);
            }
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
        result.typedMap = typedMap;
        result.pureBooleanPredicates = schemaCompiler.finitePatternNamesEnabled() && owner.externalAdapter == null;
        // The final JOJO's declared namespace is complete. Known non-declared
        // names can use its ordinary backing map without a metadata lookup.
        result.directDynamicMembers = staticJojo && owner.externalAdapter == null
                && inheritsJojoMethod(type, "getNode", 1) && inheritsJojoMethod(type, "containsKey", 1);
        result.dependentValue = dependentValue;
        // Presence-only siblings need not eagerly read every declared field.
        // Wide name scans, cardinality and closed-object checks still observe
        // the complete projected membership.
        if (minProperties == null && maxProperties == null && !rejectAdditional
                && additionalCheck == null && patternChecks.isEmpty()
                && (propertyNamesCheck == null || propertyNamesCheck.kind == SchemaCheck.Kind.PASS)) {
            Set<String> observed = new LinkedHashSet<>(Arrays.asList(required));
            for (SchemaCheck.DependentRequired dependency : dependencies) {
                observed.add(dependency.trigger);
                observed.addAll(dependency.dependencies);
            }
            for (SchemaCheck.DependentSchema dependency : dependentSchemaChecks) observed.add(dependency.trigger);
            for (SchemaCheck.PropertyCheck property : properties) observed.add(property.name);
            projected.keySet().retainAll(observed);
        }
        result.nullablePresence.putAll(projected);
        result.declaredNames.addAll(javaProperties.keySet());
        // A coverage-only closure can check known declared names directly and
        // scan only the dynamic backing map. Arbitrary value assertions and
        // custom regex engines must retain the full object traversal.
        boolean previouslyCovered = patternChecks.isEmpty() && coveredNames.containsAll(javaProperties.keySet());
        boolean coverageOnly = schemaCompiler.finitePatternNamesEnabled()
                && patternChecks.stream().allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS);
        result.dynamicOnlyAdditional = staticJojo && staticProjection && rejectAdditional
                && (previouslyCovered || coverageOnly)
                && javaProperties.values().stream().allMatch(property -> property.read() != null)
                && inheritsJojoMethod(type, "keySet", 0);
        return result;
    }

    /** Name/cardinality assertions can be lifted onto an exact member
     * without introducing an independently observed value representation. */
    private static boolean nameConstraintsOnly(SchemaPlan plan) {
        if (plan.schema() instanceof BooleanSchema) return false;
        for (Evaluator evaluator : plan.evaluators()) {
            if (!(evaluator instanceof Evaluator.PropertyNamesEvaluator
                    || evaluator instanceof Evaluator.TypeEvaluator
                    || evaluator instanceof Evaluator.RequiredEvaluator
                    || evaluator instanceof Evaluator.ObjectEvaluator)) return false;
        }
        return true;
    }

    /**
     * Enumerate the exact finite language of a restricted anchored literal
     * alternation in the default JDK-backed regex engine. A dollar anchor can
     * also match immediately before a final line separator, including NEL.
     * Arbitrary regex syntax remains on the dynamic path.
     */
    private static Set<String> finitePatternNames(String expression) {
        if (!expression.startsWith("^") || !expression.endsWith("$")) return null;
        String body = expression.substring(1, expression.length() - 1);
        boolean alternatives = body.startsWith("(") && body.endsWith(")");
        if (alternatives) body = body.substring(body.startsWith("(?:") ? 3 : 1, body.length() - 1);
        String[] literals = alternatives ? body.split("\\|", -1) : new String[]{body};
        if (literals.length > 64) return null;
        for (String literal : literals) {
            if (literal.isEmpty()) return null;
            for (int i = 0; i < literal.length(); i++) {
                char c = literal.charAt(i);
                if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                        || c >= '0' && c <= '9' || c == '/' || c == '-' || c == '_')) return null;
            }
        }
        java.util.regex.Pattern regex = java.util.regex.Pattern.compile(expression);
        Set<String> names = new LinkedHashSet<>();
        for (String literal : literals) {
            for (String suffix : Arrays.asList("", "\n", "\r", "\r\n", "\u0085", "\u2028", "\u2029")) {
                String candidate = literal + suffix;
                if (regex.matcher(candidate).find()) names.add(candidate);
            }
        }
        return names;
    }

    /** A conditionally covered name is admissible only when at least one
     * of its coverage paths is active. Reuse dependent-schema lowering. */
    private boolean compileGuardedCoverage(StaticCoverage coverage, String uri, int depth,
                                           org.sjf4j.schema.SchemaNullability.Projection projection,
                                           SchemaValue value, boolean staticJojo, boolean typedMap,
                                           Map<String, PropertyAccess> projected,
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
                        check = guard.condition == null
                                ? requiredGuard(guard.trigger, diagnostic, projection, value,
                                        staticJojo, typedMap, projected)
                                : schemaCompiler.compileValue(guard.condition, value, depth + 1);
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

    private static SchemaCheck requiredGuard(String name, SchemaCheck.Diagnostic diagnostic,
                                             org.sjf4j.schema.SchemaNullability.Projection projection,
                                             SchemaValue value, boolean staticJojo, boolean typedMap,
                                             Map<String, PropertyAccess> projected) {
        SchemaCheck.ObjectCheck object = new SchemaCheck.ObjectCheck(true, staticJojo, false,
                false, null, Collections.emptyList(), null, Collections.emptyList(),
                value, null, null, -1, Collections.emptyList(),
                Collections.singletonList(new SchemaCheck.Required(name)), Collections.emptyList(),
                Collections.emptyList(), null, null, null, diagnostic, null, null);
        // Synthetic guards observe the same instance as the original dependency.
        // A declared null projected as missing must not activate its coverage.
        object.typedMap = typedMap;
        if (staticJojo) {
            PropertyAccess read = projected.get(name);
            if (read != null) object.nullablePresence.put(name, read);
        } else if (!typedMap && projection != null && projection.test(name)) {
            object.dynamicProjection = projection;
        }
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
        // The declared model is already usable in the generated method's
        // signature. A public nested model in a package-private enclosing
        // type is accessible to that package's generated validator.
        if (owner == null || !owner.getModifiers().contains(Modifier.PUBLIC)
                || !owner.getModifiers().contains(Modifier.FINAL)) return false;
        // The complete Runtime property namespace is now resolved once. A
        // static projection is safe only when every selected property can be
        // read directly; no annotation or property discovery strategy alone
        // implies dynamic access.
        for (Property property : context.properties.resolve(type).values()) {
            if (!property.gettable()) return false;
            PropertyAccess read = property.read();
            if (read.isMethod() && !((ExecutableElement) read.member()).getThrownTypes().isEmpty()) return false;
        }
        return true;
    }

    /** A user override may change the object view; leave it on the generic path. */
    private boolean inheritsJojoMethod(TypeMirror type, String name, int parameters) {
        for (TypeElement current = context.types.typeElement(type); current != null; ) {
            if (current.getQualifiedName().contentEquals("org.sjf4j.JsonObject")) return true;
            for (Element member : current.getEnclosedElements()) {
                if (member instanceof ExecutableElement
                        && ((ExecutableElement) member).getParameters().size() == parameters
                        && member.getSimpleName().contentEquals(name)) return false;
            }
            TypeMirror parent = current.getSuperclass();
            current = parent.getKind() == TypeKind.NONE ? null : context.types.typeElement(parent);
        }
        return false;
    }

}
