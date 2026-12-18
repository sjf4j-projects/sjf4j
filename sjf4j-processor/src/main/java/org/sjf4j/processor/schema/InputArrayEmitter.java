package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.processor.schema.InputPredicatePlan.Probe;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/** Emits positional and contains checks for ordinary and projected array consumption. */
final class InputArrayEmitter {
    private final InputSchemaEmitter input;

    InputArrayEmitter(InputSchemaEmitter input) {
        this.input = input;
    }

    Map<Probe, String> project(InputPredicatePlan projection) {
        Map<Probe, String> guards = new LinkedHashMap<>();
        if (projection.arrays.isEmpty()) {
            input.line("parser.skip();");
            return guards;
        }
        Map<Probe, String> valid = new LinkedHashMap<>();
        Map<Probe, String> matches = new LinkedHashMap<>();
        input.line("parser.beginArray();");
        String index = input.locals.newName("index");
        input.line("long " + index + " = 0L;");
        for (Map.Entry<Probe, SchemaCheck.ArrayCheck> entry : projection.arrays.entrySet()) {
            Probe probe = entry.getKey();
            SchemaCheck.ArrayCheck array = entry.getValue();
            String flag = input.locals.newName("arrayValid");
            valid.put(probe, flag);
            input.line("boolean " + flag + " = true;");
            if (array.contains != null) {
                String count = input.locals.newName("containsCount");
                matches.put(probe, count);
                input.line("long " + count + " = 0L;");
            }
        }
        input.open("while (parser.nextElement())");
        int size = projection.positions.size();
        if (size > 1) {
            // The index is long for bounds/counts. Once past the longest
            // prefix, every scope selects its suffix.
            input.open("switch ((int) Math.min(" + index + ", " + (size - 1) + "L))");
            for (int i = 0; i < size; i++) {
                input.open("case " + i + ":");
                projectedElement(projection, projection.positions.get(i), i, valid, matches);
                input.line("break;");
                input.close();
            }
            input.close();
        } else projectedElement(projection, projection.positions.get(0), 0, valid, matches);
        input.line(index + "++;");
        input.close();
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
        Map<Probe, String> flags = input.predicates.declareResults(element, "elementValid");
        input.predicates.project(element, flags);
        for (Map.Entry<Probe, String> entry : valid.entrySet()) {
            SchemaCheck.ArrayCheck array = projection.arrays.get(entry.getKey());
            SchemaCheck item = InputPredicatePlan.itemAt(array, position);
            if (item != null) input.line(entry.getValue() + " &= " + flags.get(new Probe(item, entry.getKey().ordinary)) + ";");
            if (array.contains != null)
                input.line("if (" + flags.get(new Probe(array.contains, false)) + ") " + matches.get(entry.getKey()) + "++;");
        }
    }

    void emit(InputSchemaPlan plan) {
        input.line("parser.beginArray();");
        String index = input.locals.newName("index");
        input.line("int " + index + " = 0;");
        String matches = plan.contains == null ? null : input.locals.newName("matches");
        if (matches != null) input.line("long " + matches + " = 0;");
        input.open("while (parser.nextElement())");
        for (SchemaCheck.ArrayCheck array : plan.arrays) {
            if (array.maxItems != null) input.line("if (" + index + " >= " + array.maxItems + ") " + input.fail(array.maxItemsDiagnostic));
        }
        SchemaEmitter.InstancePath parent = input.nodes.instancePath;
        input.nodes.instancePath = input.nodes.indexPath(index);
        if (plan.prefix.isEmpty()) {
            item(plan.items, plan.contains, matches, plan.containsProjection(plan.items));
        } else {
            input.open("switch (" + index + ")");
            for (int i = 0; i < plan.prefix.size(); i++) {
                input.open("case " + i + ":");
                item(plan.prefix.get(i), plan.contains, matches, plan.containsProjection(plan.prefix.get(i)));
                input.line("break;");
                input.close();
            }
            input.open("default:");
            item(plan.items, plan.contains, matches, plan.containsProjection(plan.items));
            input.close();
            input.close();
        }
        input.nodes.instancePath = parent;
        input.line(index + "++;");
        input.close();
        for (SchemaCheck.ArrayCheck array : plan.arrays) input.minimum(index, array.minItems, array.minItemsDiagnostic);
        if (matches != null) {
            if (plan.contains.minContains > 0)
                input.line("if (" + matches + " < " + plan.contains.minContains + ") " + input.fail(plan.contains.minContainsDiagnostic));
            if (plan.contains.maxContains != null)
                input.line("if (" + matches + " > " + plan.contains.maxContains + ") " + input.fail(plan.contains.maxContainsDiagnostic));
        }
    }

    private void item(InputSchemaPlan item, SchemaCheck.ArrayCheck contains, String matches, InputPredicatePlan projection) {
        if (contains == null) {
            input.consume(item);
            return;
        }
        SchemaCheck predicate = contains.contains;
        if (InputSchemaPlan.tokenPredicate(predicate)) {
            if (predicate.kind == SchemaCheck.Kind.PASS) input.line(matches + "++;");
            else if (predicate.kind != SchemaCheck.Kind.REJECT)
                input.line("if (" + matchesShape(InputSchemaPlan.shapes(predicate), "parser.peek()") + ") " + matches + "++;");
            input.consume(item);
            return;
        }
        // Nonmatching probes must still consume exactly one element. Once the
        // count is sufficient (without a maximum), only positional checks remain.
        String condition = matchesShape(InputSchemaPlan.candidateShapes(predicate, item), "parser.peek()");
        if (contains.maxContains == null) condition = matches + " < " + contains.minContains + " && (" + condition + ")";
        input.open("if (" + condition + ")");
        if (projection != null) {
            Map<Probe, String> results = input.predicates.declareResults(projection, "candidateValid");
            input.predicates.project(projection, results);
            input.line("if (" + results.get(new Probe(predicate, false)) + ") " + matches + "++;");
            if (item != null) input.line("if (!" + results.get(new Probe(item.check, true)) + ") " + input.fail(item.check.diagnostic));
        } else {
            String raw = input.locals.newName("candidate");
            input.line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
            input.append(input.nodes.emitInputMatch(predicate, raw, input.strict, matches + "++;"));
            if (item != null) input.append(input.nodes.emitRoot(item.check, SchemaValue.dynamic(), raw, input.strict, input.failure));
        }
        input.close();
        input.open("else");
        input.consume(item);
        input.close();
    }

    private static String matchesShape(EnumSet<JsonType> shapes, String type) {
        if (shapes.size() == 6) return "true";
        StringJoiner matches = new StringJoiner(" || ");
        for (JsonType shape : shapes) matches.add(type + " == org.sjf4j.JsonType." + shape.name());
        return matches.length() == 0 ? "false" : matches.toString();
    }
}
