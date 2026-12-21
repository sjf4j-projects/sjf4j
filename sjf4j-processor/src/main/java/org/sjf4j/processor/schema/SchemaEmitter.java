package org.sjf4j.processor.schema;

import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.schema.SchemaSupport;
import org.sjf4j.schema.SchemaUtil;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.util.Numbers;

import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Emits the existing native fail-fast predicates from structured SchemaCheck
 * trees. Only fully compiled method plans reach this emitter.
 */
final class SchemaEmitter {
    static final String DIAGNOSTIC_FAILURE = "__SJF4J_VALIDATION_FAILURE__";
    InstancePath instancePath = new InstancePath("\"\"", "");
    private String pointerEscaper;
    final GeneratedClass generated;
    SchemaFallbackEmitter.Plan fallbackPlan;
    private final String helperPrefix;
    private final String engine;
    private final NameAllocator methodLocals;
    private NameAllocator locals;
    // Reuse the caller's scratch Access in applicator predicates. Snapshot
    // each selected kind before nested reads can overwrite the holder.
    // Recursive reference predicates retain their independent scratch scope.
    private String access;
    private String dynamicMemberReader;
    private Map<String, String> rawKinds = new LinkedHashMap<String, String>();
    private static final String DEFAULT_CONFIG = "org.sjf4j.NodeConfig.DEFAULT";
    private static final int STRING_LITERAL_CHUNK = 6000;
    private final Map<String, String> decimalConstants = new LinkedHashMap<String, String>();
    private final Map<String, String> formatConstants = new LinkedHashMap<>();
    private final Map<String, String> propertyPatterns = new LinkedHashMap<>();
    private final Map<java.util.Set<String>, String> projectionNameHelpers = new LinkedHashMap<>();
    private int helperCount;
    private final Map<TypeKind, String> uniqueArrayHelpers = new LinkedHashMap<TypeKind, String>();
    private final Map<String, String> failureHelpers = new LinkedHashMap<String, String>();
    private final Map<SchemaCheck.ReferenceCheck, String> referenceHelpers =
            new IdentityHashMap<SchemaCheck.ReferenceCheck, String>();
    private final Map<SchemaCheck.ReferenceCheck, String> rawReferenceHelpers =
            new IdentityHashMap<SchemaCheck.ReferenceCheck, String>();

    private final Map<SchemaCheck, SharedPredicate> sharedPredicates = new IdentityHashMap<>();
    private final Map<SchemaCheck, SharedPredicate> rawSharedPredicates = new IdentityHashMap<>();
    // Exact emitted boolean bodies can share a predicate even when they
    // originated in different schema resources.
    private final Map<List<String>, SharedPredicate> equivalentPredicates = new LinkedHashMap<>();

    private static final class SharedPredicate {
        final String method;
        final boolean needsAccess;

        SharedPredicate(String method, boolean needsAccess) {
            this.method = method;
            this.needsAccess = needsAccess;
        }
    }

    SchemaEmitter(GeneratedClass generated, String helperPrefix, NameAllocator locals, String engine) {
        this.engine = engine;
        this.generated = generated;
        this.helperPrefix = helperPrefix;
        this.methodLocals = locals;
        this.locals = locals;
    }

    /** Pointer source is retained for diagnostics, not runtime validation. */
    static final class InstancePath {
        final String pointer;
        final String constantPointer;

        InstancePath(String pointer, String constantPointer) {
            this.pointer = pointer;
            this.constantPointer = constantPointer;
        }
    }

    InstancePath namePath(String expression, String constantName, boolean diagnostic) {
        if (!diagnostic) return instancePath;
        if (constantName != null) {
            String suffix = "/" + constantName.replace("~", "~0").replace("/", "~1");
            String constant = instancePath.constantPointer == null
                    ? null : instancePath.constantPointer + suffix;
            String pointer = constant != null
                    ? literal(constant) : instancePath.pointer + " + " + literal(suffix);
            return new InstancePath(pointer, constant);
        }
        String prefix = instancePath.constantPointer == null
                ? instancePath.pointer + " + \"/\" + "
                : literal(instancePath.constantPointer + "/") + " + ";
        return new InstancePath(prefix + pointerEscaper() + "(" + expression + ")", null);
    }

    InstancePath indexPath(String index) {
        String pointer = instancePath.constantPointer == null
                ? instancePath.pointer + " + \"/\" + " + index
                : literal(instancePath.constantPointer + "/") + " + " + index;
        return new InstancePath(pointer, null);
    }

    private String pointerEscaper() {
        if (pointerEscaper == null) {
            pointerEscaper = generated.names().helperMethod("escapePointerToken");
            final String helper = pointerEscaper;
            generated.addHelper(helper, out -> {
                out.beginBlock("private static String " + helper + "(String token)");
                out.line("return token.replace(\"~\", \"~0\").replace(\"/\", \"~1\");");
                out.endBlock();
            });
        }
        return pointerEscaper;
    }

    String fail(String action, SchemaCheck.Diagnostic d) {
        if (!DIAGNOSTIC_FAILURE.equals(action)) return action;
        String uri = d == null ? null : d.resourceUri;
        String helper = failureHelpers.get(uri);
        if (helper == null) {
            helper = generated.names().helperMethod("validationFailure");
            failureHelpers.put(uri, helper);
            final String method = helper;
            final String resource = uri == null ? "null" : literal(uri);
            // Only called from a failing assertion. In particular, constructing
            // the instance path and ValidationException stays off the hot path.
            generated.addHelper(method, out -> {
                out.beginBlock("private static org.sjf4j.schema.ValidationException "
                        + method + "(String keyword, String pointer, "
                        + "String instancePointer)");
                out.line("return org.sjf4j.schema.ValidationException.failure("
                        + "keyword, " + resource + ", pointer, "
                        + "org.sjf4j.path.JsonPointer.parse(instancePointer).tail());");
                out.endBlock();
            });
        }
        return "throw " + helper + "("
                + literal(d == null || d.keyword == null ? "schema" : d.keyword) + ", "
                + literal(d == null || d.keywordPointer == null ? "" : d.keywordPointer)
                + ", " + instancePath.pointer + ");";
    }

    /**
     * Format long fail-fast statements only in the generated requireValid body.
     * The boolean predicates, helper implementations and failure semantics stay
     * unchanged; diagnostic pointers are parsed only on the throwing path.
     */
    private static List<String> formatDiagnosticLines(List<String> lines) {
        List<String> formatted = new ArrayList<String>(lines.size());
        for (String line : lines) {
            int at = line.indexOf("throw _validationFailure");
            if (at < 0 || line.length() <= 120) {
                formatted.add(line);
                continue;
            }
            int indentEnd = 0;
            while (indentEnd < line.length() && line.charAt(indentEnd) == ' ') indentEnd++;
            String indent = line.substring(0, indentEnd);
            String condition = line.substring(indentEnd, at).trim();
            if (!condition.isEmpty()
                    && !condition.startsWith("if (")
                    && !condition.startsWith("else if (")) {
                formatted.add(line);
                continue;
            }
            String call = line.substring(at);
            int open = call.indexOf('(');
            if (open < 0 || !call.endsWith(");")) {
                formatted.add(line);
                continue;
            }
            String args = call.substring(open + 1, call.length() - 2);
            int first = topLevelComma(args, 0);
            int second = first < 0 ? -1 : topLevelComma(args, first + 1);
            if (second < 0) {
                formatted.add(line);
                continue;
            }
            if (!condition.isEmpty()) formatted.add(indent + condition + " {");
            String inner = condition.isEmpty() ? indent : indent + "    ";
            formatted.add(inner + call.substring(0, open + 1));
            formatted.add(inner + "        " + args.substring(0, second + 1));
            formatted.add(inner + "        " + args.substring(second + 1).trim() + ");");
            if (!condition.isEmpty()) formatted.add(indent + "}");
        }
        return formatted;
    }

