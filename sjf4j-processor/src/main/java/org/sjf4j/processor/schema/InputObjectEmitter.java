package org.sjf4j.processor.schema;

import org.sjf4j.processor.schema.InputPredicatePlan.Probe;
import org.sjf4j.processor.schema.InputSelectorPlan.Scope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import static org.sjf4j.processor.code.JavaWriter.stringLiteral;

/** Emits object traversal, presence tracking and scoped member verdicts for both consumption modes. */
final class InputObjectEmitter {
    private final InputSchemaEmitter input;

    InputObjectEmitter(InputSchemaEmitter input) {
        this.input = input;
    }

    void emit(InputSchemaPlan plan) {
        emit(plan, plan.predicates, plan.projections, plan.selectors, null);
    }

    /** The projected form consumes the same object but assigns independent
     * results instead of failing the enclosing method. */
    void emit(InputSchemaPlan plan, List<ObjectPredicate> predicates,
              Map<String, InputPredicatePlan> projections, InputSelectorPlan selectors, Map<ObjectPredicate, String> results) {
        List<SchemaCheck.ObjectCheck> objects = plan == null ? Collections.emptyList() : plan.objects;
        SchemaCheck.ObjectCheck first = objects.isEmpty() ? null : objects.get(0);
        input.line("parser.beginObject();");
        boolean counted = objects.stream().anyMatch(object -> object.minProperties != null || object.maxProperties != null);
        String count = counted ? input.locals.newName("count") : null;
        if (count != null) input.line("int " + count + " = 0;");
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
                if (selectors == null && !projections.containsKey(property.name) && !InputPredicatePlan.scalarOrShape(property.check)) {
                    deferred.putIfAbsent(property.name, null);
                    seen.putIfAbsent(property.name, null);
                }
            }
        }
        Presence presence = new Presence(input, seen);
        if (selectors != null) {
            selectorObject(selectors, objects, predicates, results, count, presence);
            return;
        }
        Map<String, String> patternSeen = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (String pattern : predicate.patterns) {
                if (patternSeen.containsKey(pattern)) continue;
                String flag = input.locals.newName("patternPresent");
                patternSeen.put(pattern, flag);
                input.line("boolean " + flag + " = false;");
            }
        }
        Map<SchemaCheck.ObjectCheck, String> closed = new LinkedHashMap<>();
        Map<String, String> closedPatterns = new LinkedHashMap<>();
        for (ObjectPredicate predicate : predicates) {
            for (SchemaCheck.ObjectCheck scope : predicate.closed) {
                if (closed.containsKey(scope)) continue;
                String flag = input.locals.newName("closedValid");
                closed.put(scope, flag);
                for (SchemaCheck.PatternProperty pattern : scope.patternProperties)
                    closedPatterns.computeIfAbsent(pattern.expression, input.nodes::propertyPattern);
                input.line("boolean " + flag + " = true;");
            }
        }
        for (Map.Entry<String, String> entry : deferred.entrySet()) {
            String raw = input.locals.newName("member");
            entry.setValue(raw);
            input.line("Object " + raw + " = null;");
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
                    String flag = input.locals.newName("memberValid");
                    outcomes.put(property, flag);
                    // properties applies only when present; missing is successful.
                    input.line("boolean " + flag + " = true;");
                }
            }
        }
        String key = openMembers(objects, count);
        for (Map.Entry<String, String> entry : patternSeen.entrySet()) {
            String flag = entry.getValue();
            input.line("if (!" + flag + " && " + input.nodes.propertyPattern(entry.getKey()) + ".find(" + key + ")) " + flag + " = true;");
        }
        SchemaEmitter.InstancePath parent = input.nodes.instancePath;
        boolean diagnostic = SchemaEmitter.DIAGNOSTIC_FAILURE.equals(input.failure);
        SchemaEmitter.InstancePath member = input.nodes.namePath(key, null, diagnostic);
        input.nodes.instancePath = member;
        propertyNames(objects, key);
        Map<String, InputSchemaPlan> cases = plan == null ? new LinkedHashMap<>() : new LinkedHashMap<>(plan.properties);
        if (plan != null && plan.pattern != null && (first.additionalPropertiesFalse || plan.additional != null)) {
            for (String name : first.allowedNames) cases.putIfAbsent(name, null);
        }
        for (String name : seen.keySet()) cases.putIfAbsent(name, null);
        for (String name : observed.keySet()) cases.putIfAbsent(name, null);
        for (SchemaCheck.ObjectCheck scope : closed.keySet())
            for (String name : scope.allowedNames) cases.putIfAbsent(name, null);
        if (!cases.isEmpty()) {
            input.open("switch (" + key + ")");
            for (Map.Entry<String, InputSchemaPlan> entry : cases.entrySet()) {
                String name = entry.getKey();
                input.open("case " + stringLiteral(name) + ":");
                if (presence.mark.containsKey(name)) input.line(presence.mark.get(name));
                closedName(closed, closedPatterns, key, name);
                if (observed.containsKey(name)) {
                    InputSchemaPlan ordinary = plan == null ? null : plan.observedMember(name);
                    InputPredicatePlan projection = projections.get(name);
                    if (projection != null) {
                        projectedMember(projection, ordinary, observed.get(name), outcomes);
                    } else if (deferred.containsKey(name)) {
                        String raw = deferred.get(name);
                        boolean structural = observed.get(name).stream()
                                .anyMatch(property -> !InputPredicatePlan.scalarOrShape(property.check, true));
                        input.predicates.readObserved(raw, structural);
                        if (ordinary != null)
                            input.append(input.nodes.emitRoot(ordinary.check, SchemaValue.dynamic(), raw, input.strict, input.failure));
                    } else observedMember(ordinary, observed.get(name), outcomes);
                    input.line("continue;");
                } else if (entry.getValue() != null || (plan != null && plan.pattern == null && plan.properties.containsKey(name))) {
                    input.nodes.instancePath = parent;
                    input.nodes.instancePath = input.nodes.namePath(key, name, diagnostic);
                    member(entry.getValue(), parent);
                    input.line("continue;");
                    input.nodes.instancePath = member;
                } else {
                    input.line("break;");
                }
                input.close();
            }
            if (!closed.isEmpty()) {
                input.open("default:");
                closedName(closed, closedPatterns, key, null);
                input.line("break;");
                input.close();
            }
            input.close();
        } else closedName(closed, closedPatterns, key, null);
        if (plan == null) {
            input.line("parser.skip();");
        } else if (plan.patternMembers) {
            patternedMember(plan, key, parent);
        } else {
            if (plan.pattern != null) {
                String regex = input.nodes.propertyPattern(first.patternProperties.get(0).expression);
                input.open("if (" + regex + ".find(" + key + "))");
                input.consume(plan.pattern);
                input.line("continue;");
                input.close();
                if (!first.allowedNames.isEmpty() && (first.additionalPropertiesFalse || plan.additional != null)) {
                    StringJoiner allowed = new StringJoiner(" || ");
                    for (String name : first.allowedNames) allowed.add(key + ".equals(" + stringLiteral(name) + ")");
                    input.open("if (" + allowed + ")");
                    input.line("parser.skip();");
                    input.line("continue;");
                    input.close();
                }
            }
            if (plan.pattern != null && first.additionalPropertiesFalse) {
                input.nodes.instancePath = parent;
                input.line(input.fail(first.additionalPropertiesDiagnostic));
            } else {
                member(plan.additional, parent);
            }
        }
        input.nodes.instancePath = parent;
        input.close();
        objectRequirements(objects, count, seen);
        for (Map.Entry<String, String> entry : deferred.entrySet()) {
            String name = entry.getKey();
            for (SchemaCheck.PropertyCheck property : observed.get(name)) {
                String test = input.nodes.inputPredicate(property.check, entry.getValue(), input.strict);
                outcomes.put(property, "((" + seen.get(name) + ") == 0 || " + test + ")");
            }
        }
        input.append(input.nodes.inputPredicateSetup());
        for (ObjectPredicate predicate : predicates) {
            String test = predicate.test(true, names -> presence.test(names, true),
                    names -> presence.test(names, false), patternSeen::get, outcomes::get, closed::get,
                    predicate.values.stream().anyMatch(property -> deferred.containsKey(property.name))
                            ? this::countMatches : null);
            if (results != null) input.line(results.get(predicate) + " = " + test + ";");
            else if (!"true".equals(test)) input.line("if (!(" + test + ")) " + input.fail(predicate.check.diagnostic));
        }
    }

    private String openMembers(List<SchemaCheck.ObjectCheck> objects, String count) {
        String key = input.locals.newName("name");
        input.line("String " + key + ";");
        input.open("while ((" + key + " = parser.nextName()) != null)");
        for (SchemaCheck.ObjectCheck object : objects) {
            if (object.maxProperties != null)
                input.line("if (" + count + " >= " + object.maxProperties + ") " + input.fail(object.maxPropertiesDiagnostic));
        }
        if (count != null) input.line(count + "++;");
        return key;
    }

    private void propertyNames(List<SchemaCheck.ObjectCheck> objects, String key) {
        for (SchemaCheck.ObjectCheck object : objects) {
            if (object.propertyNamesCheck != null) {
                input.append(input.nodes.emitRoot(object.propertyNamesCheck, SchemaValue.dynamic(), key, input.strict,
                        input.fail(object.propertyNamesDiagnostic)));
            }
        }
    }

    private void objectRequirements(List<SchemaCheck.ObjectCheck> objects, String count, Map<String, String> seen) {
        for (SchemaCheck.ObjectCheck object : objects) {
            input.minimum(count, object.minProperties, object.minPropertiesDiagnostic);
            for (SchemaCheck.Required required : object.required) {
                input.line("if ((" + seen.get(required.name) + ") == 0) " + input.fail(object.requiredDiagnostic));
            }
            for (SchemaCheck.DependentRequired dep : object.dependentRequired) {
                if (dep.dependencies.isEmpty()) continue;
                StringJoiner missing = new StringJoiner(" || ");
                for (String name : dep.dependencies) missing.add("(" + seen.get(name) + ") == 0");
                input.line("if ((" + seen.get(dep.trigger) + ") != 0 && (" + missing + ")) " + input.fail(dep.diagnostic));
            }
        }
    }

    /**
     * Selector conditions belong to their original object scope, but all
     * selected value predicates share the same consuming projection.
     */
    private void selectorObject(InputSelectorPlan selectors, List<SchemaCheck.ObjectCheck> ordinary,
                                List<ObjectPredicate> predicates, Map<ObjectPredicate, String> results,
                                String count, Presence presence) {
        Map<Scope, String> invalid = new LinkedHashMap<>();
        Map<Scope, String> ordinaryValid = new LinkedHashMap<>();
        for (Scope scope : selectors.scopes) {
            if (scope.ordinary && ordinary.contains(scope.check)) continue;
            if (scope.ordinary) {
                String flag = input.locals.newName("ordinaryValid");
                ordinaryValid.put(scope, flag);
                input.line("boolean " + flag + " = true;");
                continue;
            }
            String flag = input.locals.newName("invalidNames");
            invalid.put(scope, flag);
            // No map of member values and no per-name state on the success
            // path. Only failing names need tracking for last-value semantics.
            input.line("java.util.Set<String> " + flag + " = null;");
        }
        String key = openMembers(ordinary, count);
        SchemaEmitter.InstancePath parent = input.nodes.instancePath;
        propertyNames(ordinary, key);
        Map<String, String> patterns = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (Scope binding : selectors.scopes) {
            SchemaCheck.ObjectCheck scope = binding.check;
            for (String name : scope.allowedNames) {
                if (names.containsKey(name)) continue;
                String flag = input.locals.newName("named");
                names.put(name, flag);
                input.line("boolean " + flag + " = false;");
            }
            for (SchemaCheck.PatternProperty pattern : scope.patternProperties) {
                if (patterns.containsKey(pattern.expression)) continue;
                String flag = input.locals.newName("matched");
                patterns.put(pattern.expression, flag);
                input.line("boolean " + flag + " = " + input.nodes.propertyPattern(pattern.expression) + ".find(" + key + ");");
            }
        }
        Set<String> namedCases = new LinkedHashSet<>(names.keySet());
        namedCases.addAll(presence.mark.keySet());
        if (!namedCases.isEmpty()) {
            input.open("switch (" + key + ")");
            for (String name : namedCases) {
                input.open("case " + stringLiteral(name) + ":");
                if (names.containsKey(name)) input.line(names.get(name) + " = true;");
                if (presence.mark.containsKey(name)) input.line(presence.mark.get(name));
                input.line("break;");
                input.close();
            }
            input.close();
        }
        Map<Probe, String> flags = input.predicates.declareResults(selectors.value, "selectedValid");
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
        if (selections.isEmpty()) input.line("parser.skip();");
        else if (selections.contains("true")) input.predicates.project(selectors.value, flags);
        else {
            input.open("if (" + String.join(" || ", selections) + ")");
            input.predicates.project(selectors.value, flags);
            input.close();
            input.open("else");
            input.line("parser.skip();");
            // No value check is selected; definite assignment only.
            for (String flag : flags.values()) input.line(flag + " = true;");
            input.close();
        }
        for (Map.Entry<Scope, String> entry : verdicts.entrySet()) {
            String test = entry.getValue();
            if ("true".equals(test)) continue;
            String flag = invalid.get(entry.getKey());
            if (ordinaryValid.containsKey(entry.getKey())) {
                input.line(ordinaryValid.get(entry.getKey()) + " &= (" + test + ");");
            } else if (flag == null) {
                input.line("if (!(" + test + ")) " + input.fail(entry.getKey().check.diagnostic));
            } else {
                input.open("if (!(" + test + "))");
                input.line("if (" + flag + " == null) " + flag + " = new java.util.HashSet<>();");
                input.line(flag + ".add(" + key + ");");
                input.close();
                input.line("else if (" + flag + " != null) " + flag + ".remove(" + key + ");");
            }
        }
        input.nodes.instancePath = parent;
        input.close();
        objectRequirements(ordinary, count, presence.seen);
        for (ObjectPredicate predicate : predicates) {
            String test = predicate.test(true, namesList -> presence.test(namesList, true),
                    namesList -> presence.test(namesList, false), null, null, null, null,
                    scope -> {
                        Scope binding = selectors.scope(predicate, scope);
                        if (ordinaryValid.containsKey(binding)) return ordinaryValid.get(binding);
                        String flag = invalid.get(binding);
                        return flag == null ? "true" : "(" + flag + " == null || " + flag + ".isEmpty())";
                    });
            if (results != null) input.line(results.get(predicate) + " = " + test + ";");
            else if (!"true".equals(test)) input.line("if (!(" + test + ")) " + input.fail(predicate.check.diagnostic));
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
            String flag = input.locals.newName("ordinaryValid");
            input.line("boolean " + flag + ";");
            flags.put(new Probe(ordinary.check, true), flag);
        }
        input.predicates.project(projection, flags);
        if (ordinary != null) input.line("if (!" + flags.get(new Probe(ordinary.check, true)) + ") " + input.fail(ordinary.check.diagnostic));
        for (SchemaCheck.PropertyCheck test : tests) {
            String flag = outcomes.get(test), shared = flags.get(new Probe(test.check, false));
            if (!flag.equals(shared)) input.line(flag + " = " + shared + ";");
        }
    }

    /** Stop a deferred oneOf as soon as two branches have succeeded. */
    private String countMatches(List<String> terms) {
        String counter = input.locals.newName("matchCount");
        input.line("int " + counter + " = 0;");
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
            if (patterns.length() == 0) input.line(flag + " = false;");
            else input.line("if (" + flag + " && !(" + patterns + ")) " + flag + " = false;");
        }
    }

    private void observedMember(InputSchemaPlan ordinary, List<SchemaCheck.PropertyCheck> tests,
                                Map<SchemaCheck.PropertyCheck, String> outcomes) {
        String raw = input.locals.newName("member");
        input.line("Object " + raw + ";");
        input.predicates.readObserved(raw, false);
        if (ordinary != null) input.append(input.nodes.emitRoot(ordinary.check, SchemaValue.dynamic(), raw, input.strict, input.failure));
        for (SchemaCheck.PropertyCheck test : tests) {
            String flag = outcomes.get(test);
            String label = input.locals.newName("memberPredicate");
            input.line(flag + " = true;");
            input.open(label + ":");
            input.append(input.nodes.emitRoot(test.check, SchemaValue.dynamic(), raw, input.strict,
                    "{ " + flag + " = false; break " + label + "; }"));
            input.close();
        }
    }

    /** The generated presence bits and expressions for one object traversal. */
    private static final class Presence {
        final Map<String, String> seen;
        final Map<String, String> mark = new LinkedHashMap<>();
        private final Map<String, String> words = new LinkedHashMap<>();
        private final Map<String, Long> masks = new LinkedHashMap<>();

        Presence(InputSchemaEmitter input, Map<String, String> seen) {
            this.seen = seen;
            // Allocate bits only for presence-sensitive names, in groups of 64.
            int bit = 0;
            String word = null;
            for (Map.Entry<String, String> entry : seen.entrySet()) {
                if ((bit & 63) == 0) {
                    word = input.locals.newName("present");
                    input.line("long " + word + " = 0L;");
                }
                long bits = 1L << (bit++ & 63);
                words.put(entry.getKey(), word);
                masks.put(entry.getKey(), bits);
                String mask = bits + "L";
                entry.setValue(word + " & " + mask);
                mark.put(entry.getKey(), word + " |= " + mask + ";");
            }
        }

        String test(List<String> names, boolean all) {
            Map<String, Long> grouped = new LinkedHashMap<>();
            for (String name : names) grouped.merge(words.get(name), masks.get(name), (a, b) -> a | b);
            StringJoiner terms = new StringJoiner(all ? " && " : " || ");
            for (Map.Entry<String, Long> entry : grouped.entrySet())
                terms.add("(" + entry.getKey() + " & " + entry.getValue() + "L)"
                        + (all ? " == " + entry.getValue() + "L" : " != 0L"));
            return grouped.isEmpty() ? Boolean.toString(all) : "(" + terms + ")";
        }
    }

    /** Preserve each scope's name coverage; materialize a selected member once. */
    private void patternedMember(InputSchemaPlan plan, String key, SchemaEmitter.InstancePath parent) {
        List<SchemaCheck> checks = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        Map<String, String> named = new LinkedHashMap<>();
        SchemaEmitter.InstancePath member = input.nodes.instancePath;
        for (SchemaCheck.ObjectCheck object : plan.objects) {
            for (String name : object.allowedNames) {
                if (!plan.properties.containsKey(name)) named.computeIfAbsent(name, ignored -> input.locals.newName("named"));
            }
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (!plan.properties.containsKey(property.name))
                    named.computeIfAbsent(property.name, ignored -> input.locals.newName("named"));
            }
        }
        if (!named.isEmpty()) {
            for (String flag : named.values()) input.line("boolean " + flag + " = false;");
            input.open("switch (" + key + ")");
            for (Map.Entry<String, String> entry : named.entrySet()) {
                input.open("case " + stringLiteral(entry.getKey()) + ":");
                input.line(entry.getValue() + " = true;");
                input.line("break;");
                input.close();
            }
            input.close();
        }
        for (SchemaCheck.ObjectCheck object : plan.objects) {
            StringJoiner covered = new StringJoiner(" || ");
            for (String name : object.allowedNames) {
                String flag = named.get(name);
                if (flag != null) covered.add(flag);
            }
            for (SchemaCheck.PropertyCheck property : object.properties) {
                if (plan.properties.containsKey(property.name)) continue;
                checks.add(property.check);
                conditions.add(named.get(property.name));
            }
            for (SchemaCheck.PatternProperty pattern : object.patternProperties) {
                String match = input.locals.newName("matched");
                input.line("boolean " + match + " = " + input.nodes.propertyPattern(pattern.expression) + ".find(" + key + ");");
                covered.add(match);
                if (pattern.check.kind != SchemaCheck.Kind.PASS) {
                    checks.add(pattern.check);
                    conditions.add(match);
                }
            }
            String unmatched = covered.length() == 0 ? "true" : "!(" + covered + ")";
            if (object.additionalPropertiesFalse) {
                input.nodes.instancePath = parent;
                input.line("if (" + unmatched + ") " + input.fail(object.additionalPropertiesDiagnostic));
                input.nodes.instancePath = member;
            } else if (object.additionalPropertiesCheck != null && object.additionalPropertiesCheck.kind != SchemaCheck.Kind.PASS) {
                checks.add(object.additionalPropertiesCheck);
                conditions.add(unmatched);
            }
        }
        if (checks.isEmpty()) {
            input.line("parser.skip();");
            return;
        }
        if (plan.patternedValue != null) {
            input.open("if (" + conditions.get(0) + ")");
            member(plan.patternedValue, parent);
            input.close();
            input.open("else");
            input.line("parser.skip();");
            input.close();
            return;
        }
        // Name and pattern conditions are already computed once for this
        // member. Reuse those predicates instead of copying them into another
        // boolean for every selected schema check.
        List<String> selected = conditions;
        input.open("if (" + String.join(" || ", selected) + ")");
        String raw = input.locals.newName("member");
        input.line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
        for (int i = 0; i < checks.size(); i++) {
            input.open("if (" + selected.get(i) + ")");
            input.append(input.nodes.emitRoot(checks.get(i), SchemaValue.dynamic(), raw, input.strict, input.failure));
            input.close();
        }
        input.close();
        input.open("else");
        input.line("parser.skip();");
        input.close();
    }

    // An additional/unevaluatedProperties false assertion belongs to the
    // containing object, even though the selected child consumes the value.
    private void member(InputSchemaPlan plan, SchemaEmitter.InstancePath parent) {
        if (plan != null && plan.check.kind == SchemaCheck.Kind.REJECT
                && plan.check.diagnostic != null
                && ("additionalProperties".equals(plan.check.diagnostic.keyword)
                    || "unevaluatedProperties".equals(plan.check.diagnostic.keyword))) {
            input.nodes.instancePath = parent;
        }
        input.consume(plan);
    }
}
