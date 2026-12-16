package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.streaming.PortableReadEmitter;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.type.TypeKind;
import javax.lang.model.element.VariableElement;
import java.util.IdentityHashMap;
import java.util.Map;

/** Emits direct streaming traversal with compiled Node suffixes at local materialization boundaries. */
final class InputPathEmitter {
    private final PortableReadEmitter reads;
    private final boolean earlyTerminate;
    private final FindEmitter find;
    private String binder;
    private final Map<InputPathPlan, String> nodeSuffixes = new IdentityHashMap<>();

    InputPathEmitter(CompilationContext context, TypeNames names, boolean earlyTerminate, FindEmitter find) {
        this.earlyTerminate = earlyTerminate;
        this.find = find;
        this.reads = new PortableReadEmitter(context, names, false);
    }

    void emitHelper(TypePlan value, GeneratedClass generated) {
        reads.register(generated, value);
    }

    void emit(InputPathPlan plan, GeneratedClass generated) {
        if (binder == null) {
            binder = generated.names().field("inputBinder");
            generated.addField(out -> out.line("private final " + plan.backend.binderType()
                    + " " + binder + " = new " + plan.backend.binderType() + "();"));
        }
        if (plan.nodeSuffix != null) {
            nodeSuffixes.put(plan, registerNodeSuffix(plan, generated));
        }
        generated.addMethod(out -> emitMethod(plan, out));
    }

    private String registerNodeSuffix(InputPathPlan plan, GeneratedClass generated) {
        String node = find.registerRaw(plan.nodeSuffix, generated);
        String helper = generated.names().helperMethod("findInputFallback");
        generated.addHelper(helper, out -> {
            out.beginBlock("private void " + helper
                    + "(org.sjf4j.binding.StreamingParser parser, java.util.List<" + plan.value.type()
                    + "> result) throws java.io.IOException");
            String raw = "parser.readRaw(" + reads.readConfigExpression() + ")";
            if ("java.lang.Object".equals(plan.value.type().toString())) {
                out.line(node + "(" + raw + ", result);");
            } else {
                out.line("java.util.ArrayList<Object> matches = new java.util.ArrayList<>();");
                out.line(node + "(" + raw + ", matches);");
                out.beginBlock("for (Object match : matches)");
                out.line("result.add(" + reads.readRawExpression(plan.value, "match", out) + ");");
                out.endBlock();
            }
            out.endBlock();
        });
        return helper;
    }