    private static int topLevelComma(String expression, int start) {
        boolean quoted = false;
        boolean escaped = false;
        int nesting = 0;
        for (int i = start; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (quoted && c == '\\') {
                escaped = true;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (!quoted) {
                if (c == '(') nesting++;
                else if (c == ')') nesting--;
                else if (c == ',' && nesting == 0) return i;
            }
        }
        return -1;
    }

    String propertyPattern(String expression) {
        return propertyPatterns.computeIfAbsent(expression, pattern -> {
            String regex = generated.names().field("PROPERTY_PATTERN");
            generated.addField(out -> out.line("private static final org.sjf4j.regex.Regex "
                    + regex + " = org.sjf4j.schema.SchemaUtil.compileRegex("
                    + literal(pattern) + ", \"patternProperties\", null, null, " + engine + ");"));
            return regex;
        });
    }

    List<String> emitInputNumber(SchemaCheck.NumberCheck check, String number, String failure) {
        List<String> lines = new ArrayList<>();
        emitNumber(lines, check, SchemaValue.dynamic(), number, helperPrefix, 0, failure, number);
        return lines;
    }

    List<String> emitInputMatch(SchemaCheck check, String raw, String strict, String action) {
        List<String> lines = new ArrayList<>();
        lines.add("if (" + branchPredicate(check, SchemaValue.dynamic(), raw, strict) + ") " + action);
        declareAccess(lines);
        access = null;
        return lines;
    }

    /** Lazy member predicates share a scratch access in the containing object. */
    String inputPredicate(SchemaCheck check, String raw, String strict) {
        return branchPredicate(check, SchemaValue.dynamic(), raw, strict);
    }

    List<String> inputPredicateSetup() {
        List<String> lines = new ArrayList<>();
        declareAccess(lines);
        access = null;
        return lines;
    }

    List<String> emitRoot(SchemaCheck check, SchemaValue value, String variable,
                          String strictFormat,
                          String onFailure) {
        // Root and nested checks share the same null/type applicability rules.
        // Static POJOs must reject null for type:object and skip object-only
        // keywords on null when no object type is required.
        List<String> lines = new ArrayList<String>();
        emitValue(lines, check, value, variable, helperPrefix, strictFormat, 0, onFailure);
        declareAccess(lines);
        // Each materialized input subtree has its own local declaration.
        access = null;
        return DIAGNOSTIC_FAILURE.equals(onFailure) ? formatDiagnosticLines(lines) : lines;
    }

    List<String> emit(SchemaCheck.ObjectCheck check, String variable, String strictFormat, String onFailure) {
        List<String> lines = emit(check, variable, null, strictFormat, "", onFailure);
        declareAccess(lines);
        return lines;
    }

    private List<String> emit(SchemaCheck.ObjectCheck check, String variable, SchemaValue owner,
                              String strictFormat,
                              String prefix, String onFailure) {
        List<String> statements = new ArrayList<String>();
        String adapter = owner == null ? null : owner.externalAdapter;
        DynamicMembers dynamicMembers = check.directDynamicMembers ? new DynamicMembers() : null;
        String count = objectSize(check, adapter, variable);
        Map<String, String> presence = new LinkedHashMap<>();
        Map<String, String> projectedValues = new LinkedHashMap<>();
        for (Map.Entry<String, org.sjf4j.processor.property.PropertyAccess> entry : check.nullablePresence.entrySet()) {
            String present = locals.newName("present");
            String value = locals.newName(entry.getKey());
            statements.add(entry.getValue().type() + " " + value + " = "
                    + NodeReadEmitter.property(entry.getValue(), variable) + ";");
            projectedValues.put(entry.getKey(), value);
            statements.add("boolean " + present + " = " + value + " != null;");
            presence.put(entry.getKey(), present);
            count += " - (" + present + " ? 0 : 1)";
        }
        String missing = null;
        String hasMissing = null;
        if (check.dynamicProjection != null) {
            missing = locals.newName("projectedMissing");
            String name = locals.newName("projectedName");
            String predicate = check.dynamicProjection.expression(
                    names -> projectionNamesExpression(names, name),
                    pattern -> propertyPattern(pattern) + ".find(" + name + ")");
            statements.add("java.util.Set<String> " + missing
                    + " = org.sjf4j.schema.SchemaNullability.missingDeclaredProperties("
                    + variable + ", " + name + " -> " + predicate + ");");
            // Most object instances have no projected missing members. Keep
            // that common case out of the per-property set lookup path.
            hasMissing = locals.newName("hasProjectedMissing");
            statements.add("boolean " + hasMissing + " = !" + missing + ".isEmpty();");
            count += " - " + missing + ".size()";
        }
        count = "(" + count + ")";
        if (!check.dynamic) {
            for (SchemaCheck.Required member : check.required) {
                String present = presence.get(member.name);
                if (present != null) statements.add("if (!" + present + ") "
                        + fail(onFailure, check.requiredDiagnostic));
            }
        }
        if (!check.dynamic) {
            for (SchemaCheck.DependentRequired dependency : check.dependentRequired) {
                String trigger = presence.getOrDefault(dependency.trigger, "true");
                for (String name : dependency.dependencies) {
                    String present = presence.getOrDefault(name, check.declaredNames.contains(name) ? "true" : "false");
                    if (!"true".equals(present))
                        statements.add("if (" + trigger + " && !" + present + ") "
                                + fail(onFailure, dependency.diagnostic));
                }
            }
            if (check.additionalPropertiesFalse) {
                for (Map.Entry<String, String> entry : presence.entrySet()) {
                    if (!check.allowedNames.contains(entry.getKey()))
                        statements.add("if (" + entry.getValue() + ") "
                                + fail(onFailure, check.additionalPropertiesDiagnostic));
                }
            }
        }
        if ((check.minProperties != null && check.minProperties > 0)
                || check.maxProperties != null) {
            if (check.minProperties != null && check.minProperties > 0) {
                statements.add("if (" + count + " < " + check.minProperties + ") " + fail(onFailure, check.minPropertiesDiagnostic));
            }
            if (check.maxProperties != null) {
                statements.add("if (" + count + " > " + check.maxProperties + ") " + fail(onFailure, check.maxPropertiesDiagnostic));
            }
        }
        if (check.dynamic) {
            // propertyNames is an independent assertion over each key string.
            // No property value is read, and no name is marked as covered.
            String keySet = adapter != null ? adapter + ".keySetInObject(" + variable + ")"
                    : (check.jsonObject || check.typedMap) ? variable + ".keySet()"
                    : "org.sjf4j.Nodes.keySetInObject(" + variable + ")";
            boolean scanCoverage = check.additionalPropertiesFalse || check.additionalPropertiesCheck != null
                    || !check.patternProperties.isEmpty();
            // The boolean/default-engine path can conjoin name and value
            // tests in a single traversal. Preserve diagnostic ordering,
            // custom engine behavior and same-instance dependency execution.
            boolean fuseNames = check.pureBooleanPredicates && check.dependentSchemas.isEmpty()
                    && scanCoverage && !closedRequiredObject(check) && !check.dynamicOnlyAdditional
                    && check.propertyNamesCheck != null && check.propertyNamesCheck.kind != SchemaCheck.Kind.PASS
                    && !(check.propertyNamesCheck.kind == SchemaCheck.Kind.REJECT && presence.isEmpty() && missing == null);
            if (!fuseNames && check.propertyNamesCheck != null
                    && check.propertyNamesCheck.kind != SchemaCheck.Kind.PASS) {
                if (check.propertyNamesCheck.kind == SchemaCheck.Kind.REJECT && presence.isEmpty() && missing == null) {
                    // Only the diagnostic path needs the first failing name.
                    if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
                        String keys = locals.newName("propertyNames");
                        statements.add("java.util.Set<String> " + keys + " = " + keySet + ";");
                        InstancePath previousPath = instancePath;
                        instancePath = namePath(keys + ".iterator().next()", null, true);
                        statements.add("if (!" + keys + ".isEmpty()) "
                                + fail(onFailure, check.propertyNamesDiagnostic));
                        instancePath = previousPath;
                    } else {
                        statements.add("if (!" + keySet + ".isEmpty()) "
                                + fail(onFailure, check.propertyNamesDiagnostic));
                    }
                } else {
                    String key = locals.newName("propertyName");
                    List<String> nameChecks = new ArrayList<>();
                    emitPropertyNameCheck(nameChecks, check, key, strictFormat, onFailure);
                    if (!nameChecks.isEmpty()) {
                        statements.add("for (String " + key + " : " + keySet + ") {");
                        skipProjectedKeys(statements, presence, missing, key);
                        statements.addAll(nameChecks);
                        statements.add("}");
                    }
                }
            }
            // Each dependentSchemas branch checks the containing object, not
            // its trigger value. Local additionalProperties coverage is untouched.
            if (!check.dependentSchemas.isEmpty()) {
                List<String> branches = new ArrayList<String>();
                int branch = 0;
                for (SchemaCheck.DependentSchema dependency : check.dependentSchemas) {
                    List<String> nested = new ArrayList<String>();
                    emitValue(nested, dependency.check,
                            check.dependentValue.nonNull(), variable,
                            prefix + "DEPENDENT_SCHEMA_" + branch++, strictFormat, 0, onFailure);
                    if (nested.isEmpty()) continue;
                    branches.add("if (" + presence.getOrDefault(dependency.trigger, objectContains(check, adapter, variable, missing, dynamicMembers, dependency.trigger)) + ") {");
                    for (String statement : nested) branches.add("    " + statement);
                    branches.add("}");
                }
                statements.addAll(branches);
            }
            for (SchemaCheck.Required required : check.required) {
                String contains = presence.getOrDefault(required.name, objectContains(check, adapter, variable, missing, dynamicMembers, required.name));
                statements.add("if (!" + contains + ") " + fail(onFailure, check.requiredDiagnostic));
            }
            if (!check.dependentRequired.isEmpty()) {
                for (SchemaCheck.DependentRequired dependency : check.dependentRequired) {
                    StringBuilder absent = new StringBuilder();
                    for (String name : dependency.dependencies) {
                        if (absent.length() != 0) absent.append(" || ");
                        absent.append("!").append(presence.getOrDefault(name, objectContains(check, adapter, variable, missing, dynamicMembers, name)));
                    }
                    statements.add("if (" + presence.getOrDefault(dependency.trigger, objectContains(check, adapter, variable, missing, dynamicMembers, dependency.trigger))
                            + " && (" + absent + ")) " + fail(onFailure, dependency.diagnostic));
                }
            }
            // Coverage belongs only to sibling properties and patternProperties.
            // Applicators and dependentSchemas do not contribute to this set.
            if (closedRequiredObject(check)) {
                // All allowed names are already proven present by required.
                // A larger cardinality is exactly an additional member.
                statements.add("if (" + count + " > " + check.allowedNames.size() + ") "
                        + fail(onFailure, check.additionalPropertiesDiagnostic));
            } else if (check.dynamicOnlyAdditional) {
                // Declared fields have a known physical namespace. Projected
                // nulls are absent; all other declared keys are present.
                for (String name : check.declaredNames) {
                    if (check.allowedNames.contains(name)) continue;
                    String present = presence.getOrDefault(name, "true");
                    statements.add("if (" + present + " && !(" + coverageOnlyPredicate(check, literal(name)) + ")) "
                            + fail(onFailure, check.additionalPropertiesDiagnostic));
                }
                String dynamic = dynamicMembers == null ? locals.newName("dynamic") : dynamicMembers.read();
                String key = locals.newName("key");
                if (dynamicMembers == null)
                    statements.add("java.util.Map<String, Object> " + dynamic
                            + " = org.sjf4j.InternalAccess.dynamicMembers(" + variable + ");");
                statements.add("if (" + dynamic + " != null) {");
                statements.add("    for (String " + key + " : " + dynamic + ".keySet()) {");
                statements.add("        if (!(" + coverageOnlyPredicate(check, key) + ")) "
                        + fail(onFailure, check.additionalPropertiesDiagnostic));
                statements.add("    }");
                statements.add("}");
            } else if (scanCoverage) {
                String key = locals.newName("key");
                String covered = locals.newName("covered");
                // Concrete string-keyed maps already expose the selected
                // value through the entry. Avoid another hash lookup.
                boolean readsValues = check.patternProperties.stream().anyMatch(pattern -> pattern.check.kind != SchemaCheck.Kind.PASS)
                        || check.additionalPropertiesCheck != null && check.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS;
                String entry = check.typedMap && check.pureBooleanPredicates && readsValues
                        ? locals.newName("entry") : null;
                if (entry == null) {
                    statements.add("for (String " + key + " : " + keySet + ") {");
                } else {
                    statements.add("for (java.util.Map.Entry<String, " + check.elementValue.type + "> "
                            + entry + " : " + variable + ".entrySet()) {");
                    statements.add("    String " + key + " = " + entry + ".getKey();");
                }
                skipProjectedKeys(statements, presence, missing, key);
                if (fuseNames) emitPropertyNameCheck(statements, check, key, strictFormat, onFailure);
                // Pure coverage predicates are a union of names. Once a key
                // is covered, another PASS pattern cannot affect validation.
                boolean coverageOnly = check.pureBooleanPredicates && check.patternProperties.stream()
                        .allMatch(pattern -> pattern.check.kind == SchemaCheck.Kind.PASS);
                statements.add("    boolean " + covered + " = "
                        + (coverageOnly ? coverageOnlyPredicate(check, key) : allowedNamePredicate(check, key)) + ";");
                int patternIndex = 0;
                List<SchemaCheck.PatternProperty> patterns = coverageOnly
                        ? java.util.Collections.emptyList() : check.patternProperties;
                for (SchemaCheck.PatternProperty pattern : patterns) {
                    String match = patternMatch(pattern, key);
                    if (check.pureBooleanPredicates && pattern.check.kind == SchemaCheck.Kind.PASS)
                        match = "!" + covered + " && " + match;
                    statements.add("    if (" + match + ") {");
                    statements.add("        " + covered + " = true;");
                    if (pattern.check.kind != SchemaCheck.Kind.PASS) {
                        String element = locals.newName("element");
                        if (adapter == null && !check.typedMap) {
                            rawKinds.put(element, locals.newName(element + "Kind"));
                        }
                        if (entry == null) emitObjectRead(statements, "        ", check, adapter, owner, variable, key, element);
                        else statements.add("        " + check.elementValue.type + " " + element + " = " + entry + ".getValue();");
                        InstancePath previousPath = instancePath;
                        instancePath = namePath(key, null, DIAGNOSTIC_FAILURE.equals(onFailure));
                        List<String> children = new ArrayList<String>();
                        emitValue(children, pattern.check, check.elementValue, element,
                                prefix + "PATTERN_" + patternIndex, strictFormat, 0, onFailure);
                        instancePath = previousPath;
                        for (String statement : children) statements.add("        " + statement);
                    }
                    statements.add("    }");
                    patternIndex++;
                }
                if (check.additionalPropertiesFalse) {
                    statements.add("    if (!" + covered + ") " + fail(onFailure, check.additionalPropertiesDiagnostic));
                } else if (check.additionalPropertiesCheck != null
                        && check.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS) {
                    String element = locals.newName("additional");
                    statements.add("    if (!" + covered + ") {");
                    if (adapter == null && !check.typedMap) {
                        rawKinds.put(element, locals.newName(element + "Kind"));
                    }
                    if (entry == null) emitObjectRead(statements, "        ", check, adapter, owner, variable, key, element);
                    else statements.add("        " + check.elementValue.type + " " + element + " = " + entry + ".getValue();");
                    InstancePath previousPath = instancePath;
                    instancePath = namePath(key, null, DIAGNOSTIC_FAILURE.equals(onFailure));
                    List<String> children = new ArrayList<String>();
                    emitValue(children, check.additionalPropertiesCheck, check.elementValue,
                            element, prefix + "ADDITIONAL", strictFormat, 0, onFailure);
                    instancePath = previousPath;
                    for (String statement : children) statements.add("        " + statement);
                    statements.add("    }");
                }
                statements.add("}");
            }
        }

        int index = 0;
        for (SchemaCheck.PropertyCheck property : check.properties) {
            String cached = projectedValues.get(property.name);
            String local = cached == null ? locals.newName(property.name) : cached;
            boolean rawRead = property.staticAccess == null && adapter == null && !check.typedMap;
            if (rawRead) rawKinds.put(local, locals.newName(local + "Kind"));
            List<String> lines = new ArrayList<String>();
            InstancePath parentPath = instancePath;
            instancePath = namePath(literal(property.name), property.name,
                    DIAGNOSTIC_FAILURE.equals(onFailure));
            emitNestedValue(lines, property.check, property.value, local,
                    prefix + "SUB_" + index++, strictFormat, 0, onFailure);
            instancePath = parentPath;
            // Type-known checks may fold to no assertions. Do not read a
            // property (or convert its codec) merely to discard the result.
            if (lines.isEmpty()) continue;
            boolean required = false;
            for (SchemaCheck.Required member : check.required) {
                if (member.name.equals(property.name)) {
                    required = true;
                    break;
                }
            }
            boolean reads = property.check.kind != SchemaCheck.Kind.REJECT;
            boolean conditional = (check.dynamic && property.staticAccess == null && !required)
                    || presence.containsKey(property.name) || (missing != null && !required);
            String key = literal(property.name);
            if (reads && rawRead) {
                // ValueRaw already resolves physical presence. Snapshot the
                // node and kind before nested assertions reuse the Access.
                if (dynamicMembers != null && !check.declaredNames.contains(property.name)) {
                    emitDynamicMemberRead(statements, dynamicMembers.read(), key, local);
                } else {
                    emitObjectRead(statements, "", check, adapter, owner, variable, key, local);
                }
            }
            if (conditional) {
                String present = presence.get(property.name);
                if (present == null) {
                    if (reads && rawRead) present = access + ".present" + (missing == null ? ""
                            : " && (!" + hasMissing + " || !" + missing + ".contains(" + key + "))");
                    else if (property.staticAccess != null && missing != null) present = "!" + missing + ".contains(" + key + ")";
                    else present = objectContains(check, adapter, variable, missing, dynamicMembers, property.name);
                }
                statements.add("if (" + present + ") {");
            }
            if (reads && !rawRead && cached == null) {
                String read = property.staticAccess != null
                        ? (projectedValues.containsKey(property.name) ? projectedValues.get(property.name)
                            : NodeReadEmitter.property(property.staticAccess, variable))
                        : check.typedMap ? variable + ".get(" + key + ")"
                        : NodeReadEmitter.externalName(adapter, variable, key);
                String localType = property.check.kind == SchemaCheck.Kind.ENCODED
                        ? ((SchemaCheck.Encoded) property.check).codec.domain.toString()
                        : check.typedMap ? check.elementValue.type.toString()
                        : adapter != null ? owner.childType.toString()
                        : property.value.localType();
                statements.add((conditional ? "    " : "") + localType + " " + local + " = " + read + ";");
            }
            for (String line : lines) {
                statements.add((conditional ? "    " : "") + line);
            }
            if (conditional) statements.add("}");
        }
        // Do not materialize the backing-map view when all observations folded
        // to constants or direct declared fields.
        if (dynamicMembers != null && dynamicMembers.name != null) {
            statements.add(0, "java.util.Map<String, Object> " + dynamicMembers.name
                    + " = org.sjf4j.InternalAccess.dynamicMembers(" + variable + ");");
        }
        return statements;
    }

    /** Lazily bind the backing map only if a selected assertion observes it. */
    private final class DynamicMembers {
        String name;

        String read() {
            if (name == null) name = locals.newName("dynamicMembers");
            return name;
        }
    }

