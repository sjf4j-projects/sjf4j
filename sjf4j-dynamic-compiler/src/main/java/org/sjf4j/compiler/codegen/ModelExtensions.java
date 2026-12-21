package org.sjf4j.compiler.codegen;

import org.sjf4j.schema.BooleanSchema;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.IdentityHashMap;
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
    private final Set<String> named = new LinkedHashSet<>();
    private final Set<SchemaPlan> active = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<SchemaPlan> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    Evaluator.PropertiesEvaluator owner;
    SchemaPlan value;
    private String valuePrefix;
    private boolean closed;

    static ModelExtensions inspect(ModelScope scope) {
        if (scope.op != ModelScope.Op.PLAN) return null;
        ModelExtensions result = new ModelExtensions();
        if (!result.visit(scope.plan, true) || !result.closed || result.prefixes.isEmpty()) return null;
        if (result.value != null && !result.named.isEmpty()) return null;
        for (String prefix : result.prefixes) {
            if (result.valuePrefix != null && (prefix.startsWith(result.valuePrefix)
                    || result.valuePrefix.startsWith(prefix))) return null;
            for (String name : result.observed)
                if (name.startsWith(prefix)) return null;
            for (String name : result.named)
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
                named.addAll(properties.properties().keySet());
                for (Map.Entry<String, SchemaPlan> pattern : properties.patternProperties().entrySet()) {
                    String prefix = literalPrefix(pattern.getKey());
                    if (prefix == null) return false;
                    if (pattern.getValue().schema() instanceof BooleanSchema) {
                        if (!((BooleanSchema) pattern.getValue().schema()).booleanValue()) return false;
                        prefixes.add(prefix);
                    } else {
                        if (value != null) return false;
                        owner = properties;
                        value = pattern.getValue();
                        valuePrefix = prefix;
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
                observe((Evaluator.RequiredEvaluator) evaluator);
            } else if (!(evaluator instanceof Evaluator.TypeEvaluator)) {
                return false;
            }
        }
        active.remove(plan);
        visited.add(plan);
        return true;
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
