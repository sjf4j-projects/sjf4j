package org.sjf4j.processor.schema;

import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.schema.BooleanSchema;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Compilation-only projection of simple allOf coverage into the local
 * unevaluated* check. Branch assertions remain in place: their coverage is
 * usable only on the allOf success path, when each branch has succeeded.
 *
 * <p>This intentionally handles neither conditional coverage nor another
 * unevaluated* inside a child. It never creates runtime tracking state.
 */
final class StaticAllOfCoverage {
    final boolean object;
    final Set<String> names;
    final Set<String> patterns;
    final int prefixLength;
    final boolean allCovered;

    private StaticAllOfCoverage(boolean object, Set<String> names, Set<String> patterns,
                                int prefixLength, boolean allCovered) {
        this.object = object;
        this.names = names;
        this.patterns = patterns;
        this.prefixLength = prefixLength;
        this.allCovered = allCovered;
    }

    static StaticAllOfCoverage project(JsonObject schema) {
        boolean object = schema.containsKey("unevaluatedProperties");
        boolean array = schema.containsKey("unevaluatedItems");
        if (object == array || !schema.containsKey("allOf")) return null;
        // Do not change an existing local assertion's applicability boundary:
        // additionalProperties uses local names; items starts after local
        // prefixItems, which a coverage-only projection may extend.
        if (object && schema.containsKey("additionalProperties")) return null;
        if (array && schema.containsKey("items")) return null;

        Object rawBranches = schema.getNode("allOf");
        if (JsonType.of(rawBranches) != JsonType.ARRAY) return null;
        int count = Nodes.sizeInArray(rawBranches);
        if (count == 0) return null;

        Set<String> names = new LinkedHashSet<>();
        Set<String> patterns = new LinkedHashSet<>();
        int prefixLength = 0;
        boolean allCovered = false;
        for (int i = 0; i < count; i++) {
            Object raw = Nodes.getInArray(rawBranches, i);
            if (Boolean.TRUE.equals(raw)
                    || (raw instanceof BooleanSchema && ((BooleanSchema) raw).booleanValue()))
                continue;
            if (JsonType.of(raw) != JsonType.OBJECT) return null;
            JsonObject child = SchemaCompiler.schemaObject(raw);
            for (String key : child.keySet()) {
                if (key.equals("type")) {
                    if (!((object ? "object" : "array").equals(child.getNode(key)))) return null;
                } else if (object && (key.equals("properties") || key.equals("patternProperties"))) {
                    Object rawMap = child.getNode(key);
                    if (JsonType.of(rawMap) != JsonType.OBJECT) return null;
                    Set<String> selected = key.equals("properties") ? names : patterns;
                    selected.addAll(Nodes.keySetInObject(rawMap));
                } else if (object && key.equals("additionalProperties")) {
                    if (!Boolean.TRUE.equals(child.getNode(key))) return null;
                    allCovered = true;
                } else if (array && key.equals("prefixItems")) {
                    Object rawPrefix = child.getNode(key);
                    if (JsonType.of(rawPrefix) != JsonType.ARRAY) return null;
                    prefixLength = Math.max(prefixLength, Nodes.sizeInArray(rawPrefix));
                } else if (array && key.equals("items")) {
                    if (!Boolean.TRUE.equals(child.getNode(key))) return null;
                    allCovered = true;
                } else if (!isHarmlessAnnotation(key)) {
                    return null;
                }
            }
        }

        return new StaticAllOfCoverage(object, names, patterns, prefixLength, allCovered);
    }

    private static boolean isHarmlessAnnotation(String key) {
        switch (key) {
            case "$comment": case "title": case "description": case "default":
            case "examples": case "readOnly": case "writeOnly": case "deprecated":
                return true;
            default:
                return false;
        }
    }
}
