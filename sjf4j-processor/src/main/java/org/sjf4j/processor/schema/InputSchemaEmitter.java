package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.NameAllocator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import static org.sjf4j.processor.code.JavaWriter.stringLiteral;

/** Emits one consuming operation per pending value. Only terminal failures may leave input unread. */
final class InputSchemaEmitter {
    private final InputSchemaPlan root;
    private final SchemaEmitter nodes;
    private final NameAllocator locals;
    private final Map<InputSchemaPlan, String> helpers;
    private final String strict;
    private String failure;
    private final SchemaValue text;
    private final List<String> lines = new ArrayList<>();
    private String indent = "";

    InputSchemaEmitter(CompilationContext context, InputSchemaPlan root, SchemaEmitter nodes,
                       NameAllocator locals, String strict, String failure) {
        this(root, nodes, locals, strict, failure,
                SchemaValue.of(context, context.elements.getTypeElement(String.class.getName()).asType()).nonNull(),
                new IdentityHashMap<>());
    }

    private InputSchemaEmitter(InputSchemaPlan root, SchemaEmitter nodes, NameAllocator locals,
                               String strict, String failure, SchemaValue text, Map<InputSchemaPlan, String> helpers) {
        this.root = root;
        this.helpers = helpers;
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
            String method = helpers.get(plan);
            if (method == null) {
                method = nodes.generated.names().helperMethod("validateReference");
                helpers.put(plan, method);
                emitReference(method, plan.target);
            }
            line("if (!" + method + "(parser, " + strict + ")) " + fail(plan.check.diagnostic));
            return;
        }
        if (plan.dispatch != null) {
            dispatch(plan);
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
        if (plan.object != null) checks.add(JsonType.OBJECT);
        if (plan.array != null) checks.add(JsonType.ARRAY);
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

    private void emitReference(String method, InputSchemaPlan target) {
        // Match the node validator's reference-site diagnostic. The helper
        // owns one pending value, never the parser or the document boundary.
        List<String> body = new InputSchemaEmitter(target, nodes, locals, "strictFormat",
                "return false;", text, helpers).emit();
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
        SchemaCheck.ObjectCheck object = plan.object;
        line("parser.beginObject();");
        String count = counter(object.minProperties, object.maxProperties);
        Map<String, String> seen = new LinkedHashMap<>();
        for (SchemaCheck.Required required : object.required) seen.put(required.name, null);
        for (SchemaCheck.DependentRequired dep : object.dependentRequired) {
            seen.put(dep.trigger, null);
            for (String name : dep.dependencies) seen.put(name, null);
        }
        // Allocate bits only for presence-sensitive names, in groups of 64.
        Map<String, String> mark = new LinkedHashMap<>();
        int bit = 0;
        String word = null;
        for (Map.Entry<String, String> entry : seen.entrySet()) {
            if ((bit & 63) == 0) {
                word = locals.newName("present");
                line("long " + word + " = 0L;");
            }
            String mask = (1L << (bit++ & 63)) + "L";
            entry.setValue(word + " & " + mask);
            mark.put(entry.getKey(), word + " |= " + mask + ";");
        }
        String key = locals.newName("name");
        line("String " + key + ";");
        open("while ((" + key + " = parser.nextName()) != null)");
        increment(count, object.maxProperties, object.maxPropertiesDiagnostic);
        SchemaEmitter.InstancePath parent = nodes.instancePath;
        boolean diagnostic = SchemaEmitter.DIAGNOSTIC_FAILURE.equals(failure);
        SchemaEmitter.InstancePath member = nodes.namePath(key, null, diagnostic);
        nodes.instancePath = member;
        if (object.propertyNamesCheck != null) {
            append(nodes.emitRoot(object.propertyNamesCheck, SchemaValue.dynamic(), key, strict,
                    fail(object.propertyNamesDiagnostic)));
        }
        Map<String, InputSchemaPlan> cases = new LinkedHashMap<>(plan.properties);
        if (object.additionalPropertiesFalse || plan.additional != null) {
            for (String name : object.allowedNames) cases.putIfAbsent(name, null);
        }
        for (String name : seen.keySet()) cases.putIfAbsent(name, null);
        if (!cases.isEmpty()) {
            open("switch (" + key + ")");
            for (Map.Entry<String, InputSchemaPlan> entry : cases.entrySet()) {
                String name = entry.getKey();
                open("case " + stringLiteral(name) + ":");
                if (mark.containsKey(name)) line(mark.get(name));
                if (entry.getValue() != null || (plan.pattern == null && object.allowedNames.contains(name))) {
                    nodes.instancePath = parent;
                    nodes.instancePath = nodes.namePath(key, name, diagnostic);
                    consume(entry.getValue());
                    line("continue;");
                    nodes.instancePath = member;
                } else {
                    line("break;");
                }
                close();
            }
            close();
        }
        if (plan.pattern != null) {
            String regex = nodes.propertyPattern(object.patternProperties.get(0).expression);
            open("if (" + regex + ".find(" + key + "))");
            consume(plan.pattern);
            line("continue;");
            close();
            if (!object.allowedNames.isEmpty() && (object.additionalPropertiesFalse || plan.additional != null)) {
                StringJoiner allowed = new StringJoiner(" || ");
                for (String name : object.allowedNames) allowed.add(key + ".equals(" + stringLiteral(name) + ")");
                open("if (" + allowed + ")");
                line("parser.skip();");
                line("continue;");
                close();
            }
        }
        if (object.additionalPropertiesFalse) {
            nodes.instancePath = parent;
            line(fail(object.additionalPropertiesDiagnostic));
        } else {
            consume(plan.additional);
        }
        nodes.instancePath = parent;
        close();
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

    private void array(InputSchemaPlan plan) {
        SchemaCheck.ArrayCheck array = plan.array;
        line("parser.beginArray();");
        String index = locals.newName("index");
        line("int " + index + " = 0;");
        open("while (parser.nextElement())");
        if (array.maxItems != null) line("if (" + index + " >= " + array.maxItems + ") " + fail(array.maxItemsDiagnostic));
        SchemaEmitter.InstancePath parent = nodes.instancePath;
        nodes.instancePath = nodes.indexPath(index);
        if (plan.prefix.isEmpty()) {
            consume(plan.items);
        } else {
            open("switch (" + index + ")");
            for (int i = 0; i < plan.prefix.size(); i++) {
                open("case " + i + ":");
                consume(plan.prefix.get(i));
                line("break;");
                close();
            }
            open("default:");
            consume(plan.items);
            close();
            close();
        }
        nodes.instancePath = parent;
        line(index + "++;");
        close();
        minimum(index, array.minItems, array.minItemsDiagnostic);
    }

    private String counter(Integer min, Integer max) {
        if (min == null && max == null) return null;
        String count = locals.newName("count");
        line("int " + count + " = 0;");
        return count;
    }

    private void increment(String count, Integer max, SchemaCheck.Diagnostic diagnostic) {
        if (count == null) return;
        if (max != null) line("if (" + count + " >= " + max + ") " + fail(diagnostic));
        line(count + "++;");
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
