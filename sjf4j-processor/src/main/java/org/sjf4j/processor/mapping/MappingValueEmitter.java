package org.sjf4j.processor.mapping;

import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.annotation.mapping.NullValuePolicy;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.type.TypeSystem;

/** Emits a resolved source value and delegates its conversion or computation. */
final class MappingValueEmitter {

    private final TypeSystem types;
    private final NodeReadEmitter reads;
    private final MappingReadEmitter sourceReads;
    private final MappingComputeEmitter computes;
    private final MappingEmitter.ConversionWriter conversions;

    MappingValueEmitter(TypeSystem types, MappingReadEmitter sourceReads,
                        MappingEmitter.ConversionWriter conversions) {
        this.types = types;
        this.reads = new NodeReadEmitter(types);
        this.sourceReads = sourceReads;
        this.computes = new MappingComputeEmitter(types, sourceReads);
        this.conversions = conversions;
    }

    String emitValue(
            JavaWriter out,
            NameAllocator names,
            MappingPlan plan,
            MappingCompiler.Value value,
            GeneratedClass generated) {
        return emitValue(out, names, plan, value, generated, false);
    }

    String emitValue(
            JavaWriter out,
            NameAllocator names,
            MappingPlan plan,
            MappingCompiler.Value value,
            GeneratedClass generated,
            boolean constructorArgument) {

        switch (value.kind()) {
            case READ: {
                MappingCompiler.Read read =
                        value.read();

                if (requiresPresentValue(plan, value, constructorArgument)) {
                    String present = names.newName("sourcePresent");
                    out.line("boolean " + present + " = false;");
                    return emitPresentValue(out, names, plan, value, generated, present, constructorArgument);
                }

                // A direct primitive leaf need not be boxed. For constructor
                // arguments, a missing parent supplies the primitive default;
                // for updates, only a non-null single-source direct read is
                // eligible so null-ignore semantics remain unchanged.
                boolean primitiveDirect =
                        sourceReads.isDirectPrimitiveRead(plan, value, constructorArgument);

                // MapStruct-style parent presence: do not invoke a mapping
                // method when its source parent is absent. A present parent
                // still invokes the method even when the leaf value is null.
                // VALUE_CODEC conversions intentionally retain their existing
                // null contract.
                boolean method = value.conversion() != null &&
                        value.conversion().kind() == ConverterResolver.Conversion.Kind.METHOD;
                boolean wrappedParent = !read.rootValue() && (types.nodeKind(read.rootType()).isOptional()
                        || types.isObject(read.rootType()));
                boolean nullableParent = method &&
                        !read.rootType().getKind().isPrimitive() &&
                        (wrappedParent || !MappingEmissionSupport.rootKnownNonNull(plan) || read.steps().size() > 1);

                if (nullableParent && !wrappedParent && read.steps().size() <= 1) {
                    // A qualified multi-source root/property read needs only
                    // one guard. Read the leaf and convert in that same block.
                    String converted = names.newName(convertedHint(read));
                    out.line(JavaExpressions.boxedType(types, value.type()) + " " + converted + " = null;");
                    out.beginBlock("if (" + read.root().getSimpleName() + " != null)");
                    String source = sourceReads.emitRead(out, names, read, true, primitiveDirect);
                    String expression = conversions.emit(out, names, plan,
                            value.conversion(), source, read.type(), value.type(), read.rootValue(), generated);
                    out.line(converted + " = " + expression + ";");
                    out.endBlock();
                    return converted;
                }

                String reached = null;
                if (nullableParent) {
                    // For multi-step reads, a null leaf is different from a
                    // missing intermediate parent. Record whether the final
                    // accessor ran rather than checking its returned value.
                    reached = names.newName("sourcePresent");
                    out.line("boolean " + reached + " = false;");
                }

                String source = sourceReads.emitRead(out, names, read, MappingEmissionSupport.rootKnownNonNull(plan),
                        primitiveDirect, null, reached);

                if (reached != null) {
                    String converted = names.newName(convertedHint(read));
                    out.line(JavaExpressions.boxedType(types, value.type()) + " " + converted + " = null;");
                    out.beginBlock("if (" + reached + ")");
                    String expression = conversions.emit(out, names, plan,
                            value.conversion(), source, read.type(), value.type(), false, generated);
                    out.line(converted + " = " + expression + ";");
                    out.endBlock();
                    return converted;
                }

                return conversions.emit(out, names, plan, value.conversion(),
                        source, read.type(), value.type(), sourceReads.readKnownNonNull(plan, read), generated);
            }

            case COMPUTE:
                return computes.emitCompute(
                        out,
                        names,
                        plan,
                        value);

            default:
                throw new AssertionError(
                        value.kind());
        }
    }

    /**
     * Presence belongs to the source location. Optional conversions need it
     * even under SET; a direct Object assignment under IGNORE must also
     * distinguish a physically present wrapper from a logical value.
     */
    boolean requiresPresentValue(MappingPlan plan, MappingCompiler.Value value, boolean constructorArgument) {
        if (value.kind() != MappingCompiler.Value.Kind.READ) return false;
        return value.conversion().optionalConversion()
                || !constructorArgument && (value.read().hasTransparentOwner(types)
                || ignoresLogicalSourceNull(plan, value));
    }

    private boolean ignoresLogicalSourceNull(MappingPlan plan, MappingCompiler.Value value) {
        return plan.policy().nulls == NullValuePolicy.IGNORE
                && (value.conversion().optionalConversion()
                || value.conversion().kind() == ConverterResolver.Conversion.Kind.DIRECT
                && types.isObject(value.read().type()));
    }

    /** Reads the source once and computes the assignment's presence flag. */
    String emitPresentSource(JavaWriter out, NameAllocator names, MappingPlan plan,
                             MappingCompiler.Value value, String present, boolean constructorArgument) {
        MappingCompiler.Read read = value.read();
        String source = sourceReads.emitRead(out, names, read,
                MappingEmissionSupport.rootKnownNonNull(plan), false, null, present, true);
        if (read.rootValue()) out.line(present + " = true;");
        if (!constructorArgument && ignoresLogicalSourceNull(plan, value)
                && !read.type().getKind().isPrimitive()) {
            out.line(present + " = " + present + " && !(" + reads.logicalNull(read.type(), source) + ");");
        }
        return source;
    }

    /** Keeps missing constructor arguments distinct from a converted empty wrapper. */
    String emitPresentValue(JavaWriter out, NameAllocator names, MappingPlan plan,
                             MappingCompiler.Value value, GeneratedClass generated,
                             String present, boolean constructorArgument) {
        MappingCompiler.Read read = value.read();
        String source = emitPresentSource(out, names, plan, value, present, constructorArgument);
        String converted = names.newName(convertedHint(read));
        out.line(JavaExpressions.boxedType(types, value.type()) + " " + converted + " = null;");
        out.beginBlock("if (" + present + ")");
        String expression = conversions.emit(out, names, plan, value.conversion(), source,
                read.type(), value.type(), sourceReads.readKnownNonNull(plan, read), generated);
        out.line(converted + " = " + expression + ";");
        out.endBlock();
        return converted;
    }

    private static String convertedHint(MappingCompiler.Read read) {
        if (read.steps().isEmpty()) return "converted";
        PathSegment segment = read.steps().get(read.steps().size() - 1).segment();
        return segment instanceof PathSegment.Name
                ? NameHints.lowerCamel(((PathSegment.Name) segment).name) + "Converted"
                : "converted";
    }
}
