package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.MethodSignature;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.streaming.PortableReadEmitter;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.type.TypeKind;

/** Emits direct logical streaming traversal; no runtime path or tree is created. */
final class InputPathEmitter {
    private final PortableReadEmitter reads;
    private String binder;

    InputPathEmitter(CompilationContext context, TypeNames names) {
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
        NameAllocator names = NameAllocator.forMethod(plan.method);
        String input = plan.method.getParameters().get(0).getSimpleName().toString();
        String parser = names.newName("parser");
        String result = names.newName("result");
        String failure = names.newName("failure");
        boolean primitive = plan.value.primitive();
        String present = primitive ? names.newName("present") : null;
        String resultType = plan.method.getReturnType().toString();
        String initial = !primitive ? "null"
                : plan.method.getReturnType().getKind() == TypeKind.BOOLEAN ? "false" : "0";

        out.line("@Override");
        out.beginBlock(MethodSignature.override(plan.method, false));
        out.beginBlock("try (org.sjf4j.binding.StreamingParser " + parser
                + " = this." + binder + ".createParser(" + input + "))");
        out.line(parser + ".start();");
        out.line(resultType + " " + result + " = " + initial + ";");
        if (primitive) out.line("boolean " + present + " = false;");
        emitStep(out, plan, 1, parser, result, present, names);
        out.line(parser + ".end();");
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
                          String parser, String result, String present, NameAllocator names) {
        if (depth == plan.segments.length) {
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
        String remaining = null;
        if (segment instanceof PathSegment.Name) {
            String member = names.newName("name");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.OBJECT)");
            out.line(parser + ".beginObject();");
            out.line("String " + member + ";");
            out.beginBlock("while ((" + member + " = " + parser + ".nextName()) != null)");
            out.beginBlock("if (" + JavaWriter.stringLiteral(((PathSegment.Name) segment).name)
                    + ".equals(" + member + "))");
            // A later occurrence of the same member replaces the earlier one,
            // including when its descendant is absent.
            out.line(present == null ? result + " = null;" : present + " = false;");
            emitStep(out, plan, depth + 1, parser, result, present, names);
        } else {
            remaining = names.newName("remaining");
            out.beginBlock("if (" + parser + ".peek() == org.sjf4j.JsonType.ARRAY)");
            out.line(parser + ".beginArray();");
            out.line("int " + remaining + " = " + ((PathSegment.Index) segment).index + ";");
            out.beginBlock("while (" + parser + ".nextElement())");
            out.beginBlock("if (" + remaining + " == 0)");
            emitStep(out, plan, depth + 1, parser, result, present, names);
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
}
