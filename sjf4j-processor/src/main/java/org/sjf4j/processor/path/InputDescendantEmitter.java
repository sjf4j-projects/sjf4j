package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.PortableReadEmitter;

/**
 * Emits a single-descendant recursive visitor. Each suffix position has one
 * active result group at most: without another descendant or a union, its
 * origin is uniquely determined by the current depth. Propagate all active
 * continuations while consuming each pending scalar only once.
 */
final class InputDescendantEmitter {
    private final PortableReadEmitter reads;

    InputDescendantEmitter(PortableReadEmitter reads) {
        this.reads = reads;
    }

    String register(InputPathPlan plan, GeneratedClass generated) {
        String helper = generated.names().helperMethod("findInputDescendant");
        String visit = generated.names().helperMethod("visitInputDescendant");
        generated.addHelper(helper, out -> emitEntry(out, plan, helper, visit));
        generated.addHelper(visit, out -> emitVisit(out, plan, visit));
        return helper;
    }

    private void emitEntry(JavaWriter out, InputPathPlan plan, String helper, String visit) {
        String list = "java.util.List<" + plan.value.type() + ">";
        out.beginBlock("private void " + helper + "(org.sjf4j.binding.StreamingParser parser, "
                + list + " result) throws java.io.IOException");
        out.line("java.util.ArrayList<" + list + "> groups = new java.util.ArrayList<>();");
        StringBuilder call = new StringBuilder(visit).append("(parser, groups");
        for (int i = plan.descendant + 1; i < plan.segments.length; i++) call.append(", null");
        out.line(call.append(");").toString());
        out.beginBlock("for (" + list + " group : groups)");
        out.line("result.addAll(group);");
        out.endBlock();
        out.endBlock();
    }

    private void emitVisit(JavaWriter out, InputPathPlan plan, String visit) {
        String list = "java.util.List<" + plan.value.type() + ">";
        int first = plan.descendant + 1;
        int count = plan.segments.length - first;
        StringBuilder signature = new StringBuilder("private void ").append(visit)
                .append("(org.sjf4j.binding.StreamingParser parser, java.util.ArrayList<")
                .append(list).append("> groups");
        for (int i = 1; i < count; i++) signature.append(", ").append(list).append(" state").append(i);
        signature.append(", ").append(list).append(" terminal) throws java.io.IOException");
        out.beginBlock(signature.toString());
        out.line("org.sjf4j.JsonType shape = parser.peek();");
        out.beginBlock("if (terminal != null)");
        out.line("if (shape.isObject() || shape.isArray()) throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("Streaming Descendant requires a scalar selected value") + ");");
        out.line("terminal.add(" + reads.readExpression(plan.value, "parser") + ");");
        out.line("return;");
        out.endBlock();
        out.beginBlock("if (!shape.isObject() && !shape.isArray())");
        out.line("parser.skip();");
        out.line("return;");
        out.endBlock();

        // The group for this owner precedes every descendant's group, even
        // when its first matching child occurs late in document order.
        out.line("int position = groups.size();");
        out.line(list + " own = null;");
        out.line("boolean object = shape.isObject();");
        out.line("if (object) parser.beginObject();");
        out.line("else parser.beginArray();");
        out.line("String name = null;");
        boolean indexed = false;
        for (int i = 0; i < count; i++) {
            PathSegment step = plan.segments[first + i];
            if (step instanceof PathSegment.Name) out.line("boolean matched" + i + " = false;");
            if (step instanceof PathSegment.Index || step instanceof PathSegment.Slice) indexed = true;
        }
        if (indexed) out.line("long index = 0;");
        out.beginBlock("while (object ? (name = parser.nextName()) != null : parser.nextElement())");
        for (int i = 0; i < count; i++) {
            PathSegment step = plan.segments[first + i];
            String condition = condition(step, i);
            if (i > 0) condition = "state" + i + " != null && (" + condition + ")";
            out.line(list + " next" + i + " = null;");
            out.beginBlock("if (" + condition + ")");
            if (step instanceof PathSegment.Name) out.line("matched" + i + " = true;");
            if (i == 0) {
                out.beginBlock("if (own == null)");
                out.line("own = new java.util.ArrayList<>();");
                out.line("groups.add(position, own);");
                out.endBlock();
                out.line("next0 = own;");
            } else {
                out.line("next" + i + " = state" + i + ";");
            }
            out.endBlock();
        }
        StringBuilder call = new StringBuilder(visit).append("(parser, groups");
        for (int i = 0; i < count; i++) call.append(", next").append(i);
        out.line(call.append(");").toString());
        if (indexed) out.line("index++;");
        out.endBlock();
        out.endBlock();
    }

    private static String condition(PathSegment step, int i) {
        if (step instanceof PathSegment.Name) {
            return "object && !matched" + i + " && "
                    + JavaWriter.stringLiteral(((PathSegment.Name) step).name) + ".equals(name)";
        }
        if (step instanceof PathSegment.Index) {
            return "!object && index == " + ((PathSegment.Index) step).index + "L";
        }
        if (step instanceof PathSegment.Wildcard) return "true";
        if (step instanceof PathSegment.Slice) {
            PathSegment.Slice slice = (PathSegment.Slice) step;
            long start = slice.start == null ? 0 : slice.start;
            long stride = slice.step == null ? 1 : slice.step;
            return "!object" + (start == 0 ? "" : " && index >= " + start + "L")
                    + (slice.end == null ? "" : " && index < " + slice.end + "L")
                    + (stride == 1 ? "" : " && (index - " + start + "L) % " + stride + "L == 0");
        }
        throw new AssertionError(step);
    }
}
