package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A closed object may omit unconstrained extension keys without changing any
 * assertion. Only literal anchored prefixes are elided, and only when all
 * same-instance observers and evaluated-property coverage are understood.
 */
final class ModelExtensions {
    final Set<String> prefixes = new LinkedHashSet<>();
    private final Set<String> observed = new LinkedHashSet<>();
    final Map<String, SchemaPlan> named = new LinkedHashMap<>();
    private final Set<String> absencePatterns = new LinkedHashSet<>();
    private boolean nonempty;
    private boolean minimumOne;
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<SchemaPlan> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    Evaluator.PropertiesEvaluator owner;
    SchemaPlan value;
    private String valuePattern;
    private boolean closed;

    static ModelExtensions inspect(ModelScope scope) {
        if (scope.op != ModelScope.Op.PLAN) return null;
        ModelExtensions result = new ModelExtensions();
        if (!result.visit(scope.plan, true) || !result.closed || result.prefixes.isEmpty()) return null;
        if (result.minimumOne && !result.nonempty) return null;
        if (result.value == null && !result.absencePatterns.isEmpty()) return null;
        if (result.value != null) {
            SchemaPlan target = ModelPlanner.staticTarget(result.value);
            if (target == null) return null;
            for (SchemaPlan named : result.named.values())
                if (ModelPlanner.staticTarget(named) != target) return null;
        }
        for (String prefix : result.prefixes) {
            if (result.valuePattern != null && !disjoint(result.valuePattern, prefix)) return null;
            for (String pattern : result.absencePatterns)
                if (!disjoint(pattern, prefix)) return null;
            for (String name : result.observed)
                if (name.startsWith(prefix)) return null;
            for (String name : result.named.keySet())
                if (name.startsWith(prefix)) return null;
        }
        return result;
    }

