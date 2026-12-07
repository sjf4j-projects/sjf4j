package org.sjf4j.processor.mapping;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;

import java.util.Map;
import javax.lang.model.type.TypeMirror;

/** Emits dynamic source enumeration and destination writes. */
final class MappingDynamicEmitter {

    private MappingDynamicEmitter() {
    }

    static void emitDynamicSources(
            CompilationContext context,
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            String target,
            String knownObjectRoot) {

        for (MappingCompiler.DynamicSource dynamic :
                compiled.dynamicSources()) {

            String source =
                    dynamic.source()
                            .getSimpleName()
                            .toString();

            TypeMirror sourceType = compiled.plan().sourceType(dynamic.source());
            boolean wrapped = context.types.nodeKind(sourceType).isOptional();
            boolean guard = wrapped || !MappingEmissionSupport.rootKnownNonNull(compiled.plan());
            if (wrapped) {
                source = new NodeReadEmitter(context.types).unwrapOptional(out, names, sourceType,
                        source, MappingEmissionSupport.rootKnownNonNull(compiled.plan()));
                sourceType = context.types.unwrapOptionalType(sourceType);
            }
            if (context.types.isObject(sourceType)
                    && (wrapped || !MappingEmissionSupport.guardsLogicalRoot(compiled.plan(), context.types))) {
                guard = true;
                out.beginBlock("if (!(" + new NodeReadEmitter(context.types).logicalNull(sourceType, source) + "))");
            } else if (guard) {
                out.beginBlock("if (" + source + " != null)");
            }

            switch (dynamic.kind()) {
                case OBJECT_MAP:
                    emitMapDynamicSource(
                            out,
                            names,
                            dynamic,
                            source,
                            target);
                    break;

                case OBJECT_JSON_OBJECT:
                    emitJsonObjectDynamicSource(
                            out,
                            names,
                            dynamic,
                            source,
                            target,
                            false);
                    break;

                case OBJECT_JOJO:
                    emitJsonObjectDynamicSource(
                            out,
                            names,
                            dynamic,
                            source,
                            target,
                            true);
                    break;

                case COMPILE_TIME_UNKNOWN:
                    emitRuntimeDynamicSource(context, out, names, dynamic,
                            sourceType, source, target,
                            source.equals(knownObjectRoot));
                    break;

                default:
                    throw new IllegalStateException(
                            "unsupported JOJO dynamic source " +
                                    dynamic.kind());
            }

            if (guard) out.endBlock();
        }
    }

    private static void emitMapDynamicSource(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.DynamicSource dynamic,
            String source,
            String target) {

        String entry =
                names.newName(
                        "entry");

        out.line(
                "for (java.util.Map.Entry<?, ?> " +
                        entry +
                        " : " +
                        source +
                        ".entrySet()) {");

        out.indent();

        emitDynamicPut(
                out,
                names,
                dynamic,
                target,
                "(String) " + entry + ".getKey()",
                entry + ".getValue()");

        out.dedent();
        out.line("}");
    }

    private static void emitJsonObjectDynamicSource(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.DynamicSource dynamic,
            String source,
            String target,
            boolean dynamicOnly) {

        if (dynamicOnly) {
            out.beginBlock(
                    "if (" +
                            "org.sjf4j.InternalAccess.dynamicMembers(" +
                            source +
                            ") != null)");
        }

        String entry =
                names.newName(
                        "entry");

        String entries =
                dynamicOnly
                        ? "org.sjf4j.InternalAccess.dynamicMembers(" +
                        source +
                        ").entrySet()"
                        : source + ".entrySet()";

        out.line(
                "for (java.util.Map.Entry<String, Object> " +
                        entry +
                        " : " +
                        entries +
                        ") {");

        out.indent();

        emitDynamicPut(
                out,
                names,
                dynamic,
                target,
                entry + ".getKey()",
                entry + ".getValue()");

        out.dedent();
        out.line("}");

        if (dynamicOnly) {
            out.endBlock();
        }
    }

    private static void emitRuntimeDynamicSource(
            CompilationContext context,
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.DynamicSource dynamic,
            TypeMirror sourceType,
            String source,
            String target,
            boolean objectKnown) {

        String adapter = context.metadata.externalNodeReference(sourceType);
        if (adapter != null) {
            if (!objectKnown) {
                String shape = names.newName("shape");
                out.line("org.sjf4j.JsonType " + shape + " = " + adapter + ".jsonType(" + source + ");");
                out.beginBlock("if (" + shape + " != org.sjf4j.JsonType.NULL)");
                out.line("if (!" + shape + ".isObject()) throw new org.sjf4j.exception.NodeException(\"expected object node\");");
            }
            String key = names.newName("memberName");
            String value = names.newName("memberValue");
            out.beginBlock(adapter + ".forEachObject(" + source + ", (" + key + ", " + value + ") ->");
            emitDynamicPut(out, names, dynamic, target, key, value, true);
            out.endBlock(");");
            if (!objectKnown) out.endBlock();
            return;
        }
        String entry = names.newName("entry");
        out.line("for (java.util.Map.Entry<String, Object> " + entry + " : "
                + "org.sjf4j.node.NodeWalker.entrySetInObject(" + source + ")) {");
        out.indent();
        emitDynamicPut(out, names, dynamic, target, entry + ".getKey()", entry + ".getValue()");
        out.dedent();
        out.line("}");
    }

    private static void emitDynamicPut(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.DynamicSource dynamic,
            String target,
            String keyExpression,
            String valueExpression) {
        emitDynamicPut(out, names, dynamic, target, keyExpression, valueExpression, false);
    }

    private static void emitDynamicPut(JavaWriter out, NameAllocator names,
                                       MappingCompiler.DynamicSource dynamic, String target,
                                       String keyExpression, String valueExpression, boolean callback) {
        String key =
                names.newName(
                        "key");

        out.line(
                "String " +
                        key +
                        " = " +
                        keyExpression +
                        ";");

        if (!dynamic.excludedNames()
                .isEmpty()) {

            StringBuilder condition =
                    new StringBuilder();

            for (String excluded :
                    dynamic.excludedNames()) {

                if (condition.length() != 0) {
                    condition.append(" || ");
                }

                condition.append(
                                JavaWriter.stringLiteral(
                                        excluded))
                        .append(".equals(")
                        .append(key)
                        .append(')');
            }

            out.line(
                    "if (" +
                            condition +
                            ") " + (callback ? "return;" : "continue;"));
        }

        out.line(
                target +
                        ".put(" +
                        key +
                        ", " +
                        valueExpression +
                        ");");
    }

}
