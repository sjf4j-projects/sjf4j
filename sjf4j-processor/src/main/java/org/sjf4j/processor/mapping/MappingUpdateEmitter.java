package org.sjf4j.processor.mapping;

import org.sjf4j.processor.mapping.target.TargetPlan;
import org.sjf4j.annotation.mapping.ArrayPolicy;
import org.sjf4j.annotation.mapping.ObjectPolicy;
import org.sjf4j.annotation.mapping.NullValuePolicy;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import java.util.Map;
import javax.lang.model.type.TypeMirror;

/** Emits assignment and collection/object update policies, delegating structural writes. */
final class MappingUpdateEmitter {

    private final TypeSystem types;
    private final MappingReadEmitter sourceReads;
    private final MappingWriteEmitter writes;
    private final MappingEmitter.ConversionWriter conversions;

    MappingUpdateEmitter(TypeSystem types, MappingReadEmitter sourceReads,
                         MappingWriteEmitter writes, MappingEmitter.ConversionWriter conversions) {
        this.types = types;
        this.sourceReads = sourceReads;
        this.writes = writes;
        this.conversions = conversions;
    }

    boolean emitDirectMapUpdate(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            MappingCompiler.Assignment assignment,
            String target,
            GeneratedClass generated) {

        MappingPlan plan =
                compiled.plan();

        TargetPlan destination =
                assignment.target();

        MappingCompiler.Value mapped =
                assignment.value();

        if (assignment.kind() != MappingCompiler.Assignment.Kind.DIRECT_MAP_UPDATE) return false;

        NodeAccess access = destination.propertyAccess();

        boolean wrappedOwner = mapped.read().hasOptionalOwner(types);
        String source;
        if (wrappedOwner) {
            String present = names.newName("sourcePresent");
            out.line("boolean " + present + " = false;");
            source = sourceReads.emitRead(out, names, mapped.read(),
                    MappingEmissionSupport.rootKnownNonNull(plan), false, null, present, true);
            out.beginBlock("if (" + present + ")");
        } else {
            source = sourceReads.emitRead(out, names, mapped.read(),
                    MappingEmissionSupport.rootKnownNonNull(plan));
        }

        boolean ignoreNull =
                plan.policy().nulls == NullValuePolicy.IGNORE;

        MappingPlan.Rule rule =
                assignment.rule();

        ObjectPolicy policy = plan.objectPolicy(rule);

        if (ignoreNull) {
            out.beginBlock(
                    "if (" +
                            source +
                            " != null)");
        } else {
            out.beginBlock(
                    "if (" +
                            source +
                            " == null)");

            writes.emitNodeWrite(
                    out,
                    target,
                    destination.expression(),
                    null,
                    access,
                    "null");

            out.endBlock();
            out.beginBlock("else");
        }

        String existing =
                names.newName(
                        "existing");

        out.line(
                JavaExpressions.boxedType(types,
                        access.readType()) +
                        " " +
                        existing +
                        " = " +
                        writes.readTargetExpression(
                                target,
                                destination.expression(),
                                access) +
                        ";");

        out.beginBlock(
                "if (" +
                        existing +
                        " == null)");

        if (policy != ObjectPolicy.PUT_IF_PRESENT) {
            String value =
                    conversions.emit(
                            out,
                            names,
                            plan,
                            mapped.conversion(),
                            source,
                            mapped.read()
                                    .type(),
                            destination.type(),
                            true,
                            generated);

            writes.emitNodeWrite(
                    out,
                    target,
                    destination.expression(),
                    null,
                    access,
                    value);
        }

        out.endBlock();
        out.beginBlock("else");

        conversions.emitMapUpdate(
                out,
                names,
                plan,
                mapped.conversion(),
                source,
                mapped.read()
                        .type(),
                destination.type(),
                existing,
                policy,
                true,
                generated);

        out.endBlock();
        out.endBlock();
        if (wrappedOwner) out.endBlock();

        return true;
    }

    void emitAssignment(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            MappingCompiler.Assignment assignment,
            String target,
            String value) {

        TargetPlan destination =
                assignment.target();

        if (assignment.kind() == MappingCompiler.Assignment.Kind.PATH) {

            writes.emitPathWrite(
                    out,
                    names,
                    destination,
                    target,
                    value);

            return;
        }

        emitPropertyAssignment(
                out,
                names,
                compiled,
                assignment,
                target,
                value);
    }

