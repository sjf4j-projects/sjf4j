package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.PortableReadEmitter;
import org.sjf4j.processor.type.TypePlan;

/** Emits single-pass descendant traversal with compiled continuation states. */
final class InputDescendantEmitter {
    private final PortableReadEmitter reads;

    InputDescendantEmitter(PortableReadEmitter reads) {
        this.reads = reads;
    }

    String register(InputPathPlan plan, GeneratedClass generated) {
        if (descendantCount(plan) == 1 && scalarTarget(plan.value)) {
            return registerScalar(plan, generated);
        }
        return registerStateMachine(plan, generated);
    }

    private String registerScalar(InputPathPlan plan, GeneratedClass generated) {
        String helper = generated.names().helperMethod("findInputDescendant");
        String visit = generated.names().helperMethod("visitInputDescendant");
        generated.addHelper(helper, out -> emitScalarEntry(out, plan, helper, visit));
        generated.addHelper(visit, out -> emitScalarVisit(out, plan, visit));
        return helper;
    }

    private String registerStateMachine(InputPathPlan plan, GeneratedClass generated) {
        String group = generated.names().type("InputDescendantGroup");
        String state = generated.names().type("InputDescendantState");
        String match = generated.names().type("InputDescendantMatch");
        String helper = generated.names().helperMethod("findInputDescendant");
        String visit = generated.names().helperMethod("visitInputDescendant");
        String childStates = generated.names().helperMethod("inputDescendantChildStates");
        String flatten = generated.names().helperMethod("flattenInputDescendant");

        generated.addHelper(group, out -> emitGroupType(out, group));
        generated.addHelper(state, out -> emitStateType(out, state, group));
        generated.addHelper(match, out -> emitMatchType(out, match));
        generated.addHelper(helper, out -> emitStateEntry(out, plan, helper, visit, flatten, group, state));
        generated.addHelper(visit, out -> emitStateVisit(
                out, plan, visit, childStates, group, state, match));
        generated.addHelper(childStates, out -> emitChildStates(out, plan, childStates, state, group));
        generated.addHelper(flatten, out -> emitFlatten(out, plan, flatten, group, match));
        return helper;
    }

    private static int descendantCount(InputPathPlan plan) {
        int count = 0;
        for (int i = plan.descendant; i < plan.segments.length; i++) {
            if (plan.segments[i] instanceof PathSegment.Descendant) count++;
        }
        return count;
    }

    private static boolean scalarTarget(TypePlan value) {
        if (value.scalar() != null || value.kind() == TypePlan.Kind.ENUM) return true;
        if (value.kind() == TypePlan.Kind.OPTIONAL) return scalarTarget(value.elementValue());
        return value.kind() == TypePlan.Kind.VALUE_CODEC
                && (value.codecRawScalar() != null || value.standardStringCodec() != null);
    }

    private void emitScalarEntry(JavaWriter out, InputPathPlan plan, String helper, String visit) {
        String list = "java.util.List<" + plan.value.type() + ">";
        out.beginBlock("private void " + helper
                + "(org.sjf4j.binding.StreamingParser parser, " + list + " result) throws java.io.IOException");
        out.line("java.util.ArrayList<" + list + "> groups = new java.util.ArrayList<>();");
        StringBuilder call = new StringBuilder(visit).append("(parser, groups");
        for (int i = plan.descendant + 1; i < plan.segments.length; i++) call.append(", null");
        out.line(call.append(");").toString());
        out.beginBlock("for (" + list + " group : groups)");
        out.line("result.addAll(group);");
        out.endBlock();
        out.endBlock();
    }