    private void emitPropertyNameCheck(List<String> statements, SchemaCheck.ObjectCheck check,
                                       String key, String strictFormat, String onFailure) {
        String validName = branchPredicate(check.propertyNamesCheck, SchemaValue.dynamic(), key, strictFormat);
        if ("true".equals(validName)) return;
        InstancePath previousPath = instancePath;
        instancePath = namePath(key, null, DIAGNOSTIC_FAILURE.equals(onFailure));
        statements.add("    if (!(" + validName + ")) " + fail(onFailure, check.propertyNamesDiagnostic));
        instancePath = previousPath;
    }

    private String coverageOnlyPredicate(SchemaCheck.ObjectCheck check, String key) {
        List<String> covered = new ArrayList<>();
        covered.add(allowedNamePredicate(check, key));
        for (SchemaCheck.PatternProperty pattern : check.patternProperties)
            covered.add("(" + patternMatch(pattern, key) + ")");
        return String.join(" || ", covered);
    }

    private String patternMatch(SchemaCheck.PatternProperty pattern, String key) {
        String match = propertyPattern(pattern.expression) + ".find(" + key + ")";
        if (pattern.excludedNames.isEmpty()) return match;
        List<String> excluded = new ArrayList<>();
        for (String name : pattern.excludedNames)
            excluded.add("!" + key + ".equals(" + literal(name) + ")");
        return String.join(" && ", excluded) + " && " + match;
    }

    private static String allowedNamePredicate(SchemaCheck.ObjectCheck check, String key) {
        List<String> names = new ArrayList<>();
        for (String name : check.allowedNames)
            names.add(key + ".equals(" + literal(name) + ")");
        return names.isEmpty() ? "false" : String.join(" || ", names);
    }

    private static void skipProjectedKeys(List<String> statements, Map<String, String> presence, String missing, String key) {
        if (missing != null) statements.add("    if (" + missing + ".contains(" + key + ")) continue;");
        for (Map.Entry<String, String> entry : presence.entrySet())
            statements.add("    if (!" + entry.getValue() + " && " + key + ".equals(" + literal(entry.getKey()) + ")) continue;");
    }

    /** Only a closed, pattern-free scope with every allowed name required admits a size proof. */
    private static boolean closedRequiredObject(SchemaCheck.ObjectCheck check) {
        if (!check.additionalPropertiesFalse || !check.patternProperties.isEmpty()) return false;
        for (String allowed : check.allowedNames) {
            boolean required = false;
            for (SchemaCheck.Required member : check.required) {
                if (allowed.equals(member.name)) {
                    required = true;
                    break;
                }
            }
            if (!required) return false;
        }
        return true;
    }

    private static String objectSize(SchemaCheck.ObjectCheck check, String adapter, String variable) {
        if (adapter != null) return adapter + ".sizeInObject(" + variable + ")";
        if (check.jsonObject || check.typedMap) return variable + ".size()";
        return check.dynamic ? "org.sjf4j.node.NodeWalker.sizeInObject(" + variable + ")"
                : Integer.toString(check.staticPropertyCount);
    }

    private static String objectContains(SchemaCheck.ObjectCheck check, String adapter,
                                         String variable, String missing, DynamicMembers dynamicMembers, String name) {
        String key = literal(name);
        String test;
        if (dynamicMembers != null) {
            if (check.declaredNames.contains(name)) test = "true";
            else {
                String members = dynamicMembers.read();
                test = "(" + members + " != null && " + members + ".containsKey(" + key + "))";
            }
        } else {
            test = objectContains(check, adapter, variable, key);
        }
        return missing == null ? test : "(!" + missing + ".contains(" + key + ") && " + test + ")";
    }

    private String projectionNamesExpression(java.util.Set<String> names, String name) {
        if (names.size() == 1) return name + ".equals(" + literal(names.iterator().next()) + ")";
        String helper = projectionNameHelpers.computeIfAbsent(names, members -> {
            String method = generated.names().helperMethod("projectedName");
            generated.addHelper(method, out -> {
                out.beginBlock("private static boolean " + method + "(String name)");
                out.beginBlock("switch (name)");
                for (String member : members) out.line("case " + literal(member) + ":");
                out.line("    return true;");
                out.line("default: return false;");
                out.endBlock();
                out.endBlock();
            });
            return method;
        });
        return helper + "(" + name + ")";
    }

    private static String objectContains(SchemaCheck.ObjectCheck check, String adapter,
                                         String variable, String key) {
        if (adapter != null) return adapter + ".containsInObject(" + variable + ", " + key + ")";
        if (check.jsonObject || check.typedMap) return variable + ".containsKey(" + key + ")";
        return "org.sjf4j.node.NodeWalker.containsInObject(" + variable + ", " + key + ")";
    }

    private void emitObjectRead(List<String> lines, String indent, SchemaCheck.ObjectCheck check, String adapter,
                                SchemaValue owner, String variable, String key, String local) {
        if (check.typedMap) {
            lines.add(indent + check.elementValue.type + " " + local + " = "
                    + variable + ".get(" + key + ");");
            return;
        }
        if (adapter != null) {
            lines.add(indent + owner.childType + " " + local + " = "
                    + NodeReadEmitter.externalName(adapter, variable, key) + ";");
            return;
        }
        if (access == null) access = locals.newName("access");
        lines.add(indent + "org.sjf4j.node.NodeWalker.accessForValueRawInObject("
                + variable + ", " + key + ", " + access + ", " + DEFAULT_CONFIG + ");");
        lines.add(indent + "Object " + local + " = " + access + ".node;");
        lines.add(indent + "org.sjf4j.NodeKind " + rawKinds.get(local) + " = " + access + ".kind;");
    }

    /**
     * Known dynamic JOJO names need neither owner classification nor property
     * discovery. Keep the existing ValueRaw conversion and presence contract,
     * including explicit null, Optional, codecs and the MISSING sentinel.
     */
    private void emitDynamicMemberRead(List<String> lines, String members, String key, String local) {
        if (access == null) access = locals.newName("access");
        if (dynamicMemberReader == null) {
            String method = generated.names().helperMethod("readDynamicMember");
            generated.addHelper(method, out -> {
                out.beginBlock("private static void " + method
                        + "(java.util.Map<String, Object> members, String key, org.sjf4j.node.NodeWalker.Access access)");
                out.line("Object raw = members == null ? null : members.get(key);");
                out.beginBlock("if (raw == null && (members == null || !members.containsKey(key)))");
                out.line("access.missingValueRaw();");
                out.line("return;");
                out.endBlock();
                out.line("access.present = true;");
                out.line("org.sjf4j.node.NodeMapper.toValueRaw(raw, null, access, " + DEFAULT_CONFIG + ");");
                out.endBlock();
            });
            dynamicMemberReader = method;
        }
        lines.add(dynamicMemberReader + "(" + members + ", " + key + ", " + access + ");");
        lines.add("Object " + local + " = " + access + ".node;");
        lines.add("org.sjf4j.NodeKind " + rawKinds.get(local) + " = " + access + ".kind;");
    }

    private void declareAccess(List<String> lines) {
        if (access != null) {
            lines.add(0, "org.sjf4j.node.NodeWalker.Access " + access
                    + " = new org.sjf4j.node.NodeWalker.Access();");
        }
    }

    private final Map<String, String> codecFields = new LinkedHashMap<>();

    private void emitEncoded(List<String> lines, SchemaCheck.Encoded check, String expression, String planName,
                             String strictFormat, int depth, String onFailure) {
        SchemaCodec codec = check.codec;
        String raw = locals.newName("rawValue");
        List<String> body = new ArrayList<>();
        emitValue(body, check.child, codec.rawValue, raw, planName,
                strictFormat, depth, onFailure);
        if (body.isEmpty()) return;

        String encoded;
        if (codec.declaration != null && codec.pattern == null) {
            encoded = codec.reference() + ".valueToRaw(" + expression + ")";
        } else {
            String initializer = codec.initializer();
            String field = codecFields.get(initializer);
            if (field == null) {
                field = generated.names().field("VALUE_CODEC");
                codecFields.put(initializer, field);
                String name = field;
                generated.addField(out -> out.line("private static final org.sjf4j.value.ValueInfo "
                        + name + " = " + initializer + ";"));
            }
            encoded = "(" + codec.rawValue.type + ") " + field + ".valueToRaw(" + expression + ")";
        }
        lines.add(codec.rawValue.type + " " + raw + " = " + expression
                + " == null ? null : " + encoded + ";");
        lines.addAll(body);
    }

    private void emitUnwrapped(List<String> lines, SchemaCheck.Unwrapped check, SchemaValue value,
                               String expression, String planName, String strictFormat, int depth,
                               String onFailure) {
        String content = locals.newName("content");
        List<String> body = new ArrayList<>();
        emitValue(body, check.child, check.content, content, planName, strictFormat, depth, onFailure);
        if (body.isEmpty()) return;
        // An Object-typed content may contain further runtime wrapper layers.
        // Project them once at this location rather than in each keyword predicate.
        String projection = "java.lang.Object".equals(check.content.type.toString())
                ? "org.sjf4j.util.Optionals.unwrapAll(" + expression + ")"
                : OptionalEmitter.unwrap(check.wrapperKind, expression, !value.nullable);
        lines.add(check.content.type + " " + content + " = " + projection + ";");
        lines.addAll(body);
    }

    // Keep small checks inline; isolate wide nested containers so their
    // callers do not accumulate the bytecode of every child assertion.
    private static final int WIDE_CONTAINER_THRESHOLD = 8;