    private void emitPropertyAssignment(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            MappingCompiler.Assignment assignment,
            String target,
            String value) {

        TargetPlan destination =
                assignment.target();

        NodeAccess access =
                destination.propertyAccess();

        TypeMirror targetType =
                destination.type();

        MappingPlan plan =
                compiled.plan();

        MappingPlan.Rule rule =
                assignment.rule();

        boolean ignoreNull = plan.policy().nulls == NullValuePolicy.IGNORE;

        if (assignment.kind() == MappingCompiler.Assignment.Kind.ARRAY_UPDATE) {

            ArrayPolicy arrayPolicy = plan.arrayPolicy(rule);

            emitArrayUpdate(out, names, destination, target, value,
                    assignment.arrayTargetKind, arrayPolicy, ignoreNull);

            return;
        }

        if (assignment.kind() == MappingCompiler.Assignment.Kind.OBJECT_UPDATE) {

            ObjectPolicy objectPolicy = plan.objectPolicy(rule);
            emitObjectUpdate(out, names, destination, target, value, objectPolicy, ignoreNull);

            return;
        }

        // A proven primitive read cannot be null. Guarding it generates
        // unnecessary boxing and an always-true check under IGNORE.
        boolean primitiveValue = sourceReads.isDirectPrimitiveRead(plan, assignment.value(), false);
        if ((ignoreNull || targetType.getKind().isPrimitive()) && !primitiveValue) {
            out.beginBlock("if (" + value + " != null)");
            writes.emitNodeWrite(out, target, destination.expression(), null, access, value);

            out.endBlock();

        } else {
            writes.emitNodeWrite(out, target, destination.expression(), null, access, value);
        }
    }

    private void emitArrayUpdate(JavaWriter out, NameAllocator names, TargetPlan destination,
                                 String target, String value, CompiledNodeKind existingKind, ArrayPolicy policy, boolean ignoreNull) {
        NodeAccess access = destination.propertyAccess();

        value = materialize(
                out,
                names,
                destination.type(),
                value);

        if (ignoreNull) {
            out.beginBlock(
                    "if (" +
                            value +
                            " != null)");
        } else {
            out.beginBlock(
                    "if (" +
                            value +
                            " == null)");

            writes.emitNodeWrite(
                    out,
                    target,
                    destination.expression(),
                    null,
                    access,
                    "null");

            out.endBlock();

            out.beginBlock("else");
        }

        String existing =
                names.newName(
                        "existing");

        out.line(
                JavaExpressions.boxedType(types,
                        access.readType()) +
                        " " +
                        existing +
                        " = " +
                        writes.readTargetExpression(
                                target,
                                destination.expression(),
                                access) +
                        ";");

        out.beginBlock(
                "if (" +
                        existing +
                        " == null)");

        writes.emitNodeWrite(
                out,
                target,
                destination.expression(),
                null,
                access,
                value);

        out.endBlock();

        out.beginBlock("else");

        emitArrayContentsUpdate(
                out,
                names,
                existing,
                value,
                existingKind,
                policy);

        out.endBlock();

        out.endBlock();
    }

    void emitArrayContentsUpdate(
            JavaWriter out,
            NameAllocator names,
            String target,
            String value,
            CompiledNodeKind targetKind,
            ArrayPolicy policy) {

        if (policy == ArrayPolicy.ADD) {
            out.line(
                    target +
                            ".addAll(" +
                            value +
                            ");");

            return;
        }

        if (targetKind ==
                CompiledNodeKind.ARRAY_ARRAY) {

            out.beginBlock(
                    "if (" +
                            value +
                            ".length > " +
                            target +
                            ".length)");
            out.line(
                    "throw new org.sjf4j.exception.BindingException(" +
                            JavaWriter.stringLiteral(
                                    "ArrayPolicy.SET source length exceeds target array length") +
                            ");");
            out.endBlock();

            String index =
                    names.newName("i");

            out.line(
                    "for (int " +
                            index +
                            " = 0; " +
                            index +
                            " < " +
                            value +
                            ".length; " +
                            index +
                            "++) {");
            out.indent();
            out.line(
                    target +
                            "[" +
                            index +
                            "] = " +
                            value +
                            "[" +
                            index +
                            "];");
            out.dedent();
            out.line("}");

            return;
        }

        String index =
                names.newName("i");

        out.line(
                "for (int " +
                        index +
                        " = 0; " +
                        index +
                        " < " +
                        value +
                        ".size(); " +
                        index +
                        "++) {");
        out.indent();
        out.beginBlock(
                "if (" +
                        index +
                        " < " +
                        target +
                        ".size())");

        if (targetKind ==
                CompiledNodeKind.ARRAY_LIST) {
            out.line(
                    target +
                            ".set(" +
                            index +
                            ", " +
                            value +
                            ".get(" +
                            index +
                            "));");
        } else {
            out.line(
                    target +
                            ".set(" +
                            index +
                            ", " +
                            value +
                            ".getNode(" +
                            index +
                            "));");
        }

        out.endBlock();
        out.beginBlock("else");

        if (targetKind ==
                CompiledNodeKind.ARRAY_LIST) {
            out.line(
                    target +
                            ".add(" +
                            value +
                            ".get(" +
                            index +
                            "));");
        } else {
            out.line(
                    target +
                            ".add(" +
                            value +
                            ".getNode(" +
                            index +
                            "));");
        }

        out.endBlock();
        out.dedent();
        out.line("}");
    }

