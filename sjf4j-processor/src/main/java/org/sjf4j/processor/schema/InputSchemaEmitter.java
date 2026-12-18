package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.schema.InputPredicatePlan.Probe;
import org.sjf4j.processor.schema.InputSelectorPlan.Scope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

import static org.sjf4j.processor.code.JavaWriter.stringLiteral;

/** Emits one consuming operation per pending value. Only terminal failures may leave input unread. */
final class InputSchemaEmitter {
    private final InputSchemaPlan root;
    private final SchemaEmitter nodes;
    private final NameAllocator locals;
    private final Map<InputSchemaPlan, String> helpers;
    private final Map<InputPredicatePlan, String> projectionHelpers;
    private final String strict;
    private String failure;
    private final SchemaValue text;
    private final List<String> lines = new ArrayList<>();
    private String indent = "";

    InputSchemaEmitter(CompilationContext context, InputSchemaPlan root, SchemaEmitter nodes,
                       NameAllocator locals, String strict, String failure) {
        this(root, nodes, locals, strict, failure,
                SchemaValue.of(context, context.elements.getTypeElement(String.class.getName()).asType()).nonNull(),
                new IdentityHashMap<>(), new IdentityHashMap<>());
    }

    private InputSchemaEmitter(InputSchemaPlan root, SchemaEmitter nodes, NameAllocator locals,
                               String strict, String failure, SchemaValue text, Map<InputSchemaPlan, String> helpers,
                               Map<InputPredicatePlan, String> projectionHelpers) {
        this.root = root;
        this.helpers = helpers;
        this.projectionHelpers = projectionHelpers;
        this.nodes = nodes;
        this.locals = locals;
        this.strict = strict;
        this.failure = failure;
        this.text = text;
    }

    List<String> emit() {
        consume(root);
        return Collections.unmodifiableList(lines);
    }

    private void consume(InputSchemaPlan plan) {
        if (plan != null && plan.check.sharedReference && plan.target == null) {
            callReference(plan, plan);
            return;
        }
        consumeInline(plan);
    }

    private void consumeInline(InputSchemaPlan plan) {
        if (plan == null || plan.check.kind == SchemaCheck.Kind.PASS) {
            line("parser.skip();");
            return;
        }
        if (plan.check.kind == SchemaCheck.Kind.REJECT) {
            if (plan == root) line("parser.peek();");
            // Keep following statements reachable in the enclosing method.
            line("if (java.lang.Boolean.TRUE) " + fail(plan.check.diagnostic));
            return;
        }
        if (plan.target != null) {
            callReference(plan, plan.target);
            return;
        }
        if (plan.referenceProjection != null) {
            String verdict = locals.newName("referenceValid");
            line("boolean " + verdict + ";");
            project(plan.referenceProjection, Collections.singletonMap(new Probe(plan.check, false), verdict));
            line("if (!" + verdict + ") " + fail(plan.check.diagnostic));
            return;
        }
        if (plan.dispatch != null) {
            dispatch(plan);
            return;
        }
        if (plan.check.kind == SchemaCheck.Kind.LITERAL && !plan.materialize && !plan.literal.values.isEmpty()) {
            scalarLiteral(plan.literal);
            return;
        }
        if (plan.materialize || plan.literal != null || plan.scalarPredicate) {
            if (!plan.materialize) {
                SchemaCheck.Diagnostic guard = plan.type != null ? plan.type.diagnostic
                        : plan.literal != null ? plan.literal.diagnostic : plan.check.diagnostic;
                line("if (!parser.peek().isValue()) " + fail(guard));
            }
            predicate(plan);
            return;
        }

        String type = locals.newName("type");
        line("org.sjf4j.JsonType " + type + " = parser.peek();");
        boolean integer = plan.type != null && plan.type.types.contains("integer") && !plan.type.types.contains("number");
        EnumSet<JsonType> checks = EnumSet.noneOf(JsonType.class);
        if (!plan.objects.isEmpty() || !plan.predicates.isEmpty()) checks.add(JsonType.OBJECT);
        for (ObjectPredicate predicate : plan.predicates) {
            if ("false".equals(predicate.test(false, names -> "true", names -> "true", pattern -> "false", member -> "true", closed -> "true", null)))
                line("if (" + type + " != org.sjf4j.JsonType.OBJECT) " + fail(predicate.check.diagnostic));
        }
        if (!plan.arrays.isEmpty()) checks.add(JsonType.ARRAY);
        if (plan.string != null) checks.add(JsonType.STRING);
        if (plan.number != null || integer) checks.add(JsonType.NUMBER);
        if (plan.type != null) {
            EnumSet<JsonType> allowed = InputSchemaPlan.shapes(plan.type);
            StringJoiner invalid = new StringJoiner(" && ");
            for (JsonType shape : allowed) invalid.add(type + " != org.sjf4j.JsonType." + shape.name());
            line("if (" + invalid + ") " + fail(plan.type.diagnostic));
            checks.retainAll(allowed);
            if (allowed.size() == 1 && !checks.isEmpty()) {
                emitShape(plan, checks.iterator().next(), integer);
                return;
            }
        }
        String otherwise = "";
        for (JsonType shape : checks) {
            open(otherwise + "if (" + type + " == org.sjf4j.JsonType." + shape.name() + ")");
            emitShape(plan, shape, integer);
            close();
            otherwise = "else ";
        }
        line(otherwise + "parser.skip();");
    }

    private void callReference(InputSchemaPlan plan, InputSchemaPlan target) {
        String method = helpers.get(plan);
        if (method == null) {
            method = nodes.generated.names().helperMethod("validateReference");
            helpers.put(plan, method);
            emitReference(method, target);
        }
        line("if (!" + method + "(parser, " + strict + ")) " + fail(plan.check.diagnostic));
    }

    private void emitReference(String method, InputSchemaPlan target) {
        // A helper owns one pending value, never the parser or document boundary.
        InputSchemaEmitter emitter = new InputSchemaEmitter(target, nodes, locals, "strictFormat",
                "return false;", text, helpers, projectionHelpers);
        emitter.consumeInline(target);
        List<String> body = emitter.lines;
        nodes.generated.addHelper(method, out -> {
            out.beginBlock("private static boolean " + method
                    + "(org.sjf4j.binding.StreamingParser parser, boolean strictFormat) throws java.io.IOException");
            for (String statement : body) out.line(statement);
            out.line("return true;");
            out.endBlock();
        });
    }

