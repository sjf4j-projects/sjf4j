package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.schema.InputPredicatePlan.Probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Function;

/** Emits complete-consumption projections, independent verdicts and packed recursive helpers. */
final class InputPredicateEmitter {
    private final InputSchemaEmitter input;
    private final Map<InputPredicatePlan, String> helpers;

    InputPredicateEmitter(InputSchemaEmitter input, Map<InputPredicatePlan, String> helpers) {
        this.input = input;
        this.helpers = helpers;
    }

    /** Consume a complete pending value even when every independent result fails. */
    void project(InputPredicatePlan projection, Map<Probe, String> results) {
        if (projection.helper) {
            callProjection(projection, results);
            return;
        }
        projectInline(projection, results);
    }

    Map<Probe, String> declareResults(InputPredicatePlan projection, String name) {
        Map<Probe, String> results = new LinkedHashMap<>();
        for (Probe check : projection.checks) {
            String flag = input.locals.newName(name);
            input.line("boolean " + flag + ";");
            results.put(check, flag);
        }
        return results;
    }

    private void callProjection(InputPredicatePlan projection, Map<Probe, String> results) {
        String method = helpers.get(projection);
        if (method == null) {
            method = input.nodes.generated.names().helperMethod("projectReference");
            // Bind before emitting the body: a child can call this method.
            helpers.put(projection, method);
            emitProjection(method, projection);
        }
        boolean wide = projection.checks.size() > Long.SIZE;
        String mask = input.locals.newName("referenceMask");
        input.line((wide ? "long[] " : "long ") + mask + " = " + method + "(parser, " + input.strict + ");");
        for (int i = 0; i < projection.checks.size(); i++) {
            String flag = results.get(projection.checks.get(i));
            if (flag == null) continue;
            String word = wide ? mask + "[" + (i / Long.SIZE) + "]" : mask;
            input.line(flag + " = (" + word + " & " + (1L << (i % Long.SIZE)) + "L) != 0L;");
        }
    }

    private void emitProjection(String method, InputPredicatePlan projection) {
        InputSchemaEmitter emitter = input.fork(input.root, "throw new IllegalStateException();");
        Map<Probe, String> results = emitter.predicates.declareResults(projection, "projectedValid");
        emitter.predicates.projectInline(projection, results);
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
        input.addHelper(method, wide ? "long[]" : "long", emitter);
    }

    private void projectInline(InputPredicatePlan projection, Map<Probe, String> results) {
        if (results.isEmpty()) {
            input.line("parser.skip();");
            return;
        }
        if (projection.structural()) {
            String shape = input.locals.newName("type");
            input.line("org.sjf4j.JsonType " + shape + " = parser.peek();");
            input.open("if (" + shape + " == org.sjf4j.JsonType.OBJECT)");
            Map<Probe, String> guards = new LinkedHashMap<>();
            if (projection.objects.isEmpty()) input.line("parser.skip();");
            else {
                Map<ObjectPredicate, String> objectResults = new LinkedHashMap<>();
                for (Map.Entry<Probe, ObjectPredicate> entry : projection.objects.entrySet()) {
                    String flag = input.locals.newName("objectValid");
                    input.line("boolean " + flag + ";");
                    objectResults.put(entry.getValue(), flag);
                    guards.put(entry.getKey(), flag);
                }
                input.objects.emit(null, new ArrayList<>(projection.objects.values()), projection.members, projection.selectors, objectResults);
            }
            projectResults(results, JsonType.OBJECT, null, guards);
            input.close();
            input.open("else if (" + shape + " == org.sjf4j.JsonType.ARRAY)");
            guards = input.arrays.project(projection);
            projectResults(results, JsonType.ARRAY, null, guards);
            input.close();
            input.open("else");
        }
        String raw = input.locals.newName("candidate");
        input.line("Object " + raw + ";");
        readObserved(raw, false);
        projectResults(results, null, raw, Collections.emptyMap());
        if (projection.structural()) input.close();
    }

    private void projectResults(Map<Probe, String> results, JsonType shape, String raw,
                                Map<Probe, String> guards) {
        Map<String, String> assignments = new LinkedHashMap<>();
        for (Map.Entry<Probe, String> entry : results.entrySet()) {
            String test = projectionVerdict(entry.getKey(), shape,
                    check -> input.nodes.inputPredicate(check, raw, input.strict), guards);
            assignments.put(entry.getValue(), test);
        }
        input.append(input.nodes.inputPredicateSetup());
        for (Map.Entry<String, String> entry : assignments.entrySet())
            input.line(entry.getKey() + " = " + entry.getValue() + ";");
    }

    /** A null shape denotes a scalar already read by the caller. */
    private static String projectionVerdict(Probe probe, JsonType shape, Function<SchemaCheck, String> scalar,
                                            Map<Probe, String> guards) {
        SchemaCheck check = probe == null ? null : probe.check;
        if (check == null || check.kind == SchemaCheck.Kind.PASS) return "true";
        if (check.kind == SchemaCheck.Kind.REJECT) return "false";
        if (shape == null && InputPredicatePlan.scalarOrShape(check)) return scalar.apply(check);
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
                return "!(" + projectionVerdict(new Probe(SchemaCheck.logicalChildren(check).get(0), false), shape, scalar, guards) + ")";
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck c = (SchemaCheck.ConditionalCheck) check;
                return "(" + projectionVerdict(new Probe(c.condition, false), shape, scalar, guards) + " ? "
                        + projectionVerdict(c.thenCheck == null ? null : new Probe(c.thenCheck, false), shape, scalar, guards) + " : "
                        + projectionVerdict(c.elseCheck == null ? null : new Probe(c.elseCheck, false), shape, scalar, guards) + ")";
            default:
                boolean one = check.kind == SchemaCheck.Kind.GENERIC_ONE_OF;
                boolean any = check.kind == SchemaCheck.Kind.ANY_OF;
                StringJoiner terms = new StringJoiner(one ? " + " : any ? " || " : " && ");
                for (SchemaCheck child : SchemaCheck.logicalChildren(check)) {
                    String term = projectionVerdict(new Probe(child, probe.ordinary), shape, scalar, guards);
                    terms.add(one ? "(" + term + " ? 1 : 0)" : term);
                }
                if (terms.length() == 0) return Boolean.toString(!one && !any);
                return "(" + terms + (one ? " == 1" : "") + ")";
        }
    }

    /** Read the member once. Shape-only checks do not inspect container contents. */
    void readObserved(String raw, boolean structural) {
        input.open("switch (parser.peek())");
        input.line("case STRING: " + raw + " = parser.readString(); break;");
        input.line("case NUMBER: " + raw + " = parser.readNumberExact(); break;");
        input.line("case BOOLEAN: " + raw + " = parser.readBooleanValue(); break;");
        input.line("case NULL: parser.readIfNull(); " + raw + " = null; break;");
        if (structural) {
            input.line("case OBJECT:");
            input.line("case ARRAY: " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS); break;");
        } else {
            input.line("case OBJECT: parser.skip(); " + raw + " = java.util.Collections.emptyMap(); break;");
            input.line("case ARRAY: parser.skip(); " + raw + " = java.util.Collections.emptyList(); break;");
        }
        input.line("default: throw new IllegalStateException(\"Unexpected JSON member token\");");
        input.close();
    }
}