    String materialize(
            JavaWriter out,
            NameAllocator names,
            TypeMirror type,
            String value) {

        String result =
                names.newName(
                        "converted");

        out.line(
                JavaExpressions.boxedType(types, type) +
                        " " +
                        result +
                        " = " +
                        value +
                        ";");

        return result;
    }

    private void emitObjectUpdate(
            JavaWriter out,
            NameAllocator names,
            TargetPlan destination,
            String target,
            String value,
            ObjectPolicy policy,
            boolean ignoreNull) {

        NodeAccess access =
                destination.propertyAccess();

        if (ignoreNull) {
            out.beginBlock(
                    "if (" +
                            value +
                            " != null)");
        } else {
            out.beginBlock(
                    "if (" +
                            value +
                            " == null)");

            writes.emitNodeWrite(
                    out,
                    target,
                    destination.expression(),
                    null,
                    access,
                    "null");

            out.endBlock();

            out.beginBlock("else");
        }

        String existing =
                names.newName(
                        "existing");

        out.line(
                JavaExpressions.boxedType(types,
                        access.readType()) +
                        " " +
                        existing +
                        " = " +
                        writes.readTargetExpression(
                                target,
                                destination.expression(),
                                access) +
                        ";");

        out.beginBlock(
                "if (" +
                        existing +
                        " == null)");

        if (policy != ObjectPolicy.PUT_IF_PRESENT) {
            writes.emitNodeWrite(
                    out,
                    target,
                    destination.expression(),
                    null,
                    access,
                    value);
        }

        out.endBlock();

        out.beginBlock("else");

        if (policy == ObjectPolicy.PUT_IF_ABSENT) {

            String entry =
                    names.newName("entry");

            out.line(
                    "for (Object " +
                            entry +
                            " : ((java.util.Map) " +
                            value +
                            ").entrySet()) {");

            out.indent();

            out.beginBlock(
                    "if (!((java.util.Map) " +
                            existing +
                            ").containsKey(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey()) || " +
                            "((java.util.Map) " +
                            existing +
                            ").get(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey()) == null)");

            out.line(
                    "((java.util.Map) " +
                            existing +
                            ").put(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey(), " +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getValue());");

            out.endBlock();

            out.dedent();
            out.line("}");

        } else if (policy == ObjectPolicy.PUT_IF_PRESENT) {

            String entry =
                    names.newName("entry");

            out.line(
                    "for (Object " +
                            entry +
                            " : ((java.util.Map) " +
                            value +
                            ").entrySet()) {");

            out.indent();

            out.beginBlock(
                    "if (((java.util.Map) " +
                            existing +
                            ").containsKey(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey()) && " +
                            "((java.util.Map) " +
                            existing +
                            ").get(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey()) != null)");

            out.line(
                    "((java.util.Map) " +
                            existing +
                            ").put(" +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getKey(), " +
                            "((java.util.Map.Entry) " +
                            entry +
                            ").getValue());");

            out.endBlock();

            out.dedent();
            out.line("}");

        } else {
            /*
             * PUT
             */
            out.line(
                    existing +
                            ".putAll(" +
                            value +
                            ");");
        }

        out.endBlock();

        out.endBlock();
    }

}