    private void emitScalarVisit(JavaWriter out, InputPathPlan plan, String visit) {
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
            String condition = scalarCondition(step, i);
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

    private static String scalarCondition(PathSegment step, int i) {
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

    private void emitGroupType(JavaWriter out, String group) {
        out.beginBlock("private static final class " + group + " extends java.util.ArrayList<Object>");
        out.line("private final " + group + " parent;");
        out.line("private boolean attached;");
        out.beginBlock(group + "()");
        out.line("this.parent = null;");
        out.line("this.attached = true;");
        out.endBlock();
        out.beginBlock(group + "(" + group + " parent)");
        out.line("this.parent = parent;");
        out.endBlock();
        out.line("@Override");
        out.beginBlock("public boolean add(Object value)");
        out.beginBlock("if (!attached && parent != null)");
        out.line("parent.add(this);");
        out.line("attached = true;");
        out.endBlock();
        out.line("return super.add(value);");
        out.endBlock();
        out.endBlock();
    }

    private void emitStateType(JavaWriter out, String state, String group) {
        out.beginBlock("private static final class " + state);
        out.line("final int step;");
        out.line(group + " group;");
        out.line("boolean matched;");
        out.line("boolean newGroup;");
        out.beginBlock(state + "(int step, " + group + " group, boolean newGroup)");
        out.line("this.step = step;");
        out.line("this.group = group;");
        out.line("this.newGroup = newGroup;");
        out.endBlock();
        out.endBlock();
    }

    private void emitMatchType(JavaWriter out, String match) {
        out.beginBlock("private static final class " + match);
        out.line("Object value;");
        out.line(match + " next;");
        out.beginBlock(match + "(Object value)");
        out.line("this.value = value;");
        out.endBlock();
        out.beginBlock("static void bind(" + match + " first, Object value)");
        out.beginBlock("for (" + match + " item = first; item != null; )");
        out.line(match + " next = item.next;");
        out.line("item.value = value;");
        out.line("item.next = null;");
        out.line("item = next;");
        out.endBlock();
        out.endBlock();
        out.endBlock();
    }

    private void emitStateEntry(JavaWriter out, InputPathPlan plan, String helper,
                               String visit, String flatten, String group, String state) {
        String list = "java.util.List<" + plan.value.type() + ">";
        out.beginBlock("private void " + helper
                + "(org.sjf4j.binding.StreamingParser parser, " + list + " result) throws java.io.IOException");
        out.line(group + " groups = new " + group + "();");
        out.line("java.util.ArrayList<" + state + "> states = new java.util.ArrayList<>();");
        out.line("states.add(new " + state + "(" + plan.descendant + ", groups, false));");
        out.line(visit + "(parser, states, false);");
        out.line(flatten + "(groups, result);");
        out.endBlock();
    }

    private void emitStateVisit(JavaWriter out, InputPathPlan plan, String visit,
                                String childStates, String group, String state, String match) {
        String config = reads.readConfigExpression();
        out.beginBlock("private Object " + visit
                + "(org.sjf4j.binding.StreamingParser parser, java.util.ArrayList<" + state
                + "> states, boolean capture) throws java.io.IOException");
        out.beginBlock("if (states.isEmpty())");
        out.line("return capture ? parser.readRaw(" + config + ") : null;");
        out.endBlock();
        out.line("boolean allDescendant = " + !hasConsecutiveDescendant(plan) + ";");
        out.beginBlock("for (" + state + " state : states)");
        out.beginBlock("if (!(" + descendantCondition(plan, "state.step") + "))");
        out.line("allDescendant = false;");
        out.line("break;");
        out.endBlock();
        out.endBlock();
        out.line("java.util.ArrayList<" + state + "> recursive = allDescendant ? states : new java.util.ArrayList<>();");
        out.line("java.util.ArrayList<" + state + "> selectors = new java.util.ArrayList<>();");
        out.line(match + " firstMatch = null;");
        out.line(match + " lastMatch = null;");
        out.beginBlock("for (" + state + " state : states)");
        out.line("int step = state.step;");
        out.line(group + " group = state.group;");
        out.line("boolean descendant = false;");
        out.beginBlock("while (" + descendantCondition(plan) + ")");
        out.beginBlock("if (!allDescendant || step != state.step)");
        out.line("recursive.add(step == state.step ? state : new " + state + "(step, group, false));");
        out.endBlock();
        out.line("step++;");
        out.line("descendant = true;");
        out.endBlock();
        out.beginBlock("if (step == " + plan.segments.length + ")");
        out.line(match + " match = new " + match + "(null);");
        out.line("group.add(match);");
        out.beginBlock("if (firstMatch == null)");
        out.line("firstMatch = match;");
        out.endBlock(" else {");
        out.indent();
        out.line("lastMatch.next = match;");
        out.endBlock();
        out.line("lastMatch = match;");
        out.endBlock(" else {");
        out.indent();
        out.line("selectors.add(descendant ? new " + state + "(step, group, true) : state);");
        out.endBlock();
        out.endBlock();

        out.line("org.sjf4j.JsonType shape = parser.peek();");
        out.beginBlock("if (firstMatch != null && (shape.isObject() || shape.isArray()) && "
                + scalarTarget(plan.value) + ")");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("Streaming Descendant requires a scalar selected value") + ");");
        out.endBlock();

        out.beginBlock("if (!shape.isObject() && !shape.isArray())");
        out.beginBlock("if (capture)");
        out.line("Object raw = parser.readRaw(" + config + ");");
        out.beginBlock("if (firstMatch != null)");
        out.line("Object bound = " + reads.readRawExpression(plan.value, "raw", out) + ";");
        out.line(match + ".bind(firstMatch, bound);");
        out.endBlock();
        out.line("return raw;");
        out.endBlock();
        out.beginBlock("if (firstMatch != null)");
        out.line("Object bound = " + reads.readExpression(plan.value, "parser") + ";");
        out.line(match + ".bind(firstMatch, bound);");
        out.endBlock(" else {");
        out.indent();
        out.line("parser.skip();");
        out.endBlock();
        out.line("return null;");
        out.endBlock();

        out.line("boolean captureContainer = capture || firstMatch != null;");
        out.beginBlock("if (shape.isObject())");
        out.line("java.util.LinkedHashMap<String, Object> raw = captureContainer ? new java.util.LinkedHashMap<>() : null;");
        out.line("parser.beginObject();");
        out.line("String name;");
        out.beginBlock("while ((name = parser.nextName()) != null)");
        out.line("java.util.ArrayList<" + state + "> next = "
                + childStates + "(recursive, selectors, true, name, 0L);");
        out.beginBlock("if (captureContainer)");
        out.line("Object child = next.isEmpty() ? parser.readRaw(" + config + ") : "
                + visit + "(parser, next, true);");
        out.line("raw.put(name, child);");
        out.endBlock(" else {");
        out.indent();
        out.beginBlock("if (next.isEmpty())");
        out.line("parser.skip();");
        out.endBlock(" else {");
        out.indent();
        out.line(visit + "(parser, next, false);");
        out.endBlock();
        out.endBlock();
        out.endBlock();
        if (!scalarTarget(plan.value)) {
            out.beginBlock("if (firstMatch != null)");
            out.line("Object bound = " + reads.readRawExpression(plan.value, "raw", out) + ";");
            out.line(match + ".bind(firstMatch, bound);");
            out.endBlock();
        }
        out.line("return raw;");
        out.endBlock(" else {");
        out.indent();
        out.line("java.util.ArrayList<Object> raw = captureContainer ? new java.util.ArrayList<>() : null;");
        out.line("parser.beginArray();");
        out.line("long index = 0L;");
        out.beginBlock("while (parser.nextElement())");
        out.line("java.util.ArrayList<" + state + "> next = "
                + childStates + "(recursive, selectors, false, null, index);");
        out.beginBlock("if (captureContainer)");
        out.line("Object child = next.isEmpty() ? parser.readRaw(" + config + ") : "
                + visit + "(parser, next, true);");
        out.line("raw.add(child);");
        out.endBlock(" else {");
        out.indent();
        out.beginBlock("if (next.isEmpty())");
        out.line("parser.skip();");
        out.endBlock(" else {");
        out.indent();
        out.line(visit + "(parser, next, false);");
        out.endBlock();
        out.endBlock();
        out.line("index++;");
        out.endBlock();
        if (!scalarTarget(plan.value)) {
            out.beginBlock("if (firstMatch != null)");
            out.line("Object bound = " + reads.readRawExpression(plan.value, "raw", out) + ";");
            out.line(match + ".bind(firstMatch, bound);");
            out.endBlock();
        }
        out.line("return raw;");
        out.endBlock();
        out.endBlock();
    }

    private void emitChildStates(JavaWriter out, InputPathPlan plan, String helper, String state, String group) {
        out.beginBlock("private java.util.ArrayList<" + state + "> " + helper
                + "(java.util.ArrayList<" + state + "> recursive, java.util.ArrayList<" + state
                + "> selectors, boolean object, String name, long index)");
        out.line("java.util.ArrayList<" + state + "> next = null;");
        out.beginBlock("for (" + state + " active : selectors)");
        out.beginBlock("switch (active.step)");
        for (int i = plan.descendant + 1; i < plan.segments.length; i++) {
            PathSegment step = plan.segments[i];
            if (step instanceof PathSegment.Descendant) continue;
            out.line("case " + i + ":");
            out.indent();
            if (step instanceof PathSegment.Name) {
                out.beginBlock("if (object && !active.matched && "
                        + JavaWriter.stringLiteral(((PathSegment.Name) step).name) + ".equals(name))");
                out.line("active.matched = true;");
                out.beginBlock("if (active.newGroup)");
                out.line("active.group = new " + group + "(active.group);");
                out.line("active.newGroup = false;");
                out.endBlock();
                out.beginBlock("if (next == null)");
                out.line("next = new java.util.ArrayList<>(recursive);");
                out.endBlock();
                out.line("next.add(new " + state + "(" + (i + 1) + ", active.group, false));");
                out.endBlock();
            } else if (step instanceof PathSegment.Index) {
                out.beginBlock("if (!object && index == " + ((PathSegment.Index) step).index + "L)");
                out.beginBlock("if (active.newGroup)");
                out.line("active.group = new " + group + "(active.group);");
                out.line("active.newGroup = false;");
                out.endBlock();
                out.beginBlock("if (next == null)");
                out.line("next = new java.util.ArrayList<>(recursive);");
                out.endBlock();
                out.line("next.add(new " + state + "(" + (i + 1) + ", active.group, false));");
                out.endBlock();
            } else if (step instanceof PathSegment.Wildcard) {
                out.beginBlock("if (active.newGroup)");
                out.line("active.group = new " + group + "(active.group);");
                out.line("active.newGroup = false;");
                out.endBlock();
                out.beginBlock("if (next == null)");
                out.line("next = new java.util.ArrayList<>(recursive);");
                out.endBlock();
                out.line("next.add(new " + state + "(" + (i + 1) + ", active.group, false));");
            } else if (step instanceof PathSegment.Slice) {
                out.beginBlock("if (" + arraySliceCondition((PathSegment.Slice) step) + ")");
                out.beginBlock("if (active.newGroup)");
                out.line("active.group = new " + group + "(active.group);");
                out.line("active.newGroup = false;");
                out.endBlock();
                out.beginBlock("if (next == null)");
                out.line("next = new java.util.ArrayList<>(recursive);");
                out.endBlock();
                out.line("next.add(new " + state + "(" + (i + 1) + ", active.group, false));");
                out.endBlock();
            }
            out.line("break;");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        out.line("break;");
        out.dedent();
        out.endBlock();
        out.endBlock();
        out.line("return next == null ? recursive : next;");
        out.endBlock();
    }

    private void emitFlatten(JavaWriter out, InputPathPlan plan, String flatten, String group, String match) {
        String list = "java.util.List<" + plan.value.type() + ">";
        out.line("@SuppressWarnings(\"unchecked\")");
        out.beginBlock("private void " + flatten + "(" + group + " groups, " + list + " result)");
        out.beginBlock("for (Object item : groups)");
        out.beginBlock("if (item instanceof " + group + ")");
        out.line(flatten + "((" + group + ") item, result);");
        out.endBlock(" else {");
        out.indent();
        String type = plan.value.type().toString();
        String cast = "Object".equals(type) || "java.lang.Object".equals(type)
                ? "" : "(" + type + ") ";
        out.line("result.add(" + cast + "((" + match + ") item).value);");
        out.endBlock();
        out.endBlock();
        out.endBlock();
    }

    private static String descendantCondition(InputPathPlan plan) {
        return descendantCondition(plan, "step");
    }

    private static String descendantCondition(InputPathPlan plan, String variable) {
        StringBuilder condition = new StringBuilder();
        for (int i = plan.descendant; i < plan.segments.length; i++) {
            if (!(plan.segments[i] instanceof PathSegment.Descendant)) continue;
            if (condition.length() != 0) condition.append(" || ");
            condition.append(variable).append(" == ").append(i);
        }
        return condition.length() == 0 ? "false" : condition.toString();
    }

    private static boolean hasConsecutiveDescendant(InputPathPlan plan) {
        for (int i = plan.descendant; i + 1 < plan.segments.length; i++) {
            if (plan.segments[i] instanceof PathSegment.Descendant
                    && plan.segments[i + 1] instanceof PathSegment.Descendant) return true;
        }
        return false;
    }

    private static String arraySliceCondition(PathSegment.Slice slice) {
        long start = slice.start == null ? 0 : slice.start;
        long stride = slice.step == null ? 1 : slice.step;
        return "!object"
                + (start == 0 ? "" : " && index >= " + start + "L")
                + (slice.end == null ? "" : " && index < " + slice.end + "L")
                + (stride == 1 ? "" : " && (index - " + start + "L) % " + stride + "L == 0");
    }
}