    private static boolean wideContainer(SchemaCheck check) {
        if (check.kind == SchemaCheck.Kind.SHAPE_GUARD) {
            return wideContainer(((SchemaCheck.ShapeGuard) check).child);
        }
        if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) {
                if (wideContainer(child)) return true;
            }
        }
        if (check.kind == SchemaCheck.Kind.OBJECT) {
            SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
            return object.properties.size() >= WIDE_CONTAINER_THRESHOLD
                    || object.required.size() >= WIDE_CONTAINER_THRESHOLD;
        }
        if (check.kind == SchemaCheck.Kind.ARRAY) {
            return ((SchemaCheck.ArrayCheck) check).prefixItems.size() >= WIDE_CONTAINER_THRESHOLD;
        }
        return false;
    }

    private void emitNestedValue(List<String> lines, SchemaCheck check, SchemaValue value, String expression,
                                 String planName, String strictFormat, int depth, String onFailure) {
        if ("return false;".equals(onFailure) && wideContainer(check)) {
            String predicate = branchPredicate(check, value, expression, strictFormat);
            if (!"true".equals(predicate)) lines.add("if (!(" + predicate + ")) " + onFailure);
            return;
        }
        emitValue(lines, check, value, expression, planName, strictFormat, depth, onFailure);
    }

    private void emitValue(List<String> lines, SchemaCheck check, SchemaValue value, String expression,
                           String planName, String strictFormat, int depth,
                           String onFailure) {
        if (sharedPredicateEligible(check, value) && !DIAGNOSTIC_FAILURE.equals(onFailure)) {
            lines.add("if (!" + branchPredicate(check, value, expression, strictFormat) + ") " + onFailure);
            return;
        }
        emitValueInline(lines, check, value, expression, planName, strictFormat, depth, onFailure);
    }

    static String fallbackComment(String reason) {
        // Avoid Unicode escapes and newlines in generated line comments.
        return reason.replace('\\', '/').replace('\r', ' ').replace('\n', ' ');
    }

    private static boolean sharedPredicateEligible(SchemaCheck check, SchemaValue value) {
        return check.sharedReference && value.shape == SchemaValue.Shape.DYNAMIC
                && value.externalAdapter == null
                && (value.type == null || "java.lang.Object".equals(value.type.toString()));
    }

    private void emitValueInline(List<String> lines, SchemaCheck check, SchemaValue value, String expression,
                                 String planName, String strictFormat, int depth, String onFailure) {
        // Flatten pure presence applicators for dynamic nodes without changing
        // the order of short-circuit property lookups or throwing diagnostics.
        if ("return false;".equals(onFailure) && value.shape == SchemaValue.Shape.DYNAMIC
                && value.externalAdapter == null && ObjectPredicate.applicator(check)) {
            ObjectPredicate predicate = ObjectPredicate.of(check, false);
            // A Node already supports direct key scans; keep those compiled
            // checks rather than introducing eager regex scans into short-circuit predicates.
            if (predicate != null && predicate.patterns.isEmpty()) {
                java.util.function.Function<List<String>, String> all = names -> presenceTest(names, expression, true, predicate.projection);
                java.util.function.Function<List<String>, String> any = names -> presenceTest(names, expression, false, predicate.projection);
                String object = predicate.test(true, all, any, pattern -> "false", member -> "true", closed -> "true", null);
                String other = predicate.test(false, all, any, pattern -> "false", member -> "true", closed -> "true", null);
                if (object.equals(other)) {
                    if (!"true".equals(object)) lines.add("if (!(" + object + ")) " + onFailure);
                } else {
                    String shape = jsonShape(value, expression) + " == org.sjf4j.JsonType.OBJECT";
                    lines.add("if (!(" + shape + " ? " + object + " : " + other + ")) " + onFailure);
                }
                return;
            }
        }
        switch (check.kind) {
            case UNWRAPPED:
                emitUnwrapped(lines, (SchemaCheck.Unwrapped) check, value, expression,
                        planName, strictFormat, depth, onFailure);
                return;
            case ENCODED:
                emitEncoded(lines, (SchemaCheck.Encoded) check, expression,
                        planName, strictFormat, depth, onFailure);
                return;
            case PASS:
                return;
            case TYPE:
                emitType(lines, (SchemaCheck.TypeCheck) check, value, expression, onFailure);
                return;
            case SHAPE_GUARD:
                emitShapeGuard(lines, (SchemaCheck.ShapeGuard) check, value, expression,
                        planName, strictFormat, depth, onFailure, false, null);
                return;
            case REFERENCE:
                SchemaCheck.ReferenceCheck reference = (SchemaCheck.ReferenceCheck) check;
                if (reference.target == null) throw new IllegalStateException("unbound schema reference: " + reference.uri);
                String rawKind = rawKinds.get(expression);
                Map<SchemaCheck.ReferenceCheck, String> helpers =
                        rawKind == null ? referenceHelpers : rawReferenceHelpers;
                String helper = helpers.get(reference);
                if (helper == null) {
                    helper = generated.names().helperMethod("matchesReference");
                    helpers.put(reference, helper);
                    final String method = helper;
                    final String parameterType = value.type == null ? "Object" : value.type.toString();
                    List<String> body = new ArrayList<String>();
                    NameAllocator parentLocals = locals;
                    String parentAccess = access;
                    Map<String, String> parentKinds = rawKinds;
                    locals = generated.names().helperLocals("value", "strictFormat", "valueKind");
                    access = null;
                    rawKinds = new LinkedHashMap<String, String>();
                    if (rawKind != null) rawKinds.put("value", "valueKind");
                    try {
                        emitValue(body, reference.target, value.declaredNullability(), "value", method,
                                "strictFormat", 0, "return false;");
                        declareAccess(body);
                    } finally {
                        locals = parentLocals;
                        access = parentAccess;
                        rawKinds = parentKinds;
                    }
                    final boolean alwaysRejects = !body.isEmpty()
                            && "return false;".equals(body.get(body.size() - 1));
                    generated.addHelper(method, out -> {
                        out.beginBlock("private static boolean " + method + "("
                                + parameterType + " value"
                                + (rawKind == null ? "" : ", org.sjf4j.NodeKind valueKind")
                                + ", boolean strictFormat)");
                        for (String statement : body) out.line(statement);
                        if (!alwaysRejects) out.line("return true;");
                        out.endBlock();
                    });
                }
                lines.add("if (!" + helper + "(" + expression
                        + (rawKind == null ? "" : ", " + rawKind) + ", " + strictFormat
                        + ")) " + fail(onFailure, reference.diagnostic));
                return;
            case RUNTIME_SUBTREE: {
                SchemaCheck.RuntimeSubtree local = (SchemaCheck.RuntimeSubtree) check;
                if (local.reason != null) lines.add("// Runtime subtree: " + fallbackComment(local.reason));
                String subplan = fallbackPlan.subplanReference(local.uri);
                String scope = fallbackPlan.scopeReference(local.scope);
                String suffix = scope == null ? "" : ", " + scope;
                String predicate = scope == null ? subplan + ".isValid(" :
                        "org.sjf4j.schema.SchemaSupport.isValid(" + subplan + ", ";
                String invalid = "if (!" + predicate + expression + ", " + strictFormat + suffix + "))";
                if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
                    // Reuse the materialized input; build the enclosing path only on failure.
                    lines.add(invalid + " {");
                    lines.add("    org.sjf4j.schema.SchemaSupport.requireValid(" + subplan + ", " + expression
                            + ", org.sjf4j.path.JsonPointer.parse(" + instancePath.pointer + ").tail(), "
                            + strictFormat + suffix + ");");
                    // Retain the first verdict even if a user-defined check changes on reevaluation.
                    lines.add("    " + fail(onFailure, local.diagnostic));
                    lines.add("}");
                } else {
                    lines.add(invalid + " " + onFailure);
                }
                return;
            }
            case FALLBACK:
                throw new IllegalStateException("Incomplete schema check reached direct emission");
            case STRING:
                emitString(lines, (SchemaCheck.StringCheck) check, value, expression, planName, depth,
                        strictFormat, onFailure);
                return;
            case NUMBER:
                emitNumber(lines, (SchemaCheck.NumberCheck) check, value, expression, planName, depth, onFailure);
                return;
            case ARRAY:
                emitArray(lines, (SchemaCheck.ArrayCheck) check, value, expression,
                        planName, strictFormat, depth, onFailure, false);
                return;
            case ONE_OF:
                emitOneOf(lines, (SchemaCheck.OneOfCheck) check, value, expression,
                        planName, strictFormat, depth, onFailure);
                return;
            case GENERIC_ONE_OF:
                emitGenericOneOf(lines, (SchemaCheck.GenericOneOfCheck) check,
                        value, expression, planName, strictFormat, onFailure);
                return;
            case IF_THEN_ELSE:
                emitConditional(lines, (SchemaCheck.ConditionalCheck) check,
                        value, expression, strictFormat, onFailure);
                return;
            case ALL_OF:
            case ANY_OF:
            case NOT:
                emitApplicator(lines, (SchemaCheck.ApplicatorCheck) check,
                        value, expression, strictFormat, onFailure);
                return;
            case OBJECT:
                SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
                // Logical @NodeValue instances remain leaves even if their
                // serialized raw representation is a Map or List. Never unwrap
                // them to traverse the raw encoding as an object.
                // Dynamic Nodes traversal does not imply an unknown JSON
                // shape: a final POJO may still be a known object even when
                // direct field access is unavailable.
                boolean unknownShape = object.dynamic
                        && value.shape != SchemaValue.Shape.OBJECT;
                if (object.typeRequired) {
                    if (unknownShape) {
                        lines.add("if (" + jsonShape(value, expression)
                                + " != org.sjf4j.JsonType.OBJECT) " + fail(onFailure, object.typeDiagnostic));
                    } else if (value.nullable) {
                        lines.add("if (" + expression + " == null) " + fail(onFailure, object.typeDiagnostic));
                    }
                    lines.addAll(emit(object, expression, value, strictFormat, planName + "_", onFailure));
                } else if (unknownShape || value.nullable) {
                    String applies = unknownShape
                            ? jsonShape(value, expression) + " == org.sjf4j.JsonType.OBJECT"
                            : expression + " != null";
                    lines.add("if (" + applies + ") {");
                    for (String statement : emit(object, expression, value, strictFormat,
                            planName + "_", onFailure)) lines.add("    " + statement);
                    lines.add("}");
                } else {
                    lines.addAll(emit(object, expression, value, strictFormat, planName + "_", onFailure));
                }
                return;
            case REJECT:
                // Keep following checks reachable in Java source; JIT folds this branch.
                lines.add("if (java.lang.Boolean.TRUE) " + fail(onFailure, check.diagnostic));
                return;
            case LITERAL:
                emitLiteral(lines, (SchemaCheck.LiteralCheck) check, value, expression, onFailure);
                return;
            case ALL: {
                SchemaValue currentValue = value;
                String provenShape = null;
                String number = null;
                List<SchemaCheck> siblings = ((SchemaCheck.AllCheck) check).checks;
                for (SchemaCheck child : siblings) {
                    if (child.kind == SchemaCheck.Kind.TYPE) {
                        SchemaCheck.TypeCheck type = (SchemaCheck.TypeCheck) child;
                        // Only reuse facts from a sibling assertion on the same value.
                        String single = type.types.size() == 1 ? type.types.get(0) : null;
                        number = null;
                        if ("integer".equals(single) && currentValue.shape == SchemaValue.Shape.DYNAMIC
                                && hasNumericGuard(siblings)) {
                            lines.add("if (" + jsonShape(currentValue, expression)
                                    + " != org.sjf4j.JsonType.NUMBER) " + fail(onFailure, type.diagnostic));
                            number = locals.newName("number");
                            lines.add("Number " + number + " = " + scalarRead(currentValue, "toNumber", expression) + ";");
                            lines.add("if (!org.sjf4j.util.Numbers.isSemanticInteger(" + number + ")) "
                                    + fail(onFailure, type.diagnostic));
                        } else {
                            emitValue(lines, child, currentValue, expression, planName, strictFormat, depth, onFailure);
                        }
                        provenShape = single == null ? null : "integer".equals(single)
                                ? "NUMBER" : single.toUpperCase(Locale.ROOT);
                    } else if (child.kind == SchemaCheck.Kind.SHAPE_GUARD
                            && ((SchemaCheck.ShapeGuard) child).jsonType.equals(provenShape)) {
                        emitShapeGuard(lines, (SchemaCheck.ShapeGuard) child, currentValue, expression,
                                planName, strictFormat, depth, onFailure, true, number);
                    } else {
                        emitValue(lines, child, currentValue, expression, planName, strictFormat, depth, onFailure);
                    }
                    if (child.rejectsNull()) currentValue = currentValue.nonNull();
                }
                return;
            }
            default:
                throw new IllegalStateException("unsupported compiled value kind: " + check.kind);
        }
    }

    private static String presenceTest(List<String> names, String expression, boolean all,
                                       org.sjf4j.schema.SchemaNullability.Projection projection) {
        List<String> terms = new ArrayList<>();
        for (String name : new java.util.LinkedHashSet<>(names))
            terms.add((projection != null && projection.test(name)
                    ? "org.sjf4j.schema.SchemaNullability.containsProjectedProperty("
                    : "org.sjf4j.node.NodeWalker.containsInObject(")
                    + expression + ", " + literal(name) + ")");
        return terms.isEmpty() ? Boolean.toString(all)
                : "(" + String.join(all ? " && " : " || ", terms) + ")";
    }

    private static boolean hasNumericGuard(List<SchemaCheck> checks) {
        for (SchemaCheck check : checks) {
            if (check.kind == SchemaCheck.Kind.SHAPE_GUARD
                    && ((SchemaCheck.ShapeGuard) check).child.kind == SchemaCheck.Kind.NUMBER) return true;
        }
        return false;
    }

    private void emitShapeGuard(List<String> lines, SchemaCheck.ShapeGuard guard, SchemaValue value,
                                String expression, String planName, String strictFormat, int depth,
                                String onFailure, boolean provenShape, String number) {
        if (value.shape == SchemaValue.Shape.ATOMIC) return;
        // A known Java projection is only an emission fast path; it
        // never determines whether a schema keyword can compile.
        boolean knownShape = ("OBJECT".equals(guard.jsonType) && value.shape == SchemaValue.Shape.OBJECT)
                || ("STRING".equals(guard.jsonType) && value.shape == SchemaValue.Shape.STRING)
                || ("NUMBER".equals(guard.jsonType) && value.shape == SchemaValue.Shape.NUMBER)
                || ("ARRAY".equals(guard.jsonType) && value.isArrayLike());
        // Even when this Java value cannot have the required shape,
        // the schema was fully analyzed before we fold away emission.
        // Avoid unreachable primitive code such as value.getClass().
        if (!knownShape && value.type != null && value.type.getKind().isPrimitive()) return;
        String condition = provenShape ? "true" : knownShape
                ? (value.nullable ? expression + " != null" : "true")
                : jsonShape(value, expression) + " == org.sjf4j.JsonType." + guard.jsonType;
        List<String> guarded = new ArrayList<String>();
        // A successful shape guard proves non-null even for dynamic
        // values. Object and array checks can also reuse this exact
        // applicability test; scalar raw-shape checks remain separate.
        SchemaValue subject = guard.value.nonNull();
        if (guard.child.kind == SchemaCheck.Kind.OBJECT) {
            guarded.addAll(emit((SchemaCheck.ObjectCheck) guard.child, expression, subject,
                    strictFormat, planName + "__", onFailure));
        } else if (guard.child.kind == SchemaCheck.Kind.ARRAY) {
            emitArray(guarded, (SchemaCheck.ArrayCheck) guard.child, subject,
                    expression, planName + "_", strictFormat, depth, onFailure, true);
        } else if (number != null && guard.child.kind == SchemaCheck.Kind.NUMBER) {
            emitNumber(guarded, (SchemaCheck.NumberCheck) guard.child, subject, expression,
                    planName + "_", depth, onFailure, number);
        } else {
            emitValue(guarded, guard.child, subject, expression,
                    planName + "_", strictFormat, depth, onFailure);
        }
        if (guarded.isEmpty()) return;
        if ("true".equals(condition)) {
            lines.addAll(guarded);
        } else {
            lines.add("if (" + condition + ") {");
            for (String statement : guarded) lines.add("    " + statement);
            lines.add("}");
        }
    }

    /**
     * Find a necessary string literal constraint on an object property.
     * Only follow conjunctions and bound references, never alternatives.
     */
    private static void discriminatorProperties(SchemaCheck check, Map<String, String> result,
                                                int depth, boolean staticPojo) {
        if (depth > 32) return;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            if (!ref.recursive && ref.target != null) discriminatorProperties(ref.target, result, depth + 1, staticPojo);
        } else if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks)
                discriminatorProperties(child, result, depth + 1, staticPojo);
        } else if (check.kind == SchemaCheck.Kind.SHAPE_GUARD) {
            SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
            if ("OBJECT".equals(guard.jsonType)) discriminatorProperties(guard.child, result, depth + 1, staticPojo);
        } else if (check.kind == SchemaCheck.Kind.OBJECT) {
            SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
            // A final JOJO may also expose a proven direct String member.
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (!discriminatorProperty(property, staticPojo)) continue;
                String literal = discriminatorLiteral(property.check, 0);
                if (literal != null) result.put(property.name, literal);
            }
        }
    }

    private static boolean discriminatorProperty(SchemaCheck.PropertyCheck property, boolean staticPojo) {
        if (property.value.externalAdapter != null) return false;
        if (!staticPojo) return property.staticAccess == null;
        return property.staticAccess != null && property.value.type != null
                && "java.lang.String".equals(property.value.type.toString());
    }

    private static String discriminatorRead(SchemaCheck check, String key, String expression, int depth) {
        if (depth > 32) return null;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            if (!ref.recursive && ref.target != null)
                return discriminatorRead(ref.target, key, expression, depth + 1);
        } else if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) {
                String read = discriminatorRead(child, key, expression, depth + 1);
                if (read != null) return read;
            }
        } else if (check.kind == SchemaCheck.Kind.SHAPE_GUARD) {
            SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
            if ("OBJECT".equals(guard.jsonType))
                return discriminatorRead(guard.child, key, expression, depth + 1);
        } else if (check.kind == SchemaCheck.Kind.OBJECT) {
            SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (property.name.equals(key) && discriminatorProperty(property, true)
                        && discriminatorLiteral(property.check, 0) != null)
                    return NodeReadEmitter.property(property.staticAccess, expression);
            }
        }
        return null;
    }

    private static String discriminatorLiteral(SchemaCheck check, int depth) {
        if (depth > 32) return null;
        if (check.kind == SchemaCheck.Kind.LITERAL) {
            List<Object> values = ((SchemaCheck.LiteralCheck) check).values;
            if (values.size() == 1 && values.get(0) instanceof String) return (String) values.get(0);
        } else if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) {
                String literal = discriminatorLiteral(child, depth + 1);
                if (literal != null) return literal;
            }
        } else if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            if (!ref.recursive && ref.target != null) return discriminatorLiteral(ref.target, depth + 1);
        }
        return null;
    }

    /** A plain String selected by the switch proves only these assertions. */
    private static boolean provenDiscriminator(SchemaCheck check, String tag) {
        if (check.kind == SchemaCheck.Kind.LITERAL) {
            List<Object> values = ((SchemaCheck.LiteralCheck) check).values;
            return values.contains(tag);
        }
        if (check.kind == SchemaCheck.Kind.TYPE)
            return ((SchemaCheck.TypeCheck) check).types.contains("string");
        if (check.kind == SchemaCheck.Kind.ALL) {
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks)
                if (!provenDiscriminator(child, tag)) return false;
            return true;
        }
        return check.kind == SchemaCheck.Kind.PASS;
    }

    /**
     * Specialize only the selected branch, without mutating shared reference
     * targets or removing coverage, required, or other property assertions.
     */
    private static SchemaCheck selectedDiscriminatorBranch(SchemaCheck check, String key,
                                                            String tag, int depth, boolean staticPojo) {
        if (depth > 32) return check;
        if (check.kind == SchemaCheck.Kind.REFERENCE) {
            SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
            if (!ref.recursive && ref.target != null) {
                SchemaCheck selected = selectedDiscriminatorBranch(ref.target, key, tag, depth + 1, staticPojo);
                if (selected != ref.target) return selected;
            }
        } else if (check.kind == SchemaCheck.Kind.ALL) {
            List<SchemaCheck> children = new ArrayList<>();
            boolean changed = false;
            for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) {
                SchemaCheck selected = selectedDiscriminatorBranch(child, key, tag, depth + 1, staticPojo);
                children.add(selected);
                changed |= selected != child;
            }
            if (changed) return new SchemaCheck.AllCheck(children);
        } else if (check.kind == SchemaCheck.Kind.SHAPE_GUARD) {
            SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
            if ("OBJECT".equals(guard.jsonType)) {
                SchemaCheck selected = selectedDiscriminatorBranch(guard.child, key, tag, depth + 1, staticPojo);
                if (selected != guard.child)
                    return new SchemaCheck.ShapeGuard(guard.jsonType, guard.value, selected);
            }
        } else if (check.kind == SchemaCheck.Kind.OBJECT) {
            SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
            List<SchemaCheck.PropertyCheck> properties = new ArrayList<>();
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (!property.name.equals(key) || !discriminatorProperty(property, staticPojo)
                        || !provenDiscriminator(property.check, tag)) properties.add(property);
            }
            if (properties.size() != object.properties.size()) {
                SchemaCheck.ObjectCheck copy = new SchemaCheck.ObjectCheck(object.dynamic, object.jsonObject, object.typeRequired,
                        object.additionalPropertiesFalse, object.additionalPropertiesCheck,
                        object.patternProperties, object.propertyNamesCheck, object.dependentSchemas,
                        object.elementValue, object.minProperties, object.maxProperties,
                        object.staticPropertyCount, object.allowedNames, object.required,
                        object.dependentRequired, properties, object.typeDiagnostic,
                        object.minPropertiesDiagnostic, object.maxPropertiesDiagnostic,
                        object.requiredDiagnostic, object.additionalPropertiesDiagnostic,
                        object.propertyNamesDiagnostic);
                copy.nullablePresence.putAll(object.nullablePresence);
                copy.dynamicProjection = object.dynamicProjection;
                copy.dynamicOnlyAdditional = object.dynamicOnlyAdditional;
                copy.pureBooleanPredicates = object.pureBooleanPredicates;
                copy.directDynamicMembers = object.directDynamicMembers;
                copy.typedMap = object.typedMap;
                copy.dependentValue = object.dependentValue;
                copy.declaredNames.addAll(object.declaredNames);
                return copy;
            }
        }
        return check;
    }

    /** Dispatch only plain string members; all other representations keep the original semantics. */
    private boolean emitDiscriminator(List<String> lines, List<SchemaCheck> branches,
                                      SchemaCheck.Diagnostic diagnostic, SchemaValue value,
                                      String expression, String strictFormat, String onFailure,
                                      boolean oneOf) {
        if (branches.size() < 3 || value.externalAdapter != null
                || (value.shape != SchemaValue.Shape.DYNAMIC && value.shape != SchemaValue.Shape.OBJECT
                    && value.shape != SchemaValue.Shape.OTHER)) return false;
        String subjectType = value.type == null ? "java.lang.Object" : value.type.toString();
        boolean declaredMap = subjectType.equals("java.util.Map") || subjectType.startsWith("java.util.Map<");
        boolean staticPojo = !declaredMap && !subjectType.equals("java.lang.Object");
        if (staticPojo && value.shape != SchemaValue.Shape.OBJECT) return false;
        List<Map<String, String>> candidates = new ArrayList<>();
        List<SchemaCheck> active = new ArrayList<>();
        for (SchemaCheck branch : branches) {
            if (branch.kind == SchemaCheck.Kind.REJECT) continue;
            Map<String, String> properties = new LinkedHashMap<>();
            discriminatorProperties(branch, properties, 0, staticPojo);
            if (properties.isEmpty()) return false;
            candidates.add(properties);
            active.add(branch);
        }
        if (active.size() < 3) return false;
        String key = null;
        List<String> tags = new ArrayList<>();
        for (String candidate : candidates.get(0).keySet()) {
            tags.clear();
            for (Map<String, String> properties : candidates) {
                String tag = properties.get(candidate);
                if (tag == null || tags.contains(tag)) break;
                tags.add(tag);
            }
            if (tags.size() == active.size()) {
                key = candidate;
                break;
            }
        }
        if (key == null) return false;
        String staticRead = null;
        if (staticPojo) {
            for (SchemaCheck branch : active) {
                String read = discriminatorRead(branch, key, expression, 0);
                if (read == null || (staticRead != null && !staticRead.equals(read))) return false;
                staticRead = read;
            }
        }
        // Keep complete predicates for the generic path; specialize only the switch cases.
        List<String> predicates = new ArrayList<>();
        for (SchemaCheck branch : active) predicates.add(branchPredicate(branch, value, expression, strictFormat));
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < active.size(); i++) {
            SchemaCheck branch = selectedDiscriminatorBranch(active.get(i), key, tags.get(i), 0, staticPojo);
            selected.add(branch == active.get(i) ? predicates.get(i)
                    : branchPredicate(branch, value, expression, strictFormat));
        }
        String tag = locals.newName("discriminator");
        String raw = locals.newName("discriminatorValue");
        String dispatched = locals.newName("dispatched");
        lines.add("boolean " + dispatched + " = false;");
        // Plain Map members need neither shape classification nor an Access
        // probe. Other representations retain the original branch predicates.
        String kind = rawKinds.get(expression);
        String mapGuard = kind == null ? "" : kind + " == org.sjf4j.NodeKind.OBJECT_MAP && ";
        lines.add("if (" + (staticPojo ? expression + " != null" : mapGuard + expression
                + (declaredMap ? " != null" : " instanceof java.util.Map")) + ") {");
        String map = declaredMap ? expression : "((java.util.Map<?, ?>) " + expression + ")";
        lines.add("    Object " + raw + " = " + (staticPojo ? staticRead : map + ".get(" + literal(key) + ")") + ";");
        lines.add("    if (" + raw + " instanceof String) {");
        lines.add("        String " + tag + " = (String) " + raw + ";");
        lines.add("        " + dispatched + " = true;");
        lines.add("        switch (" + tag + ") {");
        // Distinct tags are mutually exclusive here. Group only identical
        // selected predicates; the generic path below retains every branch.
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (int i = 0; i < tags.size(); i++)
            groups.computeIfAbsent(selected.get(i), ignored -> new ArrayList<>()).add(tags.get(i));
        for (Map.Entry<String, List<String>> group : groups.entrySet()) {
            for (String member : group.getValue()) lines.add("        case " + literal(member) + ":");
            if (!"true".equals(group.getKey()))
                lines.add("            if (!(" + group.getKey() + ")) " + fail(onFailure, diagnostic));
            lines.add("            break;");
        }
        lines.add("        default: " + fail(onFailure, diagnostic));
        lines.add("        }");
        lines.add("    }");
        lines.add("}");
        lines.add("if (!" + dispatched + ") {");
        if (oneOf) {
            String matches = locals.newName("matchCount");
            lines.add("    int " + matches + " = 0;");
            for (String predicate : predicates)
                lines.add("    if (" + predicate + " && ++" + matches + " > 1) " + fail(onFailure, diagnostic));
            lines.add("    if (" + matches + " != 1) " + fail(onFailure, diagnostic));
        } else {
            lines.add("    if (!(" + String.join(" || ", predicates) + ")) " + fail(onFailure, diagnostic));
        }
        lines.add("}");
        return true;
    }

    /** Each branch is a normal static predicate; the caller counts successes. */
    private void emitGenericOneOf(List<String> lines, SchemaCheck.GenericOneOfCheck check, SchemaValue value,
                                  String expression, String planName, String strictFormat, String onFailure) {
        if (emitDiscriminator(lines, check.branches, check.diagnostic, value, expression, strictFormat, onFailure, true)) return;
        String matches = locals.newName("matchCount");
        lines.add("int " + matches + " = 0;");
        for (SchemaCheck branch : check.branches) {
            if (branch.kind == SchemaCheck.Kind.REJECT) continue;
            String predicate = branchPredicate(branch, value, expression, strictFormat);
            lines.add("if (" + predicate + " && ++" + matches + " > 1) " + fail(onFailure, check.diagnostic));
        }
        lines.add("if (" + matches + " != 1) " + fail(onFailure, check.diagnostic));
    }

    /** Evaluate the if predicate once; only the selected branch is an assertion. */
    private void emitConditional(List<String> lines, SchemaCheck.ConditionalCheck check, SchemaValue value,
                                 String expression, String strictFormat, String onFailure) {
        String condition = branchPredicate(check.condition, value, expression, strictFormat);
        lines.add("if (" + condition + ") {");
        if (check.thenCheck != null && check.thenCheck.kind != SchemaCheck.Kind.PASS) {
            if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
                List<String> direct = new ArrayList<String>();
                emitValue(direct, check.thenCheck, value, expression,
                        helperPrefix + "_then_" + helperCount++, strictFormat, 0, onFailure);
                for (String line : direct) lines.add("    " + line);
            } else {
                lines.add("    if (!(" + branchPredicate(check.thenCheck, value, expression,
                        strictFormat) + ")) " + onFailure);
            }
        }
        lines.add("} else {");
        if (check.elseCheck != null && check.elseCheck.kind != SchemaCheck.Kind.PASS) {
            if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
                List<String> direct = new ArrayList<String>();
                emitValue(direct, check.elseCheck, value, expression,
                        helperPrefix + "_else_" + helperCount++, strictFormat, 0, onFailure);
                for (String line : direct) lines.add("    " + line);
            } else {
                lines.add("    if (!(" + branchPredicate(check.elseCheck, value, expression,
                        strictFormat) + ")) " + onFailure);
            }
        }
        lines.add("}");
    }

    /** allOf uses AND, anyOf short-circuits on the first success, not inverts. */
    private void emitApplicator(List<String> lines, SchemaCheck.ApplicatorCheck check, SchemaValue value,
                                String expression, String strictFormat, String onFailure) {
        if (check.kind == SchemaCheck.Kind.ALL_OF) {
            SchemaValue currentValue = value;
            for (SchemaCheck branch : check.branches) {
                if (branch.kind == SchemaCheck.Kind.PASS) continue;
                if (branch.kind == SchemaCheck.Kind.REJECT) {
                    // Keep the return non-constant so following generated checks
                    // remain reachable to javac; the JIT folds this fail-fast path.
                    lines.add("if (java.lang.Boolean.TRUE) " + fail(onFailure, check.diagnostic));
                } else if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
                    emitValue(lines, branch, currentValue, expression,
                            helperPrefix + "_all_" + helperCount++, strictFormat, 0, onFailure);
                } else {
                    String predicate = branchPredicate(branch, currentValue, expression, strictFormat);
                    if (!"true".equals(predicate)) lines.add("if (!(" + predicate + ")) " + onFailure);
                }
                if (branch.rejectsNull()) currentValue = currentValue.nonNull();
            }
        } else if (check.kind == SchemaCheck.Kind.NOT) {
            lines.add("if (" + branchPredicate(check.branches.get(0), value,
                    expression, strictFormat) + ") " + fail(onFailure, check.diagnostic));
        } else {
            if (emitDiscriminator(lines, check.branches, check.diagnostic, value, expression, strictFormat, onFailure, false)) return;
            List<String> predicates = new ArrayList<String>();
            for (SchemaCheck branch : check.branches) {
                if (branch.kind == SchemaCheck.Kind.PASS) return;
                if (branch.kind != SchemaCheck.Kind.REJECT) {
                    predicates.add(branchPredicate(branch, value, expression, strictFormat));
                }
            }
            if (predicates.isEmpty()) {
                lines.add(fail(onFailure, check.diagnostic));
            } else {
                lines.add("if (!(" + String.join(" || ", predicates) + ")) " + fail(onFailure, check.diagnostic));
            }
        }
    }

    /** Reusable, statically dispatched boolean predicate for nested applicators. */
    private String branchPredicate(SchemaCheck branch,
                                   SchemaValue value, String expression, String strictFormat) {
        if (branch.kind == SchemaCheck.Kind.PASS) return "true";
        if (branch.kind == SchemaCheck.Kind.REJECT) return "false";
        String rawKind = rawKinds.get(expression);
        boolean shared = sharedPredicateEligible(branch, value);
        Map<SchemaCheck, SharedPredicate> cache = rawKind == null ? sharedPredicates : rawSharedPredicates;
        if (shared) {
            SharedPredicate cached = cache.get(branch);
            if (cached != null) return predicateCall(cached, expression, rawKind, strictFormat);
            // The shared target must not inherit the first caller's null facts.
            value = value.declaredNullability();
        }
        String helper = generated.names().helperMethod("matchesSchema");
        List<String> body = new ArrayList<String>();
        // A nested boolean helper owns an independent method-level namespace.
        NameAllocator parentLocals = locals;
        String parentAccess = access;
        Map<String, String> parentKinds = rawKinds;
        locals = generated.names().helperLocals("value", "strictFormat", "valueKind");
        access = null;
        rawKinds = new LinkedHashMap<String, String>();
        if (rawKind != null) rawKinds.put("value", "valueKind");
        String helperAccess;
        try {
            emitValueInline(body, branch, value, "value", helper, "strictFormat", 0,
                    "return false;");
            helperAccess = access;
        } finally {
            locals = parentLocals;
            access = parentAccess;
            rawKinds = parentKinds;
        }
        if (body.isEmpty()) return "true";
        // A branch that performs dynamic reads borrows its caller's holder.
        // The generated local node and kind snapshots survive nested probes.
        boolean alwaysRejects = "return false;".equals(body.get(body.size() - 1));
        String parameterType = value.type == null ? "Object" : value.type.toString();
        // Boolean helpers can share an exactly identical signature and body.
        // Children are emitted first, so repeated conditional trees converge
        // without inferring equivalence between different schema assertions.
        List<String> bodyKey = new ArrayList<>(body.size() + 3);
        bodyKey.add(parameterType);
        bodyKey.add(rawKind == null ? "" : "valueKind");
        bodyKey.add(helperAccess == null ? "" : helperAccess);
        bodyKey.addAll(body);
        SharedPredicate equivalent = equivalentPredicates.get(bodyKey);
        if (equivalent != null) {
            if (shared) cache.put(branch, equivalent);
            return predicateCall(equivalent, expression, rawKind, strictFormat);
        }
        generated.addHelper(helper, out -> {
            out.beginBlock("private static boolean " + helper + "("
                    + parameterType + " value"
                    + (rawKind == null ? "" : ", org.sjf4j.NodeKind valueKind")
                    + (helperAccess == null ? "" : ", org.sjf4j.node.NodeWalker.Access " + helperAccess)
                    + ", boolean strictFormat)");
            for (String source : body) out.line(source);
            if (!alwaysRejects) out.line("return true;");
            out.endBlock();
        });
        SharedPredicate predicate = new SharedPredicate(helper, helperAccess != null);
        if (shared) cache.put(branch, predicate);
        equivalentPredicates.put(bodyKey, predicate);
        return predicateCall(predicate, expression, rawKind, strictFormat);
    }

    private String predicateCall(SharedPredicate predicate, String expression, String rawKind, String strictFormat) {
        if (predicate.needsAccess && access == null) access = locals.newName("access");
        return predicate.method + "(" + expression
                + (rawKind == null ? "" : ", " + rawKind)
                + (predicate.needsAccess ? ", " + access : "") + ", " + strictFormat + ")";
    }

    /** Native JSON null and Java null have the same schema shape; never pass Java null to an adapter. */
    private String jsonShape(SchemaValue value, String expression) {
        String rawKind = rawKinds.get(expression);
        if (rawKind != null) return rawKind + ".jsonType()";
        if (value.externalAdapter == null) return "org.sjf4j.JsonType.of(" + expression + ")";
        String shape = value.externalAdapter + ".jsonType(" + expression + ")";
        return value.nullable ? "(" + expression + " == null ? org.sjf4j.JsonType.NULL : " + shape + ")" : shape;
    }

    private static String scalarRead(SchemaValue value, String operation, String expression) {
        return (value.externalAdapter == null ? "org.sjf4j.Nodes" : value.externalAdapter)
                + "." + operation + "(" + expression + ")";
    }

    /** Fold Java-known JSON kinds without emitting redundant true/false terms. */
    private void emitType(List<String> lines, SchemaCheck.TypeCheck check,
                          SchemaValue value, String expression, String onFailure) {
        String known = value.shape == SchemaValue.Shape.STRING ? "STRING"
                : value.shape == SchemaValue.Shape.NUMBER ? "NUMBER"
                : value.shape == SchemaValue.Shape.BOOLEAN ? "BOOLEAN"
                : value.shape == SchemaValue.Shape.OBJECT ? "OBJECT"
                : value.isArrayLike() ? "ARRAY"
                : value.shape == SchemaValue.Shape.ATOMIC ? "UNKNOWN" : null;
        List<String> matches = new ArrayList<String>();
        for (String type : check.types) {
            String branch;
            if ("null".equals(type)) {
                branch = value.nullable ? expression + " == null" : "false";
                if (value.shape == SchemaValue.Shape.DYNAMIC || value.shape == SchemaValue.Shape.OTHER) {
                    // The logical type resolver handles Java null as well as
                    // external JSON null values.
                    branch = jsonShape(value, expression) + " == org.sjf4j.JsonType.NULL";
                }
            } else {
                String name = "integer".equals(type) ? "NUMBER" : type.toUpperCase(Locale.ROOT);
                String shape = known == null
                        ? jsonShape(value, expression) + " == org.sjf4j.JsonType." + name
                        : known.equals(name) ? "true" : "false";
                if ("integer".equals(type) && !"false".equals(shape) && !isNativeInteger(value)) {
                    String integral = "org.sjf4j.util.Numbers.isSemanticInteger("
                            + (value.shape == SchemaValue.Shape.NUMBER ? expression
                            : scalarRead(value, "toNumber", expression)) + ")";
                    branch = "true".equals(shape) ? integral : "(" + shape + " && " + integral + ")";
                } else {
                    branch = shape;
                }
                if (value.nullable && !rawKinds.containsKey(expression) && !"false".equals(branch)) {
                    branch = "true".equals(branch) ? expression + " != null"
                            : "(" + expression + " != null && " + branch + ")";
                }
            }
            if ("true".equals(branch)) return;
            if (!"false".equals(branch)) matches.add(branch);
        }
        if (matches.isEmpty()) {
            // A literal throw would make subsequent generated assertions unreachable.
            lines.add("if (java.lang.Boolean.TRUE) " + fail(onFailure, check.diagnostic));
        } else if (matches.size() == 1 && matches.get(0).equals(expression + " != null")) {
            lines.add("if (" + expression + " == null) " + fail(onFailure, check.diagnostic));
        } else {
            lines.add("if (!(" + String.join(" || ", matches) + ")) "
                    + fail(onFailure, check.diagnostic));
        }
    }

    private void emitLiteral(List<String> lines, SchemaCheck.LiteralCheck check,
                             SchemaValue value, String expression, String onFailure) {
        if (check.values.isEmpty()) {
            lines.add(fail(onFailure, check.diagnostic));
            return;
        }
        // Exact java.lang.String values do not need generic JSON equality.
        // Do not specialize dynamic/codec/Optional/other logical string representations.
        if (value.externalAdapter == null && value.shape == SchemaValue.Shape.STRING
                && value.type != null && "java.lang.String".equals(value.type.toString())
                && !rawKinds.containsKey(expression)) {
            java.util.Set<String> strings = new java.util.LinkedHashSet<>();
            boolean allStrings = true;
            for (Object literal : check.values) {
                if (!(literal instanceof String)) {
                    allStrings = false;
                    break;
                }
                strings.add((String) literal);
            }
            if (allStrings) {
                // Keep short sets as direct equality tests; use the JVM's string
                // switch lowering for wider sets. Long literals need runtime
                // construction and cannot be Java case constants.
                boolean canSwitch = strings.size() >= 8 && strings.size() <= 128;
                if (canSwitch) for (String s : strings) {
                    if (s.length() > STRING_LITERAL_CHUNK) {
                        canSwitch = false;
                        break;
                    }
                }
                if (canSwitch) {
                    lines.add("if (" + expression + " == null) " + fail(onFailure, check.diagnostic));
                    lines.add("switch (" + expression + ") {");
                    for (String s : strings) lines.add("case " + literal(s) + ":");
                    lines.add("    break;");
                    lines.add("default: " + fail(onFailure, check.diagnostic));
                    lines.add("}");
                } else {
                    List<String> matches = new ArrayList<>();
                    for (String s : strings)
                        matches.add(literal(s) + ".equals(" + expression + ")");
                    lines.add("if (!(" + String.join(" || ", matches) + ")) "
                            + fail(onFailure, check.diagnostic));
                }
                return;
            }
        }
        if (value.externalAdapter != null) {
            // Only scalar literals reach this emitter for local adapters. Extract
            // the actual scalar once; do not call a conversion for another shape.
            String raw = locals.newName("scalar");
            lines.add("Object " + raw + ";");
            lines.add("switch (" + jsonShape(value, expression) + ") {");
            boolean nil = false, string = false, number = false, bool = false;
            for (Object literal : check.values) {
                if (literal == null) nil = true;
                else if (literal instanceof String) string = true;
                else if (literal instanceof Number) number = true;
                else if (literal instanceof Boolean) bool = true;
            }
            if (nil) lines.add("case NULL: " + raw + " = null; break;");
            if (string) lines.add("case STRING: " + raw + " = " + scalarRead(value, "toString", expression) + "; break;");
            if (number) lines.add("case NUMBER: " + raw + " = " + scalarRead(value, "toNumber", expression) + "; break;");
            if (bool) lines.add("case BOOLEAN: " + raw + " = " + scalarRead(value, "toBoolean", expression) + "; break;");
            lines.add("default: " + fail(onFailure, check.diagnostic));
            lines.add("}");
            expression = raw;
        }
        StringBuilder disjunction = new StringBuilder();
        for (Object literal : check.values) {
            if (disjunction.length() > 0) disjunction.append(" || ");
            String expected;
            if (literal == null) expected = "null";
            else if (literal instanceof String) expected = javaLiteral((String) literal);
            else if (literal instanceof Boolean) expected = ((Boolean) literal) ? "Boolean.TRUE" : "Boolean.FALSE";
            else if (literal instanceof Number) expected = decimalConstantRef((Number) literal);
            else {
                // Decode each immutable schema literal once per generated validator.
                // JSON equality remains Nodes.equals (not Java Map/List equals).
                String field = generated.names().field("JSON_LITERAL");
                String json = SchemaSupport.writeJsonValue(literal);
                generated.addField(out -> out.line("private static final Object " + field
                        + " = org.sjf4j.schema.SchemaSupport.readJsonValue("
                        + javaLiteral(json) + ");"));
                expected = field;
            }
            disjunction.append("org.sjf4j.Nodes.equals(").append(expected).append(", ")
                    .append(expression).append(")");
        }
        // Keep the existing dynamic-member literal semantics: a Map/List
        // codec is not equal to a schema JSON literal, even when its encoding
        // happens to be a matching structural value. Static codec and Runtime
        // literal comparison are intentionally unchanged in this migration.
        String rawKind = rawKinds.get(expression);
        String atomic = rawKind == null ? "" : rawKind + " == org.sjf4j.NodeKind.VALUE_CODEC_MAP || "
                + rawKind + " == org.sjf4j.NodeKind.VALUE_CODEC_LIST || ";
        lines.add("if (" + atomic + "!(" + disjunction + ")) " + fail(onFailure, check.diagnostic));
    }

    private void emitOneOf(List<String> lines, SchemaCheck.OneOfCheck check, SchemaValue value, String expression, String name,
                           String strictFormat, int depth, String onFailure) {
        // A mapping is only a hint. When the schema proves the discriminator
        // branches mutually exclusive, check the actual JSON-visible property
        // before executing just the matching branch; otherwise count every
        // potentially matching oneOf branch for this concrete Java type.
        // Null must participate in the generic oneOf branch count: an explicit
        // null branch can match, and multiple matching branches must still fail.
        int n = 0;
        for (SchemaCheck.OneOfCheck.Subtype subtype : check.subtypes) {
            String simpleType = subtype.type.substring(subtype.type.lastIndexOf('.') + 1);
            String typed = locals.newName(Character.toLowerCase(simpleType.charAt(0)) + simpleType.substring(1));
            lines.add((n == 0 ? "if" : "else if") + " ("
                    + (value.nullable ? expression + " != null && " : "")
                    + expression + ".getClass() == " + subtype.type + ".class) {");
            lines.add("    " + subtype.type + " " + typed
                    + " = (" + subtype.type + ") " + expression + ";");
            if (subtype.guardedBranch >= 0) {
                String accessor = NodeReadEmitter.property(subtype.discriminatorAccess, typed);
                lines.add("    if (" + literal(subtype.discriminatorValue)
                        + ".equals(" + accessor + ")) {");
                SchemaCheck branch = subtype.check.branches.get(subtype.guardedBranch);
                String matches = branchPredicate(branch, subtype.value.nonNull(), typed, strictFormat);
                lines.add("        if (!(" + matches + ")) " + fail(onFailure, check.diagnostic));
                lines.add("    } else {");
            }
            if (subtype.guardedBranch >= 0 && DIAGNOSTIC_FAILURE.equals(onFailure)) {
                // The discriminator matched path remains direct. Only its
                // exceptional mismatch path uses a boolean helper, keeping
                // repeated oneOf counters out of the diagnostic method.
                String matches = branchPredicate(subtype.check, subtype.value.nonNull(), typed, strictFormat);
                lines.add("        if (!" + matches + ") " + fail(onFailure, check.diagnostic));
            } else {
                List<String> candidateLines = new ArrayList<String>();
                emitGenericOneOf(candidateLines, subtype.check, subtype.value.nonNull(), typed,
                        name + "_subtype", strictFormat, onFailure);
                for (String source : candidateLines) {
                    lines.add((subtype.guardedBranch >= 0 ? "        " : "    ") + source);
                }
            }
            if (subtype.guardedBranch >= 0) lines.add("    }");
            lines.add("}");
            n++;
        }
        lines.add("else {");
        if (check.generic == null) throw new IllegalStateException("Incomplete oneOf reached direct emission");
        if (DIAGNOSTIC_FAILURE.equals(onFailure)) {
            String matches = branchPredicate(check.generic, value, expression, strictFormat);
            lines.add("    if (!" + matches + ") " + fail(onFailure, check.diagnostic));
        } else {
            List<String> genericLines = new ArrayList<String>();
            emitGenericOneOf(genericLines, check.generic, value, expression,
                    name + "_generic", strictFormat, onFailure);
            for (String source : genericLines) lines.add("    " + source);
        }
        lines.add("}");
    }

    private void emitString(List<String> lines, SchemaCheck.StringCheck check,
                            SchemaValue value, String expression, String planName, int depth,
                            String strictFormat, String onFailure) {
        String text = expression;
        String temp;
        boolean uuidFormat = value.uuidType && "uuid".equals(check.format);
        boolean uriFormat = value.uriType
                && ("uri".equals(check.format) || "uri-reference".equals(check.format));
        boolean stringRequired = (check.minLength != null && check.minLength > 0)
                || check.maxLength != null
                || check.choices != null || check.pattern != null
                || (check.format != null && !uuidFormat && !uriFormat);
        if (value.externalAdapter != null) {
            // External scalar checks are emitted under the corresponding ShapeGuard.
            if (stringRequired) {
                text = locals.newName("text");
                lines.add("String " + text + " = " + scalarRead(value, "toString", expression) + ";");
            }
        } else if (value.shape == SchemaValue.Shape.STRING) {
            if (value.nullable) lines.add("if (" + expression + " == null) " + fail(onFailure, check.typeDiagnostic));
            if (!"java.lang.String".equals(value.type.toString())
                    && stringRequired) {
                temp = locals.newName("text");
                lines.add("String " + temp + " = "
                        + (value.enumType ? expression + ".name()" : "String.valueOf(" + expression + ")") + ";");
                text = temp;
            }
        } else {
            // The enclosing ShapeGuard has established the logical JSON shape.
            // A Java-class check would reject transparent Optional values.
            temp = locals.newName("text");
            lines.add("String " + temp + " = org.sjf4j.Nodes.toString(" + expression + ");");
            text = temp;
        }
        if ((check.minLength != null && check.minLength > 0)
                || check.maxLength != null) {
            String length = locals.newName("length");
            lines.add("int " + length + " = " + text
                    + ".codePointCount(0, " + text + ".length());");
            if (check.minLength != null && check.minLength > 0) lines.add("if (" + length + " < " + check.minLength + ") " + fail(onFailure, check.minLengthDiagnostic));
            if (check.maxLength != null) lines.add("if (" + length + " > " + check.maxLength + ") " + fail(onFailure, check.maxLengthDiagnostic));
        }
        if (check.pattern != null) {
            String holder = generated.names().field("PATTERN");
            generated.addMemberGroup(out -> out.line("private static final org.sjf4j.regex.Regex "
                    + holder + " = org.sjf4j.schema.SchemaUtil.compileRegex("
                    + literal(check.pattern) + ", \"pattern\", null, null, " + engine + ");"));
            lines.add("if (!" + holder + ".find(" + text + ")) " + fail(onFailure, check.patternDiagnostic));
        }
        if (check.format != null && !"false".equals(strictFormat)) {
            if (uuidFormat) {
                // UUID's standard Java representation always satisfies the uuid format.
            } else if (uriFormat) {
                lines.add("if (" + strictFormat
                        + " && !org.sjf4j.schema.FormatValidator.validateUri(" + expression
                        + ", " + "uri".equals(check.format) + ")) "
                        + fail(onFailure, check.formatDiagnostic));
            } else {
                String holder = formatConstants.computeIfAbsent(check.format, this::emitFormatConstant);
                lines.add("if (" + strictFormat + " && !" + holder + ".validate(" + text + ")) "
                        + fail(onFailure, check.formatDiagnostic));
            }
        }
        if (check.choices != null) {
            StringBuilder condition = new StringBuilder();
            for (String choice : check.choices) {
                if (condition.length() != 0) condition.append(" && ");
                condition.append("!").append(text).append(".equals(")
                        .append(literal(choice)).append(")");
            }
            if (condition.length() == 0) lines.add(fail(onFailure, check.enumDiagnostic));
            else lines.add("if (" + condition + ") " + fail(onFailure, check.enumDiagnostic));
        }
    }

    private String emitFormatConstant(String format) {
        boolean regex = "regex".equals(format);
        String hint = regex ? "REGEX_FORMAT" : "FORMAT";
        String field = generated.names().field(hint);
        while (methodLocals.isUsed(field) || locals.isUsed(field)) field = generated.names().field(hint);
        methodLocals.reserve(field);
        locals.reserve(field);
        String holder = field;
        String arguments = literal(format) + (regex ? ", " + engine : "");
        generated.addMemberGroup(out -> out.line("private static final org.sjf4j.schema.FormatValidator "
                + holder + " = org.sjf4j.schema.FormatValidator.of(" + arguments + ");"));
        return holder;
    }

    private void emitNumber(List<String> lines, SchemaCheck.NumberCheck check,
                            SchemaValue value, String expression, String planName, int depth, String onFailure) {
        emitNumber(lines, check, value, expression, planName, depth, onFailure, null);
    }

    private void emitNumber(List<String> lines, SchemaCheck.NumberCheck check,
                            SchemaValue value, String expression, String planName, int depth, String onFailure,
                            String provenNumber) {
        String number = provenNumber == null ? expression : provenNumber;
        if (provenNumber != null) {
            // The sibling integer assertion already read and checked this number.
        } else if (value.externalAdapter != null) {
            number = locals.newName("number");
            lines.add("Number " + number + " = " + scalarRead(value, "toNumber", expression) + ";");
        } else if (value.shape == SchemaValue.Shape.NUMBER) {
            if (value.nullable) lines.add("if (" + expression + " == null) " + fail(onFailure, check.typeDiagnostic));
        } else {
            // The enclosing ShapeGuard has established the logical JSON shape.
            // A Java-class check would reject transparent Optional values.
            number = locals.newName("number");
            lines.add("Number " + number + " = org.sjf4j.Nodes.toNumber(" + expression + ");");
        }
        boolean nativeInteger = isNativeInteger(value);
        if (check.integer && !nativeInteger) {
            lines.add("if (!org.sjf4j.util.Numbers.isSemanticInteger(" + number + ")) " + fail(onFailure, check.typeDiagnostic));
        }
        for (SchemaCheck.NumericBound bound : check.bounds) {
            String operator = bound.keyword.equals("minimum") ? " <"
                    : bound.keyword.equals("maximum") ? " >"
                    : bound.keyword.equals("exclusiveMinimum") ? " <=" : " >=";
            Long exactLimit = exactLong(bound.limit);
            if (nativeInteger && exactLimit != null) {
                // int/long/byte/short and their wrappers compare without boxing.
                lines.add("if (" + number + operator + " " + exactLimit + "L) " + fail(onFailure, bound.diagnostic));
            } else {
                String comparison = "org.sjf4j.util.Numbers.compare(" + number + ", "
                        + (exactLimit == null ? decimalConstantRef(bound.limit) : longConstantRef(exactLimit)) + ")";
                lines.add("if (" + comparison + operator + " 0) " + fail(onFailure, bound.diagnostic));
            }
        }
        if (check.multipleOf != null) {
            Long exactDivisor = exactLong(check.multipleOf);
            if (nativeInteger && exactDivisor != null && exactDivisor > 0L) {
                if (exactDivisor > 1L) {
                    lines.add("if (" + number + " % " + exactDivisor + "L != 0) " + fail(onFailure, check.multipleOfDiagnostic));
                }
            } else {
                long divisorLong = exactDivisor != null && exactDivisor > 0L ? exactDivisor : 0L;
                lines.add("if (!org.sjf4j.util.Numbers.isMultipleOf(" + number
                        + ", " + decimalConstantRef(check.multipleOf)
                        + ", " + divisorLong + "L)) " + fail(onFailure, check.multipleOfDiagnostic));
            }
        }
    }

    /** Only Java integral primitives and wrappers are safe for direct long arithmetic. */
    private static boolean isNativeInteger(SchemaValue value) {
        if (value.shape != SchemaValue.Shape.NUMBER || value.type == null) return false;
        switch (value.type.toString()) {
            case "byte": case "short": case "int": case "long":
            case "java.lang.Byte": case "java.lang.Short":
            case "java.lang.Integer": case "java.lang.Long":
                return true;
            default:
                return false;
        }
    }

    /** Return null when a fractional or out-of-range constant needs decimal arithmetic. */
    private static Long exactLong(Number number) {
        try {
            return Numbers.normalizeDecimal(number).longValueExact();
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    /** Preserve integral comparison without boxing a large bound per invocation. */
    private String longConstantRef(long number) {
        if (number >= -128 && number <= 127) return number + "L";
        String key = "long:" + number;
        String cached = decimalConstants.get(key);
        if (cached != null) return cached;
        String field = generated.names().field("INTEGER_BOUND");
        decimalConstants.put(key, field);
        generated.addMemberGroup(out -> out.line("private static final java.lang.Long "
                + field + " = " + number + "L;"));
        return field;
    }

    /** Reuse decimal constants across checks in one generated validator method. */
    String decimalConstantRef(Number number) {
        String expression = decimalConstant(number);
        if (expression.equals("java.math.BigDecimal.ZERO")
                || expression.equals("java.math.BigDecimal.ONE")) return expression;
        String key = number.toString();
        String cached = decimalConstants.get(key);
        if (cached != null) return cached;
        String field = generated.names().field("DECIMAL");
        decimalConstants.put(key, field);
        generated.addMemberGroup(out -> out.line("private static final java.math.BigDecimal "
                + field + " = " + expression + ";"));
        return field;
    }

    String stringLiteralRef(String value) {
        String expression = javaLiteral(value);
        if (value.length() <= STRING_LITERAL_CHUNK) return expression;
        String field = generated.names().field("STRING_LITERAL");
        generated.addMemberGroup(out -> out.line("private static final String " + field + " = " + expression + ";"));
        return field;
    }

    private void emitArray(List<String> lines, SchemaCheck.ArrayCheck check, SchemaValue value, String expression,
                           String planName, String strictFormat, int depth,
                           String onFailure, boolean shapeGuarded) {
        boolean knownCollection = value.shape == SchemaValue.Shape.COLLECTION;
        boolean knownArray = value.shape == SchemaValue.Shape.ARRAY;
        String subject = expression;
        if (value.shape == SchemaValue.Shape.DYNAMIC && !shapeGuarded) {
            lines.add("if (" + jsonShape(value, subject)
                    + " != org.sjf4j.JsonType.ARRAY) " + fail(onFailure, check.typeDiagnostic));
        } else if (value.nullable) {
            lines.add("if (" + subject + " == null) " + fail(onFailure, check.typeDiagnostic));
        }
        String size = knownCollection ? subject + ".size()"
                : knownArray ? subject + ".length"
                : (value.externalAdapter == null ? "org.sjf4j.Nodes" : value.externalAdapter)
                        + ".sizeInArray(" + subject + ")";
        boolean hasMinItems = check.minItems != null && check.minItems > 0;
        boolean hasSize = hasMinItems || check.maxItems != null;
        // Read cardinality once, after the array/null guard, and share it with
        // subsequent size-based checks. A vacuous minimum alone needs no read.
        if (hasSize) {
            String sizeVar = locals.newName("size");
            lines.add("int " + sizeVar + " = " + size + ";");
            size = sizeVar;
        }
        if (hasMinItems) lines.add("if (" + size + " < " + check.minItems + ") " + fail(onFailure, check.minItemsDiagnostic));
        if (check.maxItems != null) lines.add("if (" + size + " > " + check.maxItems + ") " + fail(onFailure, check.maxItemsDiagnostic));
        if (check.uniqueItems) {
            lines.add("if (" + duplicateArrayPredicate(value, subject)
                    + ") " + fail(onFailure, check.uniqueItemsDiagnostic));
        }
        // contains probes each item independently and counts matches. Failed
        // child probes are not assertion errors: only the aggregate contains /
        // minContains / maxContains constraint can fail at the array location.
        // This loop is independent of positional items/prefixItems evaluation.
        if (check.contains != null && (check.minContains > 0 || check.maxContains != null)) {
            String matches;
            if (check.contains.kind == SchemaCheck.Kind.PASS) {
                matches = size;
                if (!hasSize && check.minContains > 0 && check.maxContains != null) {
                    matches = locals.newName("matches");
                    lines.add("int " + matches + " = " + size + ";");
                }
            } else if (check.contains.kind == SchemaCheck.Kind.REJECT) {
                matches = "0";
            } else {
                String candidate = locals.newName("candidate");
                String test = branchPredicate(check.contains, check.itemValue,
                        candidate, strictFormat);
                if ("true".equals(test)) {
                    matches = size;
                    if (!hasSize && check.minContains > 0 && check.maxContains != null) {
                        matches = locals.newName("matches");
                        lines.add("int " + matches + " = " + size + ";");
                    }
                } else {
                    matches = locals.newName("matches");
                    lines.add("int " + matches + " = 0;");
                    // A direct predicate does not export evaluated locations. With no
                    // upper bound, the minimum proves success; with an upper bound,
                    // exceeding it proves failure. Contradictory bounds still report
                    // the minimum first, so stop only after it has been satisfied.
                    String stop = check.maxContains == null || check.maxContains < check.minContains
                            ? " >= " + check.minContains : " > " + check.maxContains;
                    String match = "    if (" + test + " && ++" + matches + stop + ") break;";
                    TypeMirror candidateType = value.itemType();
                    if (knownCollection || knownArray) {
                        String javaType = candidateType == null
                                || candidateType.getKind() == TypeKind.WILDCARD
                                ? "Object" : candidateType.toString();
                        lines.add("for (" + javaType + " " + candidate + " : " + subject + ") {");
                        lines.add(match);
                        lines.add("}");
                    } else {
                        String iterator = locals.newName("containsIterator");
                        String javaType = value.externalAdapter == null ? "Object" : value.childType.toString();
                        lines.add("java.util.Iterator<" + javaType + "> " + iterator
                                + " = " + (value.externalAdapter == null ? "org.sjf4j.Nodes" : value.externalAdapter)
                                + ".iteratorInArray(" + subject + ");");
                        lines.add("while (" + iterator + ".hasNext()) {");
                        lines.add("    " + javaType + " " + candidate + " = " + iterator + ".next();");
                        lines.add(match);
                        lines.add("}");
                    }
                }
            }
            if (check.minContains > 0) {
                String condition = "0".equals(matches) ? "java.lang.Boolean.TRUE"
                        : matches + " < " + check.minContains;
                lines.add("if (" + condition + ") " + fail(onFailure, check.minContainsDiagnostic));
            }
            if (check.maxContains != null && !"0".equals(matches)) {
                // After passing the minimum, an inconsistent upper bound is
                // guaranteed to fail. Keep the original diagnostic precedence.
                String condition = check.minContains > check.maxContains
                        ? "java.lang.Boolean.TRUE" : matches + " > " + check.maxContains;
                lines.add("if (" + condition + ") " + fail(onFailure, check.maxContainsDiagnostic));
            }
        }
        // Build child checks before choosing traversal. Empty checks do not
        // read an element, but still occupy a prefix position for the suffix.
        String indexVar = locals.newName("index");
        String itemVar = locals.newName("item");
        InstancePath parentPath = instancePath;
        boolean diagnostic = DIAGNOSTIC_FAILURE.equals(onFailure);
        List<List<String>> prefixes = new ArrayList<List<String>>();
        int lastActive = -1;
        boolean onlyRejects = true;
        int firstRejectedIndex = -1;
        SchemaCheck firstRejected = null;
        int prefixCount = check.prefixItems.size();
        for (int i = 0; i < prefixCount; i++) {
            SchemaCheck prefix = check.prefixItems.get(i);
            List<String> child = new ArrayList<String>();
            if (diagnostic) instancePath = indexPath(Integer.toString(i));
            emitNestedValue(child, prefix, check.itemValue, itemVar,
                    planName + "_PREFIX_" + i, strictFormat, depth + 1, onFailure);
            instancePath = parentPath;
            prefixes.add(child);
            if (child.isEmpty()) continue;
            lastActive = i;
            if (prefix.kind != SchemaCheck.Kind.REJECT) {
                onlyRejects = false;
            } else if (firstRejected == null) {
                firstRejectedIndex = i;
                firstRejected = prefix;
            }
        }
        List<String> suffix = new ArrayList<String>();
        if (check.items != null) {
            if (diagnostic) instancePath = indexPath(indexVar);
            emitNestedValue(suffix, check.items, check.itemValue, itemVar,
                    planName + "_ITEM", strictFormat, depth + 1, onFailure);
            if (!suffix.isEmpty()) {
                if (check.items.kind != SchemaCheck.Kind.REJECT) {
                    onlyRejects = false;
                } else if (firstRejected == null) {
                    firstRejectedIndex = prefixCount;
                    firstRejected = check.items;
                }
            }
        }
        instancePath = parentPath;
        if (lastActive < 0 && suffix.isEmpty()) return;
        if (onlyRejects && firstRejected != null) {
            // A rejected positional schema fails exactly when its first
            // prohibited index exists. Report that same index without a loop.
            if (diagnostic) instancePath = indexPath(Integer.toString(firstRejectedIndex));
            lines.add("if (" + size + " > " + firstRejectedIndex + ") "
                    + fail(onFailure, firstRejected.diagnostic));
            instancePath = parentPath;
            return;
        }

        // A rejecting suffix only needs a size check after the prefix assertions.
        boolean rejectSuffix = !suffix.isEmpty() && check.items.kind == SchemaCheck.Kind.REJECT;
        if (rejectSuffix) suffix.clear();
        TypeMirror itemType = value.itemType();
        String itemJavaType = knownCollection || knownArray
                ? (itemType == null || itemType.getKind() == TypeKind.WILDCARD
                        ? "Object" : itemType.toString())
                : (value.externalAdapter == null ? "Object" : value.childType.toString());
        if (knownArray) {
            // A native array has constant-time indexing. Read only active
            // prefix positions, then start the suffix at the declared offset.
            for (int i = 0; i <= lastActive; i++) {
                List<String> child = prefixes.get(i);
                if (child.isEmpty()) continue;
                lines.add("if (" + size + " > " + i + ") {");
                lines.add("    " + itemJavaType + " " + itemVar + " = " + subject + "[" + i + "];");
                for (String statement : child) lines.add("    " + statement);
                lines.add("}");
            }
            if (rejectSuffix) {
                if (diagnostic) instancePath = indexPath(Integer.toString(prefixCount));
                lines.add("if (" + size + " > " + prefixCount + ") "
                        + fail(onFailure, check.items.diagnostic));
                instancePath = parentPath;
                return;
            }
            if (suffix.isEmpty()) return;
            if (prefixCount > 0 || diagnostic) {
                lines.add("for (int " + indexVar + " = " + prefixCount + "; "
                        + indexVar + " < " + size + "; " + indexVar + "++) {");
                lines.add("    " + itemJavaType + " " + itemVar + " = " + subject + "[" + indexVar + "];");
            } else {
                lines.add("for (" + itemJavaType + " " + itemVar + " : " + subject + ") {");
            }
        } else if (knownCollection && prefixCount == 0) {
            // Homogeneous collection validation needs an index only for errors.
            if (diagnostic) lines.add("int " + indexVar + " = 0;");
            lines.add("for (" + itemJavaType + " " + itemVar + " : " + subject + ") {");
            if (diagnostic) suffix.add(indexVar + "++;");
        } else {
            // Sequential access is safe for LinkedList, Set and external nodes.
            // One iterator serves the active prefix and the suffix; never
            // iterate the unused tail of a prefix-only schema.
            String iterator = locals.newName("iterator");
            String iteratorType = knownCollection ? "? extends " + itemJavaType : itemJavaType;
            String iteratorSource = knownCollection ? subject + ".iterator()"
                    : (value.externalAdapter == null ? "org.sjf4j.Nodes" : value.externalAdapter)
                            + ".iteratorInArray(" + subject + ")";
            lines.add("java.util.Iterator<" + iteratorType + "> " + iterator + " = " + iteratorSource + ";");
            int endPrefix = suffix.isEmpty() ? lastActive + 1 : prefixCount;
            for (int i = 0; i < endPrefix; i++) {
                List<String> child = prefixes.get(i);
                if (child.isEmpty()) {
                    int end = i + 1;
                    while (end < endPrefix && prefixes.get(end).isEmpty()) end++;
                    if (end == i + 1) {
                        lines.add("if (" + iterator + ".hasNext()) " + iterator + ".next();");
                    } else {
                        String skip = locals.newName("skip");
                        lines.add("for (int " + skip + " = " + i + "; " + skip + " < " + end
                                + " && " + iterator + ".hasNext(); " + skip + "++) " + iterator + ".next();");
                    }
                    i = end - 1;
                    continue;
                }
                lines.add("if (" + iterator + ".hasNext()) {");
                lines.add("    " + itemJavaType + " " + itemVar + " = " + iterator + ".next();");
                for (String statement : child) lines.add("    " + statement);
                lines.add("}");
            }
            if (rejectSuffix) {
                if (diagnostic) instancePath = indexPath(Integer.toString(prefixCount));
                lines.add("if (" + size + " > " + prefixCount + ") "
                        + fail(onFailure, check.items.diagnostic));
                instancePath = parentPath;
                return;
            }
            if (suffix.isEmpty()) return;
            if (diagnostic) lines.add("int " + indexVar + " = " + prefixCount + ";");
            lines.add("while (" + iterator + ".hasNext()) {");
            lines.add("    " + itemJavaType + " " + itemVar + " = " + iterator + ".next();");
            if (diagnostic) suffix.add(indexVar + "++;");
        }
        for (String statement : suffix) lines.add("    " + statement);
        lines.add("}");
    }

    /**
     * Native integral and boolean array equality is exactly OBNT equality.
     * Floating point, reference arrays, collections and external nodes retain
     * the generic JSON-semantic implementation.
     */
    private String duplicateArrayPredicate(SchemaValue value, String subject) {
        if (value.shape != SchemaValue.Shape.ARRAY || value.type.getKind() != TypeKind.ARRAY) {
            return "org.sjf4j.Nodes.hasDuplicateInArray(" + subject + ")";
        }
        TypeKind kind = ((ArrayType) value.type).getComponentType().getKind();
        switch (kind) {
            case BOOLEAN:
                return subject + ".length > 2 || (" + subject + ".length == 2 && "
                        + subject + "[0] == " + subject + "[1])";
            case BYTE: case SHORT: case CHAR: case INT: case LONG:
                return integralDuplicateHelper(kind) + "(" + subject + ")";
            default:
                return "org.sjf4j.Nodes.hasDuplicateInArray(" + subject + ")";
        }
    }

    /** Emit only the helper for the native component type actually used. */
    private String integralDuplicateHelper(TypeKind kind) {
        String helper = uniqueArrayHelpers.get(kind);
        if (helper != null) return helper;
        String type = kind.name().toLowerCase(Locale.ROOT);
        final String method = generated.names().helperMethod("hasDuplicate" + kind.name() + "Array");
        uniqueArrayHelpers.put(kind, method);
        generated.addHelper(method, out -> {
            out.beginBlock("private static boolean " + method + "(" + type + "[] values)");
            // Pairwise comparison avoids all allocation for small arrays.
            out.beginBlock("if (values.length <= 8)");
            out.beginBlock("for (int i = 1; i < values.length; i++)");
            out.beginBlock("for (int j = 0; j < i; j++)");
            out.line("if (values[i] == values[j]) return true;");
            out.endBlock();
            out.endBlock();
            out.line("return false;");
            out.endBlock();
            // Zero is the empty slot marker; handle its presence separately.
            // At <= 0.5 load factor probing always finds an empty slot.
            out.line("int capacity = 16;");
            out.beginBlock("while (capacity < (long) values.length * 2)");
            out.line("if (capacity == (1 << 30)) throw new OutOfMemoryError(\"array duplicate hash table exceeds maximum capacity\");");
            out.line("capacity <<= 1;");
            out.endBlock();
            out.line(type + "[] table = new " + type + "[capacity];");
            out.line("int mask = capacity - 1;");
            out.line("boolean seenZero = false;");
            out.beginBlock("for (" + type + " item : values)");
            out.beginBlock("if (item == 0)");
            out.line("if (seenZero) return true;");
            out.line("seenZero = true;");
            out.line("continue;");
            out.endBlock();
            out.line("int hash = Long.hashCode(item);");
            out.line("int slot = (hash ^ (hash >>> 16)) & mask;");
            out.beginBlock("while (table[slot] != 0)");
            out.line("if (table[slot] == item) return true;");
            out.line("slot = (slot + 1) & mask;");
            out.endBlock();
            out.line("table[slot] = item;");
            out.endBlock();
            out.line("return false;");
            out.endBlock();
        });
        return method;
    }

    private static String decimalConstant(Number number) {
        String decimal = number.toString();
        if ("0".equals(decimal) || "0.0".equals(decimal)) return "java.math.BigDecimal.ZERO";
        if ("1".equals(decimal) || "1.0".equals(decimal)) return "java.math.BigDecimal.ONE";
        return "new java.math.BigDecimal(" + literal(decimal) + ")";
    }

    private static String literal(String text) {
        return javaLiteral(text);
    }

    static String javaLiteral(String value) {
        StringBuilder sb = new StringBuilder();
        int limit = STRING_LITERAL_CHUNK;
        boolean longValue = value.length() > limit;
        if (longValue) sb.append("new StringBuilder(").append(value.length()).append(")");
        for (int start = 0; start < value.length(); start += limit) {
            if (longValue) sb.append(".append(");
            else if (start > 0) sb.append(" + ");
            sb.append('"');
            for (int i = start; i < Math.min(value.length(), start + limit); i++) {
                char ch = value.charAt(i);
                if (ch == '\\') sb.append("\\\\");
                else if (ch == '"') sb.append("\\\"");
                else if (ch == '\n') sb.append("\\n");
                else if (ch == '\r') sb.append("\\r");
                else if (ch == '\t') sb.append("\\t");
                else if (ch < 32 || ch == 0x2028 || ch == 0x2029) {
                    String hex = Integer.toHexString(ch);
                    sb.append("\\u");
                    for (int j = hex.length(); j < 4; j++) sb.append('0');
                    sb.append(hex);
                } else sb.append(ch);
            }
            sb.append('"');
            if (longValue) sb.append(")");
        }
        if (longValue) sb.append(".toString()");
        return sb.length() == 0 ? "\"\"" : sb.toString();
    }


}