    private boolean visit(SchemaPlan plan, boolean root) {
        if (plan == null) return false;
        if (plan.schema() instanceof BooleanSchema) return ((BooleanSchema) plan.schema()).booleanValue();
        if (visited.contains(plan)) return true;
        if (!active.add(plan)) return false;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) {
                if (!visit(((Evaluator.RefEvaluator) evaluator).target(), false)) return false;
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                for (SchemaPlan branch : ((Evaluator.AllOfEvaluator) evaluator).plans())
                    if (!visit(branch, false)) return false;
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                for (SchemaPlan branch : ((Evaluator.AnyOfEvaluator) evaluator).plans())
                    if (!requiredOnly(branch)) return false;
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                for (SchemaPlan branch : ((Evaluator.OneOfEvaluator) evaluator).plans())
                    if (!requiredOnly(branch)) return false;
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) evaluator;
                // Additional assertions can observe otherwise ignored names or
                // establish coverage beyond the known patterns.
                if (properties.additionalPropertiesPlan() != null) return false;
                for (Map.Entry<String, SchemaPlan> property : properties.properties().entrySet()) {
                    SchemaPlan previous = named.putIfAbsent(property.getKey(), property.getValue());
                    if (previous != null && ModelPlanner.staticTarget(previous)
                            != ModelPlanner.staticTarget(property.getValue())) return false;
                }
                for (Map.Entry<String, SchemaPlan> pattern : properties.patternProperties().entrySet()) {
                    if (pattern.getValue().schema() instanceof BooleanSchema) {
                        String prefix = literalPrefix(pattern.getKey());
                        if (prefix == null || !((BooleanSchema) pattern.getValue().schema()).booleanValue()) return false;
                        prefixes.add(prefix);
                    } else {
                        if (value != null) return false;
                        owner = properties;
                        value = pattern.getValue();
                        valuePattern = pattern.getKey();
                    }
                }
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
                SchemaPlan restriction = unevaluated.unevaluatedPropertiesPlan();
                // Only a local closing assertion can prove that other keys
                // are inadmissible. A sibling closure may reject extensions.
                if (!root || restriction == null || !(restriction.schema() instanceof BooleanSchema)
                        || ((BooleanSchema) restriction.schema()).booleanValue()) return false;
                closed = true;
            } else if (evaluator instanceof Evaluator.RequiredEvaluator) {
                Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) evaluator;
                observe(required);
                nonempty |= required.required().length != 0;
            } else if (evaluator instanceof Evaluator.ObjectEvaluator) {
                Evaluator.ObjectEvaluator size = (Evaluator.ObjectEvaluator) evaluator;
                if (size.maxProperties() >= 0 || size.minProperties() > 1) return false;
                minimumOne |= size.minProperties() == 1;
            } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                if (!absenceGuard((Evaluator.IfThenElseEvaluator) evaluator)) return false;
            } else if (!(evaluator instanceof Evaluator.TypeEvaluator)) {
                return false;
            }
        }
        active.remove(plan);
        visited.add(plan);
        return true;
    }

    /**
     * If no key matches a pattern, require a named key instead. Either
     * path guarantees a retained key, provided neither selector can see an
     * ignored prefix. A successful false-pattern test contributes no coverage.
     */
    private boolean absenceGuard(Evaluator.IfThenElseEvaluator condition) {
        SchemaPlan test = condition.ifPlan();
        SchemaPlan then = condition.thenPlan();
        if (test == null || then == null || condition.elsePlan() != null
                || test.evaluators().length != 1 || then.evaluators().length != 1
                || !(test.evaluators()[0] instanceof Evaluator.PropertiesEvaluator)
                || !(then.evaluators()[0] instanceof Evaluator.RequiredEvaluator)) return false;
        Evaluator.PropertiesEvaluator props = (Evaluator.PropertiesEvaluator) test.evaluators()[0];
        if (!props.properties().isEmpty() || props.additionalPropertiesPlan() != null
                || props.patternProperties().size() != 1) return false;
        Map.Entry<String, SchemaPlan> entry = props.patternProperties().entrySet().iterator().next();
        if (!(entry.getValue().schema() instanceof BooleanSchema)
                || ((BooleanSchema) entry.getValue().schema()).booleanValue()) return false;
        Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) then.evaluators()[0];
        if (required.required().length == 0) return false;
        observe(required);
        absencePatterns.add(entry.getKey());
        nonempty = true;
        return true;
    }

    /**
     * Prove a mandatory first ASCII character class excludes a literal
     * prefix. Reject escapes, inline flags, top-level alternatives and
     * quantifiers on the first class rather than attempting regex algebra.
     */
    static boolean disjoint(String expression, String prefix) {
        String literal = literalPrefix(expression);
        if (literal != null) return !prefix.startsWith(literal) && !literal.startsWith(prefix);
        if (!expression.startsWith("^[") || prefix.isEmpty()) return false;
        int end = expression.indexOf(']', 2);
        if (end < 3) return false;
        char first = prefix.charAt(0);
        for (int i = 2; i < end; i++) {
            char low = expression.charAt(i), high = low;
            if (!asciiAlnum(low)) return false;
            if (i + 2 < end && expression.charAt(i + 1) == '-') {
                high = expression.charAt(i + 2);
                if (!asciiAlnum(high) || high < low) return false;
                i += 2;
            }
            if (first >= low && first <= high) return false;
        }
        int start = end + 1;
        if (start < expression.length()) {
            char next = expression.charAt(start);
            if (next == '*' || next == '+' || next == '?' || next == '{') return false;
        }
        int depth = 0;
        boolean inClass = false;
        for (int i = start; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '\\') return false;
            if (inClass) {
                if (c == '[') return false;
                if (c == ']') inClass = false;
            } else if (c == '[') inClass = true;
            else if (c == '(') {
                if (i + 1 < expression.length() && expression.charAt(i + 1) == '?') {
                    if (!expression.startsWith("(?:", i)) return false;
                    i += 2;
                }
                depth++;
            } else if (c == ')') {
                if (--depth < 0) return false;
            } else if (c == '|' && depth == 0) return false;
        }
        return depth == 0 && !inClass;
    }

    private static boolean asciiAlnum(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
    }

    /** Name-only alternatives neither observe extension values nor add coverage. */
    private boolean requiredOnly(SchemaPlan plan) {
        if (plan.schema() instanceof BooleanSchema) return true;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RequiredEvaluator) observe((Evaluator.RequiredEvaluator) evaluator);
            else if (!(evaluator instanceof Evaluator.TypeEvaluator)) return false;
        }
        return true;
    }

    private void observe(Evaluator.RequiredEvaluator required) {
        Collections.addAll(observed, required.required());
        required.dependentRequired().forEach((name, dependencies) -> {
            observed.add(name);
            Collections.addAll(observed, dependencies);
        });
    }

    // With the internal compiler's default regex engine, these expressions
    // are exactly String.startsWith; no regex algebra or schema-name special cases.
    // Only the unambiguous literal subset of the default regex engine.
    // Unknown is distinct from a definite non-match.
    static Boolean literalMatch(String expression, String name) {
        String prefix = literalPrefix(expression);
        if (prefix != null) return name.startsWith(prefix);
        if (!expression.startsWith("^") || !expression.endsWith("$")) return null;
        String body = expression.substring(1, expression.length() - 1);
        boolean alternatives = body.startsWith("(") && body.endsWith(")");
        if (alternatives) body = body.substring(1, body.length() - 1);
        String[] names = alternatives ? body.split("\\|", -1) : new String[]{body};
        boolean matches = false;
        for (String candidate : names) {
            if (literalPrefix("^" + candidate) == null) return null;
            // ECMAScript $ can also precede a final line terminator. The
            // name must be considered a match in that case too.
            if (name.equals(candidate)) matches = true;
            else if (name.startsWith(candidate)) {
                String suffix = name.substring(candidate.length());
                if ("\n".equals(suffix) || "\r".equals(suffix) || "\r\n".equals(suffix)
                        || "\u0085".equals(suffix) || "\u2028".equals(suffix) || "\u2029".equals(suffix)) return null;
            }
        }
        return matches;
    }

    private static String literalPrefix(String expression) {
        if (expression.length() < 2 || expression.charAt(0) != '^') return null;
        for (int i = 1; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9' || c == '/' || c == '-' || c == '_')) return null;
        }
        return expression.substring(1);
    }
}
