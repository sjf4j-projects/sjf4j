package org.sjf4j.compiler.codegen;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Emits a validation-preserving reader for a generated model. Binding
 * coercions are deliberately not used; unprojectable observed values require
 * the original document to be validated.
 */
final class ModelReaderEmitter {
    private final ModelEmitter models;
    private final Map<ModelPlan, String> readers = new IdentityHashMap<>();
    private final StringBuilder methods = new StringBuilder();
    private boolean guardedReplay;

    private ModelReaderEmitter(ModelEmitter models) {
        this.models = models;
    }

    static String emit(ModelPlan plan, ModelEmitter models, String packageName, Map<String, String> sources) {
        ModelReaderEmitter emitter = new ModelReaderEmitter(models);
        String rootType = models.type(plan);
        String rootReader = emitter.reader(plan);
        sources.put(packageName + ".ModelReader", "package " + packageName + ";\n"
                + "import org.sjf4j.JsonType;\n"
                + "import org.sjf4j.InternalAccess;\n"
                + "import org.sjf4j.NodeConfig;\n"
                + "import org.sjf4j.binding.StreamingParser;\n"
                + "import org.sjf4j.exception.BindingException;\n"
                + "import java.io.IOException;\n"
                + "import java.util.ArrayList;\n"
                + "import java.util.LinkedHashMap;\n"
                + "final class ModelReader {\n"
                + "  static " + rootType + " read(StreamingParser parser) throws IOException {\n"
                + "    return " + rootReader + "(parser);\n  }\n"
                + emitter.methods
                + (emitter.guardedReplay ? "  static final class UnprojectedMember extends BindingException {\n"
                        + "    UnprojectedMember(String name) { super(\"unprojected property '\" + name + \"'\"); }\n"
                        + "  }\n" : "")
                + "}\n");
        return rootType;
    }

    private String reader(ModelPlan plan) {
        String existing = readers.get(plan);
        if (existing != null) return existing;
        String method = "read_" + readers.size();
        readers.put(plan, method);
        String type = models.type(plan);
        StringBuilder out = new StringBuilder()
                .append("  private static ").append(type).append(' ').append(method)
                .append("(StreamingParser parser) throws IOException {\n");
        if (plan.nullable && (plan.kind == ModelPlan.Kind.STRING
                || plan.kind == ModelPlan.Kind.BOOLEAN || plan.kind == ModelPlan.Kind.NUMBER)) {
            out.append("    if (parser.readIfNull()) return null;\n");
        }
        switch (plan.kind) {
            case ANY:
                out.append("    return parser.readRaw(NodeConfig.EXACT_NUMBERS);\n");
                break;
            case STRING:
                expect(out, "STRING");
                out.append("    return parser.readString();\n");
                break;
            case BOOLEAN:
                expect(out, "BOOLEAN");
                out.append("    return parser.readBooleanValue();\n");
                break;
            case NUMBER:
                expect(out, "NUMBER");
                out.append("    return parser.readNumberExact();\n");
                break;
            case LIST:
                if (plan.item.kind == ModelPlan.Kind.ANY) {
                    if (plan.nullable) out.append("    if (parser.readIfNull()) return null;\n");
                    expect(out, "ARRAY");
                    out.append("    return parser.readRawArray(NodeConfig.EXACT_NUMBERS);\n");
                } else {
                    if (plan.nullable) {
                        out.append("    if (!parser.beginArray()) return null;\n");
                    } else {
                        expect(out, "ARRAY");
                        out.append("    parser.beginArray();\n");
                    }
                    out.append("    ").append(type).append(" value = new ArrayList<>();\n")
                            .append("    while (parser.nextElement()) value.add(")
                            .append(reader(plan.item)).append("(parser));\n")
                            .append("    return value;\n");
                }
                break;
            case MAP:
                if (plan.nullable) {
                    out.append("    if (!parser.beginObject()) return null;\n");
                } else {
                    expect(out, "OBJECT");
                    out.append("    parser.beginObject();\n");
                }
                out.append("    ").append(type).append(" value = new LinkedHashMap<>();\n")
                        .append("    String name;\n")
                        .append("    while ((name = parser.nextName()) != null) {\n");
                if (!plan.ignoredPrefixes.isEmpty()) {
                    out.append("      if (");
                    appendIgnoredPrefix(out, plan);
                    out.append(") { parser.skip(); continue; }\n");
                }
                out.append("      value.put(name, ").append(reader(plan.item)).append("(parser));\n")
                        .append("    }\n    return value;\n");
                break;
            case POJO:
            case JOJO:
                object(out, plan, type);
                break;
            default:
                throw new AssertionError(plan.kind);
        }
        methods.append(out).append("  }\n");
        return method;
    }

