package org.sjf4j.compiler.codegen;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Emits Java representations without embedding validation assertions.
 * The returned source type can be used directly in a binder or validator
 * signature compiled in the same JavaSourceCompiler batch.
 */
final class ModelEmitter {
    private final String packageName;
    private final Map<String, String> sources;
    private final Map<ModelPlan, String> types = new IdentityHashMap<>();
    private int nextId;

    ModelEmitter(String packageName, Map<String, String> sources) {
        this.packageName = packageName;
        this.sources = sources;
    }

    static String emit(ModelPlan plan, String packageName, Map<String, String> sources) {
        return new ModelEmitter(packageName, sources).type(plan);
    }

    String type(ModelPlan plan) {
        String existing = types.get(plan);
        if (existing != null) return existing;
        String type = emitType(plan);
        types.put(plan, type);
        return type;
    }

    private String emitType(ModelPlan plan) {
        switch (plan.kind) {
            case STRING: return "java.lang.String";
            case BOOLEAN: return "java.lang.Boolean";
            case NUMBER: return "java.lang.Number";
            case ANY: return "java.lang.Object";
            case LIST: return "java.util.List<" + type(plan.item) + ">";
            case MAP: return "java.util.Map<java.lang.String," + type(plan.item) + ">";
            case POJO:
            case JOJO:
                return object(plan);
            default: throw new AssertionError(plan.kind);
        }
    }

    private String object(ModelPlan plan) {
        if (plan.kind == ModelPlan.Kind.JOJO && plan.properties.isEmpty()) {
            return "org.sjf4j.JsonObject";
        }

        String simpleName = "Model_" + nextId++;
        String className = packageName + "." + simpleName;
        // Reserve the binary name before following member edges.
        types.put(plan, className);
        StringBuilder source = new StringBuilder()
                .append("package ").append(packageName).append(";\n")
                .append("@org.sjf4j.annotation.node.NodeObject(propertyStrategy=")
                .append("org.sjf4j.annotation.node.PropertyStrategy.FIELD_ONLY)\n")
                .append("public final class ").append(simpleName);
        if (plan.kind == ModelPlan.Kind.JOJO) source.append(" extends org.sjf4j.JsonObject");
        source.append(" {\n");

        int index = 0;
        for (Map.Entry<String, ModelPlan> property : plan.properties.entrySet()) {
            source.append("  @org.sjf4j.annotation.node.NodeProperty(");
            appendLiteral(source, property.getKey());
            source.append(")\n  public ").append(type(property.getValue()))
                    .append(" p").append(index++).append(";\n");
        }
        source.append("}\n");
        sources.put(className, source.toString());
        return className;
    }

    // Property names are data, never Java identifiers or executable source.
    static void appendLiteral(StringBuilder source, String value) {
        source.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                source.append('\\').append(c);
            } else if (c < 32 || c == 127) {
                source.append('\\')
                        .append((char) ('0' + (c >> 6)))
                        .append((char) ('0' + ((c >> 3) & 7)))
                        .append((char) ('0' + (c & 7)));
            } else if (c > 127) {
                source.append("\\u");
                for (int shift = 12; shift >= 0; shift -= 4) {
                    source.append(Character.forDigit((c >> shift) & 15, 16));
                }
            } else {
                source.append(c);
            }
        }
        source.append('"');
    }
}
