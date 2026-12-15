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

/** Emits direct logical streaming traversal; no runtime path or tree is created. */
final class InputPathEmitter {
    private final PortableReadEmitter reads;
    private final boolean fullScan;
    private String binder;

    InputPathEmitter(CompilationContext context, TypeNames names, boolean fullScan) {
        this.fullScan = fullScan;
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
        generated.addMethod(out -> emitMethod(plan, out));
    }

    private void emitMethod(InputPathPlan plan, JavaWriter out) {
        // The input parameter has no path-variable semantics. Use an internal
        // name so arbitrary source parameter names cannot shadow generated
        // metadata fields or static type references in terminal reads.
        String input = "_input";
        NameAllocator names = NameAllocator.forParameters(input);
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
                + "(" + plan.method.getParameters().get(0).asType() + " " + input + ")");
        out.beginBlock("try (org.sjf4j.binding.StreamingParser " + parser
                + " = this." + binder + ".createParser(" + input + "))");
        out.line(parser + ".start();");
        if (plan.find) {
            out.line("java.util.ArrayList<" + plan.value.type() + "> " + result + " = new java.util.ArrayList<>();");
        } else {
            out.line(resultType + " " + result + " = " + initial + ";");
        }
        if (primitive) out.line("boolean " + present + " = false;");
        // A single label permits early completion across singular ancestors.
        // Within a multi-match loop, each selected child must still be consumed.
        if (!fullScan) out.beginBlock("scan:");
        emitStep(out, plan, 1, parser, result, present, names, !fullScan);
        if (fullScan) out.line(parser + ".end();");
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

    private void emitStep(JavaWriter out, InputPathPlan plan, int depth,
                          String parser, String result, String present, NameAllocator names, boolean stop) {
        if (depth == plan.segments.length) {
            if (plan.find) {
                out.line(result + ".add(" + reads.readExpression(plan.value, parser) + ");");
                return;
            }
            // Primitive reads stay unboxed; presence is tracked independently
            // so a later duplicate member can clear or replace the result.
            if (present != null) {
                out.line(present + " = !" + parser + ".readIfNull();");
                out.beginBlock("if (" + present + ")");
            }
            out.line(result + " = " + reads.readExpression(plan.value, parser) + ";");
            if (present != null) out.endBlock();
            return;
        }
        PathSegment segment = plan.segments[depth];
        if (segment instanceof PathSegment.Wildcard) {
            emitWildcard(out, plan, depth, parser, result, names);
            return;
        }
        if (segment instanceof PathSegment.Slice) {
            emitSlice(out, plan, depth, parser, result, names, stop);
            return;
        }
        String remaining = null;
        if (segment instanceof PathSegment.Name) {
            String member = names.newName("name");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.OBJECT)");
            out.line(parser + ".beginObject();");
            out.line("String " + member + ";");
            String mark = fullScan && plan.find ? names.newName("mark") : null;
            String matched = !fullScan && !stop ? names.newName("matched") : null;
            if (mark != null) out.line("int " + mark + " = " + result + ".size();");
            if (matched != null) out.line("boolean " + matched + " = false;");
            out.beginBlock("while ((" + member + " = " + parser + ".nextName()) != null)");
            out.beginBlock("if (" + (matched == null ? "" : "!" + matched + " && ")
                    + JavaWriter.stringLiteral(((PathSegment.Name) segment).name)
                    + ".equals(" + member + "))");
            // A later occurrence of the same member replaces the earlier one,
            // including when its descendant is absent.
            if (fullScan) {
                if (plan.find) {
                    out.line("if (" + result + ".size() != " + mark + ") " + result
                            + ".subList(" + mark + ", " + result + ".size()).clear();");
                } else {
                    out.line(present == null ? result + " = null;" : present + " = false;");
                }
            } else if (matched != null) {
                out.line(matched + " = true;");
            }
            emitStep(out, plan, depth + 1, parser, result, present, names, stop);
            if (stop) out.line("break scan;");
        } else {
            remaining = names.newName("remaining");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.ARRAY)");
            out.line(parser + ".beginArray();");
            out.line("int " + remaining + " = " + ((PathSegment.Index) segment).index + ";");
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