    private void object(StringBuilder out, ModelPlan plan, String type) {
        if (plan.nullable) {
            out.append("    if (!parser.beginObject()) return null;\n");
        } else {
            expect(out, "OBJECT");
            out.append("    parser.beginObject();\n");
        }
        boolean dynamic = plan.kind == ModelPlan.Kind.JOJO;
        out.append("    ").append(type).append(" value = new ").append(type).append("();\n");
        if (dynamic) out.append("    LinkedHashMap<String, Object> dynamic = null;\n");
        out.append("    String name;\n")
                .append("    while ((name = parser.nextName()) != null) {\n")
                .append("      switch (name) {\n");
        int index = 0;
        for (Map.Entry<String, ModelPlan> property : plan.properties.entrySet()) {
            out.append("        case ");
            ModelEmitter.appendLiteral(out, property.getKey());
            out.append(":\n");
            if (property.getValue().nullable) {
                // A declared member may never consume explicit null as missing,
                // even if a resolved value plan independently accepts null.
                out.append("          if (parser.peek() == JsonType.NULL)"
                        + " throw new BindingException(\"null projected property\");\n");
            }
            out.append("          value.p").append(index++).append(" = ")
                    .append(reader(property.getValue())).append("(parser);\n")
                    .append("          break;\n");
        }
        for (String name : plan.forbiddenMembers) {
            out.append("        case ");
            ModelEmitter.appendLiteral(out, name);
            out.append(":\n");
        }
        if (!plan.forbiddenMembers.isEmpty())
            out.append("          throw new BindingException(\"forbidden projected property '\" + name + \"'\");\n");
        for (String name : plan.replayMembers) {
            out.append("        case ");
            ModelEmitter.appendLiteral(out, name);
            out.append(":\n");
        }
        if (!plan.replayMembers.isEmpty()) {
            guardedReplay = true;
            out.append("          throw new UnprojectedMember(name);\n");
        }
        if (plan.skipUnobserved) {
            for (String name : plan.dynamicMembers) {
                out.append("        case ");
                ModelEmitter.appendLiteral(out, name);
                out.append(":\n");
            }
            if (!plan.dynamicMembers.isEmpty()) emitDynamic(out);
            out.append("        default:\n")
                    .append("          parser.skip();\n")
                    .append("          break;\n");
        } else {
            out.append("        default:\n");
            if (!plan.ignoredPrefixes.isEmpty()) {
                out.append("          if (");
                appendIgnoredPrefix(out, plan);
                out.append(") { parser.skip(); break; }\n");
            }
            if (dynamic) emitDynamic(out);
            else out.append("          throw new BindingException(\"unknown projected property '\" + name + \"'\");\n");
        }
        out.append("      }\n    }\n");
        if (dynamic) out.append("    if (dynamic != null) InternalAccess.dynamicMembers(value, dynamic);\n");
        out.append("    return value;\n");
    }

    private static void appendIgnoredPrefix(StringBuilder out, ModelPlan plan) {
        boolean first = true;
        for (String prefix : plan.ignoredPrefixes) {
            if (!first) out.append(" || ");
            out.append("name.startsWith(");
            ModelEmitter.appendLiteral(out, prefix);
            out.append(')');
            first = false;
        }
    }

    private static void emitDynamic(StringBuilder out) {
        out.append("          if (dynamic == null) dynamic = new LinkedHashMap<>();\n")
                .append("          dynamic.put(name, parser.readRaw(NodeConfig.EXACT_NUMBERS));\n")
                .append("          break;\n");
    }

    private static void expect(StringBuilder out, String type) {
        out.append("    if (parser.peek() != JsonType.").append(type)
                .append(") throw new BindingException(\"expected ").append(type)
                .append(" for model projection\");\n");
    }
}