    private void dispatch(InputSchemaPlan plan) {
        String type = locals.newName("type");
        line("org.sjf4j.JsonType " + type + " = parser.peek();");
        String otherwise = "";
        // A failed candidate reports the enclosing anyOf/oneOf location.
        String parentFailure = failure;
        failure = fail(plan.check.diagnostic);
        for (Map.Entry<InputSchemaPlan, EnumSet<JsonType>> entry : plan.dispatch.entrySet()) {
            StringJoiner matches = new StringJoiner(" || ");
            for (JsonType shape : entry.getValue()) matches.add(type + " == org.sjf4j.JsonType." + shape.name());
            open(otherwise + "if (" + matches + ")");
            if (entry.getKey() == null) predicate(plan);
            else consume(entry.getKey());
            close();
            otherwise = "else ";
        }
        line((otherwise.isEmpty() ? "if (java.lang.Boolean.TRUE) " : otherwise) + failure);
        failure = parentFailure;
    }

    private void predicate(InputSchemaPlan plan) {
        String raw = locals.newName("raw");
        line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
        append(nodes.emitRoot(plan.check, SchemaValue.dynamic(), raw, strict, failure));
    }

    private void scalarLiteral(SchemaCheck.LiteralCheck literal) {
        Map<JsonType, List<Object>> candidates = new LinkedHashMap<>();
        for (Object value : literal.values) {
            candidates.computeIfAbsent(JsonType.of(value), ignored -> new ArrayList<>()).add(value);
        }

        String type = locals.newName("type");
        line("org.sjf4j.JsonType " + type + " = parser.peek();");
        String branch = "if";
        for (Map.Entry<JsonType, List<Object>> entry : candidates.entrySet()) {
            JsonType shape = entry.getKey();
            open(branch + " (" + type + " == org.sjf4j.JsonType." + shape.name() + ")");
            compareScalarLiteral(shape, entry.getValue(), literal.diagnostic);
            close();
            branch = "else if";
        }
        open("else");
        // Match the generic predicate's parsing errors for unexpected scalar input.
        line("if (" + type + ".isValue()) parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
        line(fail(literal.diagnostic));
        close();
    }

    private void compareScalarLiteral(JsonType shape, List<Object> candidates, SchemaCheck.Diagnostic diagnostic) {
        switch (shape) {
            case NULL:
                line("parser.readIfNull();");
                return;
            case BOOLEAN:
                if (candidates.contains(Boolean.TRUE) && candidates.contains(Boolean.FALSE)) {
                    line("parser.readBooleanValue();");
                } else {
                    String mismatch = Boolean.TRUE.equals(candidates.get(0)) ? "!" : "";
                    line("if (" + mismatch + "parser.readBooleanValue()) " + fail(diagnostic));
                }
                return;
            case STRING:
            case NUMBER:
                String value = locals.newName("value");
                line((shape == JsonType.STRING ? "String " : "Number ") + value
                        + " = parser." + (shape == JsonType.STRING ? "readString" : "readNumberExact") + "();");
                StringJoiner mismatches = new StringJoiner(" && ");
                for (Object candidate : candidates) {
                    if (shape == JsonType.STRING) {
                        mismatches.add("!" + nodes.stringLiteralRef((String) candidate) + ".equals(" + value + ")");
                    } else {
                        mismatches.add("org.sjf4j.util.Numbers.compare(" + nodes.decimalConstantRef((Number) candidate)
                                + ", " + value + ") != 0");
                    }
                }
                line("if (" + mismatches + ") " + fail(diagnostic));
                return;
            default:
                throw new IllegalStateException("Unexpected literal shape: " + shape);
        }
    }

    private void emitShape(InputSchemaPlan plan, JsonType shape, boolean integer) {
        switch (shape) {
            case OBJECT:
                object(plan);
                break;
            case ARRAY:
                array(plan);
                break;
            case STRING:
                String value = locals.newName("text");
                List<String> assertions = nodes.emitRoot(plan.string, text, value, strict, failure);
                if (assertions.isEmpty()) {
                    line("parser.skip();");
                } else {
                    line("String " + value + " = parser.readString();");
                    append(assertions);
                }
                break;
            case NUMBER:
                String number = locals.newName("number");
                line("Number " + number + " = parser.readNumberExact();");
                if (integer) {
                    line("if (!org.sjf4j.util.Numbers.isSemanticInteger(" + number + ")) " + fail(plan.type.diagnostic));
                }
                if (plan.number != null) append(nodes.emitInputNumber(plan.number, number, failure));
                break;
            default:
                throw new IllegalStateException("Unexpected assertion shape: " + shape);
        }
    }

    private void object(InputSchemaPlan plan) {
        object(plan, plan.predicates, plan.projections, plan.selectors, null);
    }

    /** The projected form consumes the same object but assigns independent
     * results instead of failing the enclosing method. */
    private void object(InputSchemaPlan plan, List<ObjectPredicate> predicates,
                        Map<String, InputPredicatePlan> projections, InputSelectorPlan selectors, Map<ObjectPredicate, String> results) {
        List<SchemaCheck.ObjectCheck> objects = plan == null ? Collections.emptyList() : plan.objects;
        SchemaCheck.ObjectCheck first = objects.isEmpty() ? null : objects.get(0);
        line("parser.beginObject();");
        boolean counted = objects.stream().anyMatch(object -> object.minProperties != null || object.maxProperties != null);
        String count = counted ? locals.newName("count") : null;
        if (count != null) line("int " + count + " = 0;");
        Map<String, String> seen = new LinkedHashMap<>();
        for (SchemaCheck.ObjectCheck object : objects) {
            for (SchemaCheck.Required required : object.required) seen.put(required.name, null);
            for (SchemaCheck.DependentRequired dep : object.dependentRequired) {
                seen.put(dep.trigger, null);
                for (String name : dep.dependencies) seen.put(name, null);
            }
        }
        Map<String, String> deferred = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (String name : predicate.names) seen.putIfAbsent(name, null);
            for (SchemaCheck.PropertyCheck property : predicate.values) {
                if (selectors == null && !projections.containsKey(property.name) && !ObjectPredicate.scalar(property.check)) {
                    deferred.putIfAbsent(property.name, null);
                    seen.putIfAbsent(property.name, null);
                }
            }
        }
        Map<String, String> words = new LinkedHashMap<>();
        Map<String, Long> masks = new LinkedHashMap<>();
        // Allocate bits only for presence-sensitive names, in groups of 64.
        Map<String, String> mark = new LinkedHashMap<>();
        int bit = 0;
        String word = null;
        for (Map.Entry<String, String> entry : seen.entrySet()) {
            if ((bit & 63) == 0) {
                word = locals.newName("present");
                line("long " + word + " = 0L;");
            }
            long bits = 1L << (bit++ & 63);
            words.put(entry.getKey(), word);
            masks.put(entry.getKey(), bits);
            String mask = bits + "L";
            entry.setValue(word + " & " + mask);
            mark.put(entry.getKey(), word + " |= " + mask + ";");
        }
        if (selectors != null) {
            selectorObject(selectors, objects, predicates, results, count, seen, words, masks, mark);
            return;
        }
        Map<String, String> patternSeen = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (String pattern : predicate.patterns) {
                if (patternSeen.containsKey(pattern)) continue;
                String flag = locals.newName("patternPresent");
                patternSeen.put(pattern, flag);
                line("boolean " + flag + " = false;");
            }
        }
        Map<SchemaCheck.ObjectCheck, String> closed = new LinkedHashMap<>();
        Map<String, String> closedPatterns = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (SchemaCheck.ObjectCheck scope : predicate.closed) {
                if (closed.containsKey(scope)) continue;
                String flag = locals.newName("closedValid");
                closed.put(scope, flag);
                for (SchemaCheck.PatternProperty pattern : scope.patternProperties)
                    closedPatterns.computeIfAbsent(pattern.expression, nodes::propertyPattern);
                line("boolean " + flag + " = true;");
            }
        }
        for (Map.Entry<String, String> entry : deferred.entrySet()) {
            String raw = locals.newName("member");
            entry.setValue(raw);
            line("Object " + raw + " = null;");
        }
        Map<String, List<SchemaCheck.PropertyCheck>> observed = new LinkedHashMap<>();
        Map<SchemaCheck.PropertyCheck, String> outcomes = new IdentityHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (SchemaCheck.PropertyCheck property : predicate.values) {
                if (outcomes.containsKey(property)) continue;
                observed.computeIfAbsent(property.name, ignored -> new ArrayList<>()).add(property);
                if (deferred.containsKey(property.name)) {
                    // Preserve last-value semantics and evaluate the check only
                    // if its logical branch is reached after the object ends.
                    outcomes.put(property, null);
                } else {
                    String flag = locals.newName("memberValid");
                    outcomes.put(property, flag);
                    // properties applies only when present; missing is successful.
                    line("boolean " + flag + " = true;");
                }
            }
        }
        String key = locals.newName("name");
        line("String " + key + ";");
        open("while ((" + key + " = parser.nextName()) != null)");
        for (SchemaCheck.ObjectCheck object : objects) {
            if (object.maxProperties != null) line("if (" + count + " >= " + object.maxProperties + ") " + fail(object.maxPropertiesDiagnostic));
        }
        if (count != null) line(count + "++;");
        for (Map.Entry<String, String> entry : patternSeen.entrySet()) {
            String flag = entry.getValue();
            line("if (!" + flag + " && " + nodes.propertyPattern(entry.getKey()) + ".find(" + key + ")) " + flag + " = true;");
        }
        SchemaEmitter.InstancePath parent = nodes.instancePath;
        boolean diagnostic = SchemaEmitter.DIAGNOSTIC_FAILURE.equals(failure);
        SchemaEmitter.InstancePath member = nodes.namePath(key, null, diagnostic);
        nodes.instancePath = member;
        for (SchemaCheck.ObjectCheck object : objects) {
            if (object.propertyNamesCheck != null) {
                append(nodes.emitRoot(object.propertyNamesCheck, SchemaValue.dynamic(), key, strict,
                        fail(object.propertyNamesDiagnostic)));
            }
        }
        Map<String, InputSchemaPlan> cases = plan == null ? new LinkedHashMap<>() : new LinkedHashMap<>(plan.properties);
        if (plan != null && plan.pattern != null && (first.additionalPropertiesFalse || plan.additional != null)) {
            for (String name : first.allowedNames) cases.putIfAbsent(name, null);
        }
        for (String name : seen.keySet()) cases.putIfAbsent(name, null);
        for (String name : observed.keySet()) cases.putIfAbsent(name, null);
        for (SchemaCheck.ObjectCheck scope : closed.keySet())
            for (String name : scope.allowedNames) cases.putIfAbsent(name, null);
        if (!cases.isEmpty()) {
            open("switch (" + key + ")");
            for (Map.Entry<String, InputSchemaPlan> entry : cases.entrySet()) {
                String name = entry.getKey();
                open("case " + stringLiteral(name) + ":");
                if (mark.containsKey(name)) line(mark.get(name));
                closedName(closed, closedPatterns, key, name);
                if (observed.containsKey(name)) {
                    InputSchemaPlan ordinary = plan == null ? null : plan.observedMember(name);
                    InputPredicatePlan projection = projections.get(name);
                    if (projection != null) {
                        projectedMember(projection, ordinary, observed.get(name), outcomes);
                    } else if (deferred.containsKey(name)) {
                        String raw = deferred.get(name);
                        boolean structural = observed.get(name).stream()
                                .anyMatch(property -> !ObjectPredicate.scalar(property.check, true));
                        readObserved(raw, structural);
                        if (ordinary != null)
                            append(nodes.emitRoot(ordinary.check, SchemaValue.dynamic(), raw, strict, failure));
                    } else observedMember(ordinary, observed.get(name), outcomes);
                    line("continue;");
                } else if (entry.getValue() != null || (plan != null && plan.pattern == null && plan.properties.containsKey(name))) {
                    nodes.instancePath = parent;
                    nodes.instancePath = nodes.namePath(key, name, diagnostic);
                    member(entry.getValue(), parent);
                    line("continue;");
                    nodes.instancePath = member;
                } else {
                    line("break;");
                }
                close();
            }
            if (!closed.isEmpty()) {
                open("default:");
                closedName(closed, closedPatterns, key, null);
                line("break;");
                close();
            }
            close();
        } else closedName(closed, closedPatterns, key, null);
        if (plan == null) {
            line("parser.skip();");
        } else if (plan.patternMembers) {
            patternedMember(plan, key, parent);
        } else {
            if (plan.pattern != null) {
                String regex = nodes.propertyPattern(first.patternProperties.get(0).expression);
                open("if (" + regex + ".find(" + key + "))");
                consume(plan.pattern);
                line("continue;");
                close();
                if (!first.allowedNames.isEmpty() && (first.additionalPropertiesFalse || plan.additional != null)) {
                    StringJoiner allowed = new StringJoiner(" || ");
                    for (String name : first.allowedNames) allowed.add(key + ".equals(" + stringLiteral(name) + ")");
                    open("if (" + allowed + ")");
                    line("parser.skip();");
                    line("continue;");
                    close();
                }
            }
            if (plan.pattern != null && first.additionalPropertiesFalse) {
                nodes.instancePath = parent;
                line(fail(first.additionalPropertiesDiagnostic));
            } else {
                member(plan.additional, parent);
            }
        }
        nodes.instancePath = parent;
        close();
        objectRequirements(objects, count, seen);
        for (Map.Entry<String, String> entry : deferred.entrySet()) {
            String name = entry.getKey();
            for (SchemaCheck.PropertyCheck property : observed.get(name)) {
                String test = nodes.inputPredicate(property.check, entry.getValue(), strict);
                outcomes.put(property, "((" + seen.get(name) + ") == 0 || " + test + ")");
            }
        }
        append(nodes.inputPredicateSetup());
        for (ObjectPredicate predicate : predicates) {
            String test = predicate.test(true, names -> presenceTest(names, words, masks, true),
                    names -> presenceTest(names, words, masks, false), patternSeen::get, outcomes::get, closed::get,
                    predicate.values.stream().anyMatch(property -> deferred.containsKey(property.name))
                            ? this::countMatches : null);
            if (results != null) line(results.get(predicate) + " = " + test + ";");
            else if (!"true".equals(test)) line("if (!(" + test + ")) " + fail(predicate.check.diagnostic));
        }
    }

    private void objectRequirements(List<SchemaCheck.ObjectCheck> objects, String count, Map<String, String> seen) {
        for (SchemaCheck.ObjectCheck object : objects) {
            minimum(count, object.minProperties, object.minPropertiesDiagnostic);
            for (SchemaCheck.Required required : object.required) {
                line("if ((" + seen.get(required.name) + ") == 0) " + fail(object.requiredDiagnostic));
            }
            for (SchemaCheck.DependentRequired dep : object.dependentRequired) {
                if (dep.dependencies.isEmpty()) continue;
                StringJoiner missing = new StringJoiner(" || ");
                for (String name : dep.dependencies) missing.add("(" + seen.get(name) + ") == 0");
                line("if ((" + seen.get(dep.trigger) + ") != 0 && (" + missing + ")) " + fail(dep.diagnostic));
            }
        }
    }

    /**
     * Selector conditions belong to their original object scope, but all
     * selected value predicates share the same consuming projection.
     */
    private void selectorObject(InputSelectorPlan selectors, List<SchemaCheck.ObjectCheck> ordinary,
                                List<ObjectPredicate> predicates, Map<ObjectPredicate, String> results,
                                String count, Map<String, String> seen, Map<String, String> words,
                                Map<String, Long> masks, Map<String, String> mark) {
        Map<Scope, String> invalid = new LinkedHashMap<>();
        Map<Scope, String> ordinaryValid = new LinkedHashMap<>();
        for (Scope scope : selectors.scopes) {
            if (scope.ordinary && ordinary.contains(scope.check)) continue;
            if (scope.ordinary) {
                String flag = locals.newName("ordinaryValid");
                ordinaryValid.put(scope, flag);
                line("boolean " + flag + " = true;");
                continue;
            }
            String flag = locals.newName("invalidNames");
            invalid.put(scope, flag);
            // No map of member values and no per-name state on the success
            // path. Only failing names need tracking for last-value semantics.
            line("java.util.Set<String> " + flag + " = null;");
        }
        String key = locals.newName("name");
        line("String " + key + ";");
        open("while ((" + key + " = parser.nextName()) != null)");
        for (SchemaCheck.ObjectCheck scope : ordinary) {
            if (scope.maxProperties != null)
                line("if (" + count + " >= " + scope.maxProperties + ") " + fail(scope.maxPropertiesDiagnostic));
        }
        if (count != null) line(count + "++;");
        SchemaEmitter.InstancePath parent = nodes.instancePath;
        for (SchemaCheck.ObjectCheck scope : ordinary) {
            if (scope.propertyNamesCheck != null)
                append(nodes.emitRoot(scope.propertyNamesCheck, SchemaValue.dynamic(), key, strict, fail(scope.propertyNamesDiagnostic)));
        }
        Map<String, String> patterns = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (Scope binding : selectors.scopes) {
            SchemaCheck.ObjectCheck scope = binding.check;
            for (String name : scope.allowedNames) {
                if (names.containsKey(name)) continue;
                String flag = locals.newName("named");
                names.put(name, flag);
                line("boolean " + flag + " = false;");
            }
            for (SchemaCheck.PatternProperty pattern : scope.patternProperties) {
                if (patterns.containsKey(pattern.expression)) continue;
                String flag = locals.newName("matched");
                patterns.put(pattern.expression, flag);
                line("boolean " + flag + " = " + nodes.propertyPattern(pattern.expression) + ".find(" + key + ");");
            }
        }
        Set<String> namedCases = new LinkedHashSet<>(names.keySet());
        namedCases.addAll(mark.keySet());
        if (!namedCases.isEmpty()) {
            open("switch (" + key + ")");
            for (String name : namedCases) {
                open("case " + stringLiteral(name) + ":");
                if (names.containsKey(name)) line(names.get(name) + " = true;");
                if (mark.containsKey(name)) line(mark.get(name));
                line("break;");
                close();
            }
            close();
        }
        Map<Probe, String> flags = new LinkedHashMap<>();
        for (Probe check : selectors.value.checks) {
            String flag = locals.newName("selectedValid");
            flags.put(check, flag);
            line("boolean " + flag + ";");
        }
        Map<Scope, String> verdicts = new LinkedHashMap<>();
        Set<String> selections = new LinkedHashSet<>();
        for (Scope binding : selectors.scopes) {
            SchemaCheck.ObjectCheck scope = binding.check;
            StringJoiner covered = new StringJoiner(" || ");
            StringJoiner terms = new StringJoiner(" && ");
            for (String name : scope.allowedNames) covered.add(names.get(name));
            for (SchemaCheck.PropertyCheck property : scope.properties)
                selectorTerm(terms, selections, names.get(property.name), flags.get(new Probe(property.check, binding.ordinary)));
            for (SchemaCheck.PatternProperty pattern : scope.patternProperties) {
                String match = patterns.get(pattern.expression);
                covered.add(match);
                selectorTerm(terms, selections, match, flags.get(new Probe(pattern.check, binding.ordinary)));
            }
            String unmatched = covered.length() == 0 ? "true" : "!(" + covered + ")";
            if (scope.additionalPropertiesFalse) terms.add("!(" + unmatched + ")");
            else selectorTerm(terms, selections, unmatched, scope.additionalPropertiesCheck == null ? null : flags.get(new Probe(scope.additionalPropertiesCheck, binding.ordinary)));
            verdicts.put(binding, terms.length() == 0 ? "true" : terms.toString());
        }
        if (selections.isEmpty()) line("parser.skip();");
        else if (selections.contains("true")) project(selectors.value, flags);
        else {
            open("if (" + String.join(" || ", selections) + ")");
            project(selectors.value, flags);
            close();
            open("else");
            line("parser.skip();");
            // No value check is selected; definite assignment only.
            for (String flag : flags.values()) line(flag + " = true;");
            close();
        }
        for (Map.Entry<Scope, String> entry : verdicts.entrySet()) {
            String test = entry.getValue();
            if ("true".equals(test)) continue;
            String flag = invalid.get(entry.getKey());
            if (ordinaryValid.containsKey(entry.getKey())) {
                line(ordinaryValid.get(entry.getKey()) + " &= (" + test + ");");
            } else if (flag == null) {
                line("if (!(" + test + ")) " + fail(entry.getKey().check.diagnostic));
            } else {
                open("if (!(" + test + "))");
                line("if (" + flag + " == null) " + flag + " = new java.util.HashSet<>();");
                line(flag + ".add(" + key + ");");
                close();
                line("else if (" + flag + " != null) " + flag + ".remove(" + key + ");");
            }
        }
        nodes.instancePath = parent;
        close();
        objectRequirements(ordinary, count, seen);
        for (ObjectPredicate predicate : predicates) {
            String test = predicate.test(true, namesList -> presenceTest(namesList, words, masks, true),
                    namesList -> presenceTest(namesList, words, masks, false), null, null, null, null,
                    scope -> {
                        Scope binding = selectors.scope(predicate, scope);
                        if (ordinaryValid.containsKey(binding)) return ordinaryValid.get(binding);
                        String flag = invalid.get(binding);
                        return flag == null ? "true" : "(" + flag + " == null || " + flag + ".isEmpty())";
                    });
            if (results != null) line(results.get(predicate) + " = " + test + ";");
            else if (!"true".equals(test)) line("if (!(" + test + ")) " + fail(predicate.check.diagnostic));
        }
    }

    private static void selectorTerm(StringJoiner terms, Set<String> selections, String condition, String flag) {
        if (flag == null) return;
        selections.add(condition);
        terms.add("(!(" + condition + ") || " + flag + ")");
    }

    private void projectedMember(InputPredicatePlan projection, InputSchemaPlan ordinary,
                                 List<SchemaCheck.PropertyCheck> tests,
                                 Map<SchemaCheck.PropertyCheck, String> outcomes) {
        Map<Probe, String> flags = new LinkedHashMap<>();
        for (SchemaCheck.PropertyCheck test : tests) {
            // Multiple properties/branches can share a compiled check. One
            // result is sufficient; copy it to every independently kept slot.
            flags.putIfAbsent(new Probe(test.check, false), outcomes.get(test));
        }
        if (ordinary != null && !flags.containsKey(new Probe(ordinary.check, true))) {
            String flag = locals.newName("ordinaryValid");
            line("boolean " + flag + ";");
            flags.put(new Probe(ordinary.check, true), flag);
        }
        project(projection, flags);
        if (ordinary != null) line("if (!" + flags.get(new Probe(ordinary.check, true)) + ") " + fail(ordinary.check.diagnostic));
        for (SchemaCheck.PropertyCheck test : tests) {
            String flag = outcomes.get(test), shared = flags.get(new Probe(test.check, false));
            if (!flag.equals(shared)) line(flag + " = " + shared + ";");
        }
    }

    /** Consume a complete pending value even when every independent result fails. */
    private void project(InputPredicatePlan projection, Map<Probe, String> results) {
        if (projection.helper) {
            callProjection(projection, results);
            return;
        }
        projectInline(projection, results);
    }

    private void callProjection(InputPredicatePlan projection, Map<Probe, String> results) {
        String method = projectionHelpers.get(projection);
        if (method == null) {
            method = nodes.generated.names().helperMethod("projectReference");
            // Bind before emitting the body: a child can call this method.
            projectionHelpers.put(projection, method);
            emitProjection(method, projection);
        }
        boolean wide = projection.checks.size() > Long.SIZE;
        String mask = locals.newName("referenceMask");
        line((wide ? "long[] " : "long ") + mask + " = " + method + "(parser, " + strict + ");");
        for (int i = 0; i < projection.checks.size(); i++) {
            String flag = results.get(projection.checks.get(i));
            if (flag == null) continue;
            String word = wide ? mask + "[" + (i / Long.SIZE) + "]" : mask;
            line(flag + " = (" + word + " & " + (1L << (i % Long.SIZE)) + "L) != 0L;");
        }
    }

    private void emitProjection(String method, InputPredicatePlan projection) {
        InputSchemaEmitter emitter = new InputSchemaEmitter(root, nodes, locals, "strictFormat",
                "throw new IllegalStateException();", text, helpers, projectionHelpers);
        Map<Probe, String> results = new LinkedHashMap<>();
        for (Probe check : projection.checks) {
            String flag = locals.newName("projectedValid");
            emitter.line("boolean " + flag + ";");
            results.put(check, flag);
        }
        emitter.projectInline(projection, results);
        List<String> words = new ArrayList<>();
        StringJoiner word = new StringJoiner(" | ");
        int i = 0;
        for (String flag : results.values()) {
            word.add("(" + flag + " ? " + (1L << (i % Long.SIZE)) + "L : 0L)");
            if (++i % Long.SIZE == 0) {
                words.add(word.toString());
                word = new StringJoiner(" | ");
            }
        }
        if (word.length() > 0) words.add(word.toString());
        boolean wide = words.size() > 1;
        emitter.line("return " + (wide ? "new long[]{" + String.join(", ", words) + "}" : words.get(0)) + ";");
        nodes.generated.addHelper(method, out -> {
            out.beginBlock("private static " + (wide ? "long[] " : "long ") + method
                    + "(org.sjf4j.binding.StreamingParser parser, boolean strictFormat) throws java.io.IOException");
            for (String statement : emitter.lines) out.line(statement);
            out.endBlock();
        });
    }

    private void projectInline(InputPredicatePlan projection, Map<Probe, String> results) {
        if (results.isEmpty()) {
            line("parser.skip();");
            return;
        }
        if (projection.structural()) {
            String shape = locals.newName("type");
            line("org.sjf4j.JsonType " + shape + " = parser.peek();");
            open("if (" + shape + " == org.sjf4j.JsonType.OBJECT)");
            Map<Probe, String> guards = new LinkedHashMap<>();
            if (projection.objects.isEmpty()) line("parser.skip();");
            else {
                Map<ObjectPredicate, String> objectResults = new LinkedHashMap<>();
                for (Map.Entry<Probe, ObjectPredicate> entry : projection.objects.entrySet()) {
                    String flag = locals.newName("objectValid");
                    line("boolean " + flag + ";");
                    objectResults.put(entry.getValue(), flag);
                    guards.put(entry.getKey(), flag);
                }
                object(null, new ArrayList<>(projection.objects.values()), projection.members, projection.selectors, objectResults);
            }
            projectResults(results, JsonType.OBJECT, null, guards);
            close();
            open("else if (" + shape + " == org.sjf4j.JsonType.ARRAY)");
            guards = projectedArray(projection);
            projectResults(results, JsonType.ARRAY, null, guards);
            close();
            open("else");
        }
        String raw = locals.newName("candidate");
        line("Object " + raw + ";");
        readObserved(raw, false);
        projectResults(results, null, raw, Collections.emptyMap());
        if (projection.structural()) close();
    }

    private void projectResults(Map<Probe, String> results, JsonType shape, String raw,
                                Map<Probe, String> guards) {
        Map<String, String> assignments = new LinkedHashMap<>();
        for (Map.Entry<Probe, String> entry : results.entrySet()) {
            String test = projectionVerdict(entry.getKey(), shape,
                    check -> nodes.inputPredicate(check, raw, strict), guards);
            assignments.put(entry.getValue(), test);
        }
        append(nodes.inputPredicateSetup());
        for (Map.Entry<String, String> entry : assignments.entrySet())
            line(entry.getKey() + " = " + entry.getValue() + ";");
    }

    /** A null shape denotes a scalar already read by the caller. */
    private static String projectionVerdict(Probe probe, JsonType shape, Function<SchemaCheck, String> scalar,
                                            Map<Probe, String> guards) {
        SchemaCheck check = probe == null ? null : probe.check;
        if (check == null || check.kind == SchemaCheck.Kind.PASS) return "true";
        if (check.kind == SchemaCheck.Kind.REJECT) return "false";
        if (shape == null && ObjectPredicate.scalar(check)) return scalar.apply(check);
        switch (check.kind) {
            case REFERENCE:
                return projectionVerdict(new Probe(((SchemaCheck.ReferenceCheck) check).target, probe.ordinary), shape, scalar, guards);
            case TYPE:
                return Boolean.toString(((SchemaCheck.TypeCheck) check).types.contains(shape == JsonType.OBJECT
                        ? "object" : "array"));
            case LITERAL:
                // Only scalar literals are admitted.
                return "false";
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                return shape != null && shape.name().equals(guard.jsonType) ? guards.get(probe) : "true";
            case NOT:
                return "!(" + projectionVerdict(new Probe(ObjectPredicate.children(check).get(0), false), shape, scalar, guards) + ")";
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return "(" + projectionVerdict(new Probe(c.condition, false), shape, scalar, guards) + " ? "
                        + projectionVerdict(c.thenCheck == null ? null : new Probe(c.thenCheck, false), shape, scalar, guards) + " : "
                        + projectionVerdict(c.elseCheck == null ? null : new Probe(c.elseCheck, false), shape, scalar, guards) + ")";
            default:
                boolean one = check.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                boolean any = check.kind == SchemaCheck.Kind.ANY_OF;
                StringJoiner terms = new StringJoiner(one ? " + " : any ? " || " : " && ");
                for (SchemaCheck child : ObjectPredicate.children(check)) {
                    String term = projectionVerdict(new Probe(child, probe.ordinary), shape, scalar, guards);
                    terms.add(one ? "(" + term + " ? 1 : 0)" : term);
                }
                if (terms.length() == 0) return Boolean.toString(!one && !any);
                return "(" + terms + (one ? " == 1" : "") + ")";
        }
    }

    private Map<Probe, String> projectedArray(InputPredicatePlan projection) {
        Map<Probe, String> guards = new LinkedHashMap<>();
        if (projection.arrays.isEmpty()) {
            line("parser.skip();");
            return guards;
        }
        Map<Probe, String> valid = new LinkedHashMap<>();
        Map<Probe, String> matches = new LinkedHashMap<>();
        line("parser.beginArray();");
        String index = locals.newName("index");
        line("long " + index + " = 0L;");
        for (Map.Entry<Probe, SchemaCheck.ArrayCheck> entry : projection.arrays.entrySet()) {
            Probe probe = entry.getKey();
            SchemaCheck.ArrayCheck array = entry.getValue();
            String flag = locals.newName("arrayValid");
            valid.put(probe, flag);
            line("boolean " + flag + " = true;");
            if (array.contains != null) {
                String count = locals.newName("containsCount");
                matches.put(probe, count);
                line("long " + count + " = 0L;");
            }
        }
        open("while (parser.nextElement())");
        int size = projection.positions.size();
        if (size > 1) {
            // The index is long for bounds/counts. Once past the longest
            // prefix, every scope selects its suffix.
            open("switch ((int) Math.min(" + index + ", " + (size - 1) + "L))");
            for (int i = 0; i < size; i++) {
                open("case " + i + ":");
                projectedElement(projection, projection.positions.get(i), i, valid, matches);
                line("break;");
                close();
            }
            close();
        } else projectedElement(projection, projection.positions.get(0), 0, valid, matches);
        line(index + "++;");
        close();
        for (Map.Entry<Probe, SchemaCheck.ArrayCheck> entry : projection.arrays.entrySet()) {
            SchemaCheck.ArrayCheck array = entry.getValue();
            StringJoiner terms = new StringJoiner(" && ");
            terms.add(valid.get(entry.getKey()));
            if (array.minItems != null) terms.add(index + " >= " + array.minItems);
            if (array.maxItems != null) terms.add(index + " <= " + array.maxItems);
            if (array.contains != null) {
                terms.add(matches.get(entry.getKey()) + " >= " + array.minContains);
                if (array.maxContains != null) terms.add(matches.get(entry.getKey()) + " <= " + array.maxContains);
            }
            guards.put(entry.getKey(), "(" + terms + ")");
        }
        return guards;
    }

    private void projectedElement(InputPredicatePlan projection, InputPredicatePlan element, int position,
                                  Map<Probe, String> valid,
                                  Map<Probe, String> matches) {
        Map<Probe, String> flags = new LinkedHashMap<>();
        for (Probe check : element.checks) {
            String flag = locals.newName("elementValid");
            line("boolean " + flag + ";");
            flags.put(check, flag);
        }
        project(element, flags);
        for (Map.Entry<Probe, String> entry : valid.entrySet()) {
            SchemaCheck.ArrayCheck array = projection.arrays.get(entry.getKey());
            SchemaCheck item = InputPredicatePlan.itemAt(array, position);
            if (item != null) line(entry.getValue() + " &= " + flags.get(new Probe(item, entry.getKey().ordinary)) + ";");
            if (array.contains != null)
                line("if (" + flags.get(new Probe(array.contains, false)) + ") " + matches.get(entry.getKey()) + "++;");
        }
    }

    /** Stop a deferred oneOf as soon as two branches have succeeded. */
    private String countMatches(List<String> terms) {
        String counter = locals.newName("matchCount");
        line("int " + counter + " = 0;");
        StringJoiner test = new StringJoiner(" && ");
        for (String term : terms) test.add("(!(" + term + ") || ++" + counter + " <= 1)");
        test.add(counter + " == 1");
        return "(" + test + ")";
    }

    /** Each closed scope has its own coverage; a known name is resolved at generation time. */
    private void closedName(Map<SchemaCheck.ObjectCheck, String> closed, Map<String, String> patternsByName,
                            String key, String name) {
        for (Map.Entry<SchemaCheck.ObjectCheck, String> entry : closed.entrySet()) {
            SchemaCheck.ObjectCheck scope = entry.getKey();
            if (name != null && scope.allowedNames.contains(name)) continue;
            String flag = entry.getValue();
            StringJoiner patterns = new StringJoiner(" || ");
            for (SchemaCheck.PatternProperty pattern : scope.patternProperties)
                patterns.add(patternsByName.get(pattern.expression) + ".find(" + key + ")");
            if (patterns.length() == 0) line(flag + " = false;");
            else line("if (" + flag + " && !(" + patterns + ")) " + flag + " = false;");
        }
    }

    /** Read the member once. Shape-only checks do not inspect container contents. */
    private void readObserved(String raw, boolean structural) {
        open("switch (parser.peek())");
        line("case STRING: " + raw + " = parser.readString(); break;");
        line("case NUMBER: " + raw + " = parser.readNumberExact(); break;");
        line("case BOOLEAN: " + raw + " = parser.readBooleanValue(); break;");
        line("case NULL: parser.readIfNull(); " + raw + " = null; break;");
        if (structural) {
            line("case OBJECT:");
            line("case ARRAY: " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS); break;");
        } else {
            line("case OBJECT: parser.skip(); " + raw + " = java.util.Collections.emptyMap(); break;");
            line("case ARRAY: parser.skip(); " + raw + " = java.util.Collections.emptyList(); break;");
        }
        line("default: throw new IllegalStateException(\"Unexpected JSON member token\");");
        close();
    }

    private void observedMember(InputSchemaPlan ordinary, List<SchemaCheck.PropertyCheck> tests,
                                Map<SchemaCheck.PropertyCheck, String> outcomes) {
        String raw = locals.newName("member");
        line("Object " + raw + ";");
        readObserved(raw, false);
        if (ordinary != null) append(nodes.emitRoot(ordinary.check, SchemaValue.dynamic(), raw, strict, failure));
        for (SchemaCheck.PropertyCheck test : tests) {
            String flag = outcomes.get(test);
            String label = locals.newName("memberPredicate");
            line(flag + " = true;");
            open(label + ":");
            append(nodes.emitRoot(test.check, SchemaValue.dynamic(), raw, strict,
                    "{ " + flag + " = false; break " + label + "; }"));
            close();
        }
    }

    private static String presenceTest(List<String> names, Map<String, String> words,
                                       Map<String, Long> masks, boolean all) {
        Map<String, Long> grouped = new LinkedHashMap<>();
        for (String name : names) grouped.merge(words.get(name), masks.get(name), (a, b) -> a | b);
        StringJoiner terms = new StringJoiner(all ? " && " : " || ");
        for (Map.Entry<String, Long> entry : grouped.entrySet())
            terms.add("(" + entry.getKey() + " & " + entry.getValue() + "L)"
                    + (all ? " == " + entry.getValue() + "L" : " != 0L"));
        return grouped.isEmpty() ? Boolean.toString(all) : "(" + terms + ")";
    }

    /** Preserve each scope's name coverage; materialize a selected member once. */
    private void patternedMember(InputSchemaPlan plan, String key, SchemaEmitter.InstancePath parent) {
        List<SchemaCheck> checks = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        SchemaEmitter.InstancePath member = nodes.instancePath;
        for (SchemaCheck.ObjectCheck object : plan.objects) {
            StringJoiner covered = new StringJoiner(" || ");
            for (String name : object.allowedNames) {
                if (!plan.properties.containsKey(name)) covered.add(key + ".equals(" + stringLiteral(name) + ")");
            }
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (plan.properties.containsKey(property.name)) continue;
                checks.add(property.check);
                conditions.add(key + ".equals(" + stringLiteral(property.name) + ")");
            }
            for (SchemaCheck.PatternProperty pattern : object.patternProperties) {
                String match = locals.newName("matched");
                line("boolean " + match + " = " + nodes.propertyPattern(pattern.expression) + ".find(" + key + ");");
                covered.add(match);
                if (pattern.check.kind != SchemaCheck.Kind.PASS) {
                    checks.add(pattern.check);
                    conditions.add(match);
                }
            }
            String unmatched = covered.length() == 0 ? "true" : "!(" + covered + ")";
            if (object.additionalPropertiesFalse) {
                nodes.instancePath = parent;
                line("if (" + unmatched + ") " + fail(object.additionalPropertiesDiagnostic));
                nodes.instancePath = member;
            } else if (object.additionalPropertiesCheck != null && object.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS) {
                checks.add(object.additionalPropertiesCheck);
                conditions.add(unmatched);
            }
        }
        if (checks.isEmpty()) {
            line("parser.skip();");
            return;
        }
        if (plan.patternedValue != null) {
            open("if (" + conditions.get(0) + ")");
            member(plan.patternedValue, parent);
            close();
            open("else");
            line("parser.skip();");
            close();
            return;
        }
        List<String> selected = new ArrayList<>();
        for (String condition : conditions) {
            String flag = locals.newName("selected");
            line("boolean " + flag + " = " + condition + ";");
            selected.add(flag);
        }
        open("if (" + String.join(" || ", selected) + ")");
        String raw = locals.newName("member");
        line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
        for (int i = 0; i < checks.size(); i++) {
            open("if (" + selected.get(i) + ")");
            append(nodes.emitRoot(checks.get(i), SchemaValue.dynamic(), raw, strict, failure));
            close();
        }
        close();
        open("else");
        line("parser.skip();");
        close();
    }

    // An additional/unevaluatedProperties false assertion belongs to the
    // containing object, even though the selected child consumes the value.
    private void member(InputSchemaPlan plan, SchemaEmitter.InstancePath parent) {
        if (plan != null && plan.check.kind == SchemaCheck.Kind.REJECT
                && plan.check.diagnostic != null
                && ("additionalProperties".equals(plan.check.diagnostic.keyword)
                    || "unevaluatedProperties".equals(plan.check.diagnostic.keyword))) {
            nodes.instancePath = parent;
        }
        consume(plan);
    }

    private void array(InputSchemaPlan plan) {
        line("parser.beginArray();");
        String index = locals.newName("index");
        line("int " + index + " = 0;");
        String matches = plan.contains == null ? null : locals.newName("matches");
        if (matches != null) line("long " + matches + " = 0;");
        open("while (parser.nextElement())");
        for (SchemaCheck.ArrayCheck array : plan.arrays) {
            if (array.maxItems != null) line("if (" + index + " >= " + array.maxItems + ") " + fail(array.maxItemsDiagnostic));
        }
        SchemaEmitter.InstancePath parent = nodes.instancePath;
        nodes.instancePath = nodes.indexPath(index);
        if (plan.prefix.isEmpty()) {
            item(plan.items, plan.contains, matches, plan.containsProjection(plan.items));
        } else {
            open("switch (" + index + ")");
            for (int i = 0; i < plan.prefix.size(); i++) {
                open("case " + i + ":");
                item(plan.prefix.get(i), plan.contains, matches, plan.containsProjection(plan.prefix.get(i)));
                line("break;");
                close();
            }
            open("default:");
            item(plan.items, plan.contains, matches, plan.containsProjection(plan.items));
            close();
            close();
        }
        nodes.instancePath = parent;
        line(index + "++;");
        close();
        for (SchemaCheck.ArrayCheck array : plan.arrays) minimum(index, array.minItems, array.minItemsDiagnostic);
        if (matches != null) {
            if (plan.contains.minContains > 0)
                line("if (" + matches + " < " + plan.contains.minContains + ") " + fail(plan.contains.minContainsDiagnostic));
            if (plan.contains.maxContains != null)
                line("if (" + matches + " > " + plan.contains.maxContains + ") " + fail(plan.contains.maxContainsDiagnostic));
        }
    }

    private void item(InputSchemaPlan item, SchemaCheck.ArrayCheck contains, String matches, InputPredicatePlan projection) {
        if (contains == null) {
            consume(item);
            return;
        }
        SchemaCheck predicate = contains.contains;
        if (InputSchemaPlan.tokenPredicate(predicate)) {
            if (predicate.kind == SchemaCheck.Kind.PASS) line(matches + "++;");
            else if (predicate.kind != SchemaCheck.Kind.REJECT)
                line("if (" + matchesShape(InputSchemaPlan.shapes(predicate), "parser.peek()") + ") " + matches + "++;");
            consume(item);
            return;
        }
        // Nonmatching probes must still consume exactly one element. Once the
        // count is sufficient (without a maximum), only positional checks remain.
        String condition = matchesShape(InputSchemaPlan.candidateShapes(predicate, item), "parser.peek()");
        if (contains.maxContains == null) condition = matches + " < " + contains.minContains + " && (" + condition + ")";
        open("if (" + condition + ")");
        if (projection != null) {
            Map<Probe, String> results = new LinkedHashMap<>();
            for (Probe check : projection.checks) {
                String flag = locals.newName("candidateValid");
                line("boolean " + flag + ";");
                results.put(check, flag);
            }
            project(projection, results);
            line("if (" + results.get(new Probe(predicate, false)) + ") " + matches + "++;");
            if (item != null) line("if (!" + results.get(new Probe(item.check, true)) + ") " + fail(item.check.diagnostic));
        } else {
            String raw = locals.newName("candidate");
            line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
            append(nodes.emitInputMatch(predicate, raw, strict, matches + "++;"));
            if (item != null) append(nodes.emitRoot(item.check, SchemaValue.dynamic(), raw, strict, failure));
        }
        close();
        open("else");
        consume(item);
        close();
    }

    private static String matchesShape(EnumSet<JsonType> shapes, String type) {
        if (shapes.size() == 6) return "true";
        StringJoiner matches = new StringJoiner(" || ");
        for (JsonType shape : shapes) matches.add(type + " == org.sjf4j.JsonType." + shape.name());
        return matches.length() == 0 ? "false" : matches.toString();
    }

    private void minimum(String count, Integer min, SchemaCheck.Diagnostic diagnostic) {
        if (min != null && min > 0) line("if (" + count + " < " + min + ") " + fail(diagnostic));
    }

    private String fail(SchemaCheck.Diagnostic diagnostic) {
        return nodes.fail(failure, diagnostic);
    }

    private void append(List<String> body) {
        for (String statement : body) line(statement);
    }

    private void line(String statement) {
        lines.add(indent + statement);
    }

    private void open(String header) {
        line(header + " {");
        indent += "    ";
    }

    private void close() {
        indent = indent.substring(4);
        line("}");
    }
}