    private void emitMethod(InputPathPlan plan, JavaWriter out) {
        // Internal parameter names prevent source names from shadowing
        // generated metadata or static type references in terminal reads.
        String input = "_input";
        NameAllocator names = NameAllocator.forParameters(input);
        StringBuilder signature = new StringBuilder(plan.method.getParameters().get(0).asType()
                + " " + input);
        for (int i = 1; i < plan.method.getParameters().size(); i++) {
            String parameter = "_path" + i;
            names.reserve(parameter);
            signature.append(", ").append(plan.method.getParameters().get(i).asType())
                    .append(' ').append(parameter);
        }
        String parser = names.newName("parser");
        String result = names.newName("result");
        String failure = names.newName("failure");
        boolean primitive = !plan.find && plan.value.primitive();
        String present = primitive ? names.newName("present") : null;
        String resultType = plan.method.getReturnType().toString();
        String initial = !primitive ? "null"
                : plan.method.getReturnType().getKind() == TypeKind.BOOLEAN ? "false" : "0";

        out.line("@Override");
        out.beginBlock("public " + resultType + " " + plan.method.getSimpleName()
                + "(" + signature + ")");
        for (VariableElement parameter : plan.pathParameters.values()) {
            if (!plan.allowFallback && parameter.asType().getKind() == TypeKind.INT) {
                out.line("if (" + parameterName(plan, parameter) + " < 0) throw new org.sjf4j.exception.BindingException("
                        + JavaWriter.stringLiteral("Negative streaming index requires @CompiledNavigator(fallback=true): " + parameter.getSimpleName())
                        + ");");
            }
        }
        out.beginBlock("try (org.sjf4j.binding.StreamingParser " + parser
                + " = this." + binder + ".createParser(" + input + "))");
        out.line(parser + ".beginDocument();");
        if (plan.find) {
            out.line("java.util.ArrayList<" + plan.value.type() + "> " + result + " = new java.util.ArrayList<>();");
        } else {
            out.line(resultType + " " + result + " = " + initial + ";");
        }
        if (primitive) out.line("boolean " + present + " = false;");
        // A single label permits early completion across singular ancestors.
        // Within a multi-match loop, each selected child must still be consumed.
        if (earlyTerminate) out.beginBlock("scan:");
        emitStep(out, plan, 1, parser, result, present, names, earlyTerminate);
        if (!earlyTerminate) out.line(parser + ".endDocument();");
        else out.endBlock();
        if (primitive) {
            out.line("if (!" + present + ") throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("Missing or null path value: " + plan.segments[plan.segments.length - 1].rootedPathExpr())
                    + ");");
        }
        out.line("return " + result + ";");
        out.endBlock();
        out.beginBlock("catch (org.sjf4j.exception.BindingException " + failure + ")");
        out.line("throw " + failure + ";");
        out.endBlock();
        out.beginBlock("catch (Exception " + failure + ")");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("Failed to read streaming path: " + plan.segments[plan.segments.length - 1].rootedPathExpr())
                + ", " + failure + ");");
        out.endBlock();
        out.endBlock();
    }

    private static String parameterName(InputPathPlan plan, VariableElement parameter) {
        return "_path" + plan.method.getParameters().indexOf(parameter);
    }

    private void emitStep(JavaWriter out, InputPathPlan plan, int depth,
                          String parser, String result, String present, NameAllocator names, boolean stop) {
        if (depth == plan.segments.length) {
            if (plan.find) {
                out.line(result + ".add(" + reads.readExpression(plan.value, parser) + ");");
                return;
            }
            // Primitive reads stay unboxed; presence is tracked independently
            // from the default primitive value.
            if (present != null) {
                out.line(present + " = !" + parser + ".readIfNull();");
                out.beginBlock("if (" + present + ")");
            }
            out.line(result + " = " + reads.readExpression(plan.value, parser) + ";");
            if (present != null) out.endBlock();
            return;
        }
        PathSegment segment = plan.segments[depth];
        if (depth == plan.fallbackIndex) {
            if (plan.find) {
                out.line(nodeSuffixes.get(plan) + "(" + parser + ", " + result + ");");
            } else {
                emitRawGet(out, plan, depth, parser, result, present, names);
            }
            return;
        }
        if (segment instanceof PathSegment.Wildcard) {
            emitWildcard(out, plan, depth, parser, result, names);
            return;
        }
        if (segment instanceof PathSegment.Slice) {
            emitSlice(out, plan, depth, parser, result, names, stop);
            return;
        }
        if (segment instanceof PathSegment.Index && ((PathSegment.Index) segment).isPointerToken()) {
            emitPointerIndex(out, plan, depth, parser, result, present, names, stop);
            return;
        }
        VariableElement parameter = segment instanceof PathSegment.Param
                ? plan.pathParameters.get(((PathSegment.Param) segment).param) : null;
        boolean keyParameter = parameter != null && parameter.asType().getKind() != TypeKind.INT;
        boolean dynamicFallback = plan.allowFallback && parameter != null && !keyParameter;
        if (dynamicFallback) {
            out.beginBlock("if (" + parameterName(plan, parameter) + " < 0)");
            emitRawGet(out, plan, depth, parser, result, present, names);
            out.endBlock(" else {");
            out.indent();
        }
        String remaining = null;
        if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Append || keyParameter) {
            String key = segment instanceof PathSegment.Name ? ((PathSegment.Name) segment).name : "-";
            String member = names.newName("name");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.OBJECT)");
            out.line(parser + ".beginObject();");
            out.line("String " + member + ";");
            String matched = stop ? null : names.newName("matched");
            if (matched != null) out.line("boolean " + matched + " = false;");
            out.beginBlock("while ((" + member + " = " + parser + ".nextName()) != null)");
            out.beginBlock("if (" + (matched == null ? "" : "!" + matched + " && ")
                    + (keyParameter ? member + ".equals(" + parameterName(plan, parameter) + ")"
                    : JavaWriter.stringLiteral(key) + ".equals(" + member + ")") + ")");
            // Both scan policies select the first named member, even if its
            // descendant is absent. Only the consumption boundary differs.
            if (matched != null) {
                out.line(matched + " = true;");
            }
            emitStep(out, plan, depth + 1, parser, result, present, names, stop);
            if (stop) out.line("break scan;");
        } else {
            remaining = names.newName("remaining");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.ARRAY)");
            out.line(parser + ".beginArray();");
            out.line("int " + remaining + " = " + (parameter == null
                    ? Integer.toString(((PathSegment.Index) segment).index) : parameterName(plan, parameter)) + ";");
            out.beginBlock("while (" + parser + ".nextElement())");
            out.beginBlock("if (" + remaining + " == 0)");
            emitStep(out, plan, depth + 1, parser, result, present, names, stop);
            if (stop) out.line("break scan;");
            // Saturate at -1; do not overflow on very long arrays.
        }
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
        if (remaining != null) out.line("if (" + remaining + " >= 0) " + remaining + "--;");
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
        if (dynamicFallback) out.endBlock();
    }

    private void emitRawGet(JavaWriter out, InputPathPlan plan, int depth,
                            String parser, String result, String present, NameAllocator names) {
        String raw = names.newName("raw");
        String access = names.newName("access");
        String label = names.newName("rawGet");
        out.line("Object " + raw + " = " + parser + ".readRaw(" + reads.readConfigExpression() + ");");
        out.line("org.sjf4j.node.NodeWalker.Access " + access + " = new org.sjf4j.node.NodeWalker.Access();");
        out.beginBlock(label + ":");
        for (int i = depth; i < plan.segments.length; i++) {
            PathSegment segment = plan.segments[i];
            VariableElement parameter = segment instanceof PathSegment.Param
                    ? plan.pathParameters.get(((PathSegment.Param) segment).param) : null;
            boolean key = parameter != null && parameter.asType().getKind() != TypeKind.INT;
            String walker = "org.sjf4j.node.NodeWalker.tryAccessForGetIn";
            if (segment instanceof PathSegment.Index && ((PathSegment.Index) segment).isPointerToken()) {
                int index = ((PathSegment.Index) segment).index;
                out.beginBlock("if (" + raw + " instanceof java.util.Map)");
                out.line(walker + "Object(" + raw + ", " + JavaWriter.stringLiteral(Integer.toString(index)) + ", " + access + ");");
                out.endBlock(" else {");
                out.indent();
                out.line(walker + "Array(" + raw + ", " + index + ", " + access + ");");
                out.endBlock();
            } else if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Append || key) {
                String member = key ? parameterName(plan, parameter)
                        : JavaWriter.stringLiteral(segment instanceof PathSegment.Name ? ((PathSegment.Name) segment).name : "-");
                if (key) out.line("if (" + member + " == null) break " + label + ";");
                out.line(walker + "Object(" + raw + ", " + member + ", " + access + ");");
            } else {
                String index = parameter == null ? Integer.toString(((PathSegment.Index) segment).index)
                        : parameterName(plan, parameter);
                out.line(walker + "Array(" + raw + ", " + index + ", " + access + ");");
            }
            out.line("if (!" + access + ".present) break " + label + ";");
            out.line(raw + " = " + access + ".node;");
        }
        if (present != null) {
            out.line("if (" + raw + " == null) break " + label + ";");
            out.line(present + " = true;");
        }
        out.line(result + " = " + reads.readRawExpression(plan.value, raw, out) + ";");
        out.endBlock();
    }

    private void emitPointerIndex(JavaWriter out, InputPathPlan plan, int depth,
                                  String parser, String result, String present, NameAllocator names,
                                  boolean stop) {
        int index = ((PathSegment.Index) plan.segments[depth]).index;
        String shape = names.newName("shape");
        String object = names.newName("object");
        String member = names.newName("name");
        String remaining = names.newName("remaining");
        String matched = stop ? null : names.newName("matched");

        out.line("org.sjf4j.JsonType " + shape + " = " + parser + ".peek();");
        out.beginBlock("if (" + shape + " == org.sjf4j.JsonType.OBJECT || "
                + shape + " == org.sjf4j.JsonType.ARRAY)");
        out.line("boolean " + object + " = " + shape + " == org.sjf4j.JsonType.OBJECT;");
        out.line("if (" + object + ") " + parser + ".beginObject();");
        out.line("else " + parser + ".beginArray();");
        out.line("String " + member + " = null;");
        out.line("int " + remaining + " = " + index + ";");
        if (matched != null) out.line("boolean " + matched + " = false;");
        out.beginBlock("while (" + object + " ? (" + member + " = " + parser
                + ".nextName()) != null : " + parser + ".nextElement())");
        out.beginBlock("if (" + (matched == null ? "" : "!" + matched + " && ")
                + "(" + object + " ? " + JavaWriter.stringLiteral(Integer.toString(index))
                + ".equals(" + member + ") : " + remaining + " == 0))");
        if (matched != null) out.line(matched + " = true;");
        emitStep(out, plan, depth + 1, parser, result, present, names, stop);
        if (stop) out.line("break scan;");
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
        out.line("if (!" + object + " && " + remaining + " >= 0) " + remaining + "--;");
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
    }

    private void emitWildcard(JavaWriter out, InputPathPlan plan, int depth,
                              String parser, String result, NameAllocator names) {
        String shape = names.newName("shape");
        String object = names.newName("object");
        out.line("org.sjf4j.JsonType " + shape + " = " + parser + ".peek();");
        out.beginBlock("if (" + shape + " == org.sjf4j.JsonType.OBJECT || "
                + shape + " == org.sjf4j.JsonType.ARRAY)");
        out.line("boolean " + object + " = " + shape + " == org.sjf4j.JsonType.OBJECT;");
        out.line("if (" + object + ") " + parser + ".beginObject();");
        out.line("else " + parser + ".beginArray();");
        // One continuation for both shapes avoids exponential source growth
        // for a chain of wildcards.
        out.beginBlock("while (" + object + " ? " + parser + ".nextName() != null : "
                + parser + ".nextElement())");
        emitStep(out, plan, depth + 1, parser, result, null, names, false);
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
    }

    private void emitSlice(JavaWriter out, InputPathPlan plan, int depth,
                           String parser, String result, NameAllocator names, boolean stop) {
        PathSegment.Slice slice = (PathSegment.Slice) plan.segments[depth];
        long start = slice.start == null ? 0 : slice.start;
        long step = slice.step == null ? 1 : slice.step;
        // An empty interval never selects a child, but still consumes the value.
        if (slice.end != null && slice.end <= start) {
            out.line(parser + ".skip();");
            return;
        }
        String index = names.newName("index");
        String condition = (start == 0 ? "" : index + " >= " + start + "L && ")
                + (slice.end == null ? "" : index + " < " + slice.end + "L && ")
                + (step == 1 ? "" : "(" + index + " - " + start + "L) % " + step + "L == 0 && ");
        if (!condition.isEmpty()) condition = condition.substring(0, condition.length() - 4);
        out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.ARRAY)");
        out.line(parser + ".beginArray();");
        if (!condition.isEmpty()) out.line("long " + index + " = 0;");
        out.beginBlock("while (" + parser + ".nextElement())");
        if (!condition.isEmpty()) out.beginBlock("if (" + condition + ")");
        emitStep(out, plan, depth + 1, parser, result, null, names, false);
        if (!condition.isEmpty()) {
            out.endBlock(" else {");
            out.indent();
            out.line(parser + ".skip();");
            out.endBlock();
            out.line(index + "++;");
            if (stop && slice.end != null) {
                out.line("if (" + index + " >= " + slice.end + "L) break scan;");
            }
        }
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        out.line(parser + ".skip();");
        out.endBlock();
    }
}
