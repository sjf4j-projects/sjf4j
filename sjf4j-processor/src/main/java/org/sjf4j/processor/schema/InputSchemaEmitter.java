package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.schema.InputPredicatePlan.Probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Owns the emission context, pending-value dispatch and ordinary scalar consumption.
 * Only terminal failures may leave input unread.
 */
final class InputSchemaEmitter {
    final InputSchemaPlan root;
    final SchemaEmitter nodes;
    final NameAllocator locals;
    private final Map<InputSchemaPlan, String> helpers;
    private final Map<InputPredicatePlan, String> projectionHelpers;
    final String strict;
    String failure;
    private final SchemaValue text;
    private final List<String> lines = new ArrayList<>();
    private String indent = "";
    final InputObjectEmitter objects;
    final InputArrayEmitter arrays;
    final InputPredicateEmitter predicates;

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
        this.objects = new InputObjectEmitter(this);
        this.arrays = new InputArrayEmitter(this);
        this.predicates = new InputPredicateEmitter(this, projectionHelpers);
    }

    List<String> emit() {
        consume(root);
        return Collections.unmodifiableList(lines);
    }

    void consume(InputSchemaPlan plan) {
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
            predicates.project(plan.referenceProjection, Collections.singletonMap(new Probe(plan.check, false), verdict));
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
        InputSchemaEmitter emitter = fork(target, "return false;");
        emitter.consumeInline(target);
        emitter.line("return true;");
        addHelper(method, "boolean", emitter);
    }

    InputSchemaEmitter fork(InputSchemaPlan target, String failure) {
        return new InputSchemaEmitter(target, nodes, locals, "strictFormat", failure, text, helpers, projectionHelpers);
    }

    void addHelper(String method, String returnType, InputSchemaEmitter emitter) {
        nodes.generated.addHelper(method, out -> {
            out.beginBlock("private static " + returnType + " " + method
                    + "(org.sjf4j.binding.StreamingParser parser, boolean strictFormat) throws java.io.IOException");
            for (String statement : emitter.lines) out.line(statement);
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
                objects.emit(plan);
                break;
            case ARRAY:
                arrays.emit(plan);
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

    void minimum(String count, Integer min, SchemaCheck.Diagnostic diagnostic) {
        if (min != null && min > 0) line("if (" + count + " < " + min + ") " + fail(diagnostic));
    }

    String fail(SchemaCheck.Diagnostic diagnostic) {
        return nodes.fail(failure, diagnostic);
    }

    void append(List<String> body) {
        for (String statement : body) line(statement);
    }

    void line(String statement) {
        lines.add(indent + statement);
    }

    void open(String header) {
        line(header + " {");
        indent += "    ";
    }

    void close() {
        indent = indent.substring(4);
        line("}");
    }
}
