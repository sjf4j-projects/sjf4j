package org.sjf4j.processor.mapping;

import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.OptionalEmitter;

import org.sjf4j.processor.creator.CreatorEmitter;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.annotation.mapping.ObjectPolicy;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.MethodSignature;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

/** Coordinates compiled mapping method emission, target creation and value assignment. */
public final class MappingEmitter {

    private final CompilationContext context;
    private final TypeSystem types;
    private final NodeReadEmitter reads;
    private final ConversionWriter conversions;
    private final MappingReadEmitter sourceReads;
    private final MappingValueEmitter valueEmitter;
    private final MappingUpdateEmitter updates;
    private final String objectRootAdapter;
    private final String knownObjectRoot;

    MappingEmitter(CompilationContext context, ConversionWriter conversions,
                   MappingCompiler.CompiledMethod compiled) {
        this.context = context;
        this.types = context.types;
        this.reads = new NodeReadEmitter(types);
        this.conversions = conversions;
        MappingPlan plan = compiled.plan();
        this.objectRootAdapter = compiled.objectRootAdapter;
        this.knownObjectRoot = objectRootAdapter == null ? null : plan.primarySource().getSimpleName().toString();
        this.sourceReads = new MappingReadEmitter(context, knownObjectRoot,
                compiled.kind() != MappingCompiler.CompiledMethod.Kind.ROOT
                        && MappingEmissionSupport.guardsLogicalRoot(plan, types));
        MappingWriteEmitter writes = new MappingWriteEmitter(context);
        this.valueEmitter = new MappingValueEmitter(context.types, sourceReads, conversions);
        this.updates = new MappingUpdateEmitter(types, sourceReads, writes, conversions);
    }

    /**
     * Adds one compiled mapper method to the generated class.
     */
    public void emit(MappingCompiler.CompiledMethod compiled, GeneratedClass generated) {
        generated.addMethod(out -> emitMethod(out, compiled, generated));
    }

    private void emitMethod(JavaWriter out, MappingCompiler.CompiledMethod compiled,
                            GeneratedClass generated) {
        MappingPlan plan = compiled.plan();
        ExecutableElement method = plan.method();
        NameAllocator names = generated.names().locals(method);

        out.line("@SuppressWarnings({\"unchecked\", \"rawtypes\"})");
        out.line("@Override");
        out.beginBlock(MethodSignature.override(plan.method(), plan.methodType(), true));
        emitNullRootGuard(out, compiled);

        if (compiled.kind() == MappingCompiler.CompiledMethod.Kind.ROOT) {
            emitRoot(out, names, compiled, generated);
            out.endBlock();
            return;
        }

        if (MappingEmissionSupport.guardsLogicalRoot(plan, types)) {
            out.line("if (" + reads.logicalNull(plan.primarySourceType(),
                    plan.primarySource().getSimpleName().toString()) + ") "
                    + (plan.create() ? "return null;" : "return;"));
        }

        // Automatic single-source object projection has one known root shape.
        // Explicit paths and multi-source mappings keep their existing guards.
        if (objectRootAdapter != null) {
            String shape = names.newName("shape");
            out.line("org.sjf4j.JsonType " + shape + " = " + objectRootAdapter + ".jsonType(" + knownObjectRoot + ");");
            out.line("if (" + shape + " == org.sjf4j.JsonType.NULL) "
                    + (plan.create() ? "return null;" : "return;"));
            out.line("if (!" + shape + ".isObject()) throw new org.sjf4j.exception.NodeException(\"expected object node\");");
        }
        emitObject(out, names, compiled, generated);
        out.endBlock();
    }

    private void emitRoot(JavaWriter out, NameAllocator names, MappingCompiler.CompiledMethod compiled,
                          GeneratedClass generated) {
        MappingCompiler.Read source = compiled.rootSource();
        String sourceValue = sourceReads.emitRead(out, names, source, MappingEmissionSupport.rootKnownNonNull(compiled.plan()));
        boolean sourceKnownNonNull = sourceReads.readKnownNonNull(compiled.plan(), source);
        TypeMirror sourceType = source.type();
        if (compiled.plan().update() && types.nodeKind(sourceType).isOptional()) {
            sourceValue = reads.unwrapOptional(out, names, sourceType, sourceValue, sourceKnownNonNull);
            sourceType = types.unwrapOptionalType(sourceType);
            out.line("if (" + sourceValue + " == null) return;");
            sourceKnownNonNull = true;
        }

        if (compiled.rootKind == MappingCompiler.CompiledMethod.RootKind.CREATE) {

            String value = conversions.emit(out, names, compiled.plan(), compiled.rootConversion(),
                    sourceValue, sourceType, compiled.plan().targetType(), sourceKnownNonNull, generated);
            if (compiled.guardRootConversionNull) {
                out.line("if (" + value + " == null) return "
                        + MappingEmissionSupport.primitiveDefault(compiled.plan().targetType().getKind()) + ";");
            }
            out.line("return " + value + ";");

        } else {
            String target = compiled.plan().targetParameter().getSimpleName().toString();

            CompiledNodeKind targetKind = compiled.rootTargetKind;

            if (compiled.rootKind == MappingCompiler.CompiledMethod.RootKind.ARRAY_UPDATE) {
                String value =
                        conversions.emit(
                                out,
                                names,
                                compiled.plan(),
                                compiled.rootConversion(),
                                sourceValue,
                                sourceType,
                                compiled.plan()
                                        .targetType(),
                                sourceKnownNonNull,
                                generated);

                String materialized = updates.materialize(out, names, compiled.plan().targetType(), value);
                if (compiled.guardRootConversionNull) {
                    out.line("if (" + materialized + " == null) return;");
                }
                updates.emitArrayContentsUpdate(
                        out,
                        names,
                        target,
                        materialized,
                        targetKind,
                        compiled.plan().policy().arrays);

            } else {

                conversions.emitMapUpdate(
                        out,
                        names,
                        compiled.plan(),
                        compiled.rootConversion(),
                        sourceValue,
                        sourceType,
                        compiled.plan()
                                .targetType(),
                        target,
                        compiled.plan().policy().objects,
                        sourceKnownNonNull,
                        generated);
            }

            out.line("return;");
        }
    }

    private void emitObject(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            GeneratedClass generated) {

        MappingPlan plan =
                compiled.plan();

        String target;

        if (plan.create()) {
            target =
                    emitCreateTarget(
                            out,
                            names,
                            compiled,
                            generated);

        } else {
            target =
                    plan.targetParameter()
                            .getSimpleName()
                            .toString();

        }

        for (MappingCompiler.Assignment assignment :
                compiled.assignments()) {

            boolean presentValue = valueEmitter.requiresPresentValue(plan, assignment.value(), false);
            boolean automaticPresence = !presentValue && sourceReads.requiresAutomaticPresence(assignment);

            if (updates.emitDirectMapUpdate(
                    out,
                    names,
                    compiled,
                    assignment,
                    target,
                    generated,
                    automaticPresence)) {
                continue;
            }

            // Direct, single-use property reads can be passed straight to
            // their destination without generating a redundant sourceValue local.
            // Keep locals when a nullable value is tested and written (IGNORE).
            String value = sourceReads.inlineDirectPropertyRead(plan, assignment);
            String present = null;
            if (presentValue || automaticPresence) {
                present = names.newName("sourcePresent");
                out.line("boolean " + present + " = false;");
                MappingCompiler.Value mapped = assignment.value();
                MappingCompiler.Read read = mapped.read();
                String raw = valueEmitter.emitPresentSource(out, names, plan, mapped, present, false);
                out.beginBlock("if (" + present + ")");
                value = conversions.emit(out, names, plan, mapped.conversion(), raw,
                        read.type(), mapped.type(), sourceReads.readKnownNonNull(plan, read), generated);
            } else if (value == null) {
                value = valueEmitter.emitValue(out, names, plan, assignment.value(), generated);
            }

            updates.emitAssignment(
                    out,
                    names,
                    compiled,
                    assignment,
                    target,
                    value);

            if (present != null) out.endBlock();
        }

        MappingDynamicEmitter.emitDynamicSources(
                context,
                out,
                names,
                compiled,
                target,
                knownObjectRoot);

        if (plan.create()) {
            out.line(
                    "return " +
                            target +
                            ";");
        }
    }

    private void emitNullRootGuard(
            JavaWriter out,
            MappingCompiler.CompiledMethod compiled) {

        MappingPlan plan = compiled.plan();
        StringBuilder condition =
                new StringBuilder();

        for (VariableElement source :
                plan.sources()) {

            if (plan.sourceType(source)
                    .getKind()
                    .isPrimitive()) {

                /*
                 * A primitive source means "all sources are null" can never
                 * become true.
                 */
                return;
            }

            if (condition.length() != 0) {
                condition.append(" && ");
            }

            condition.append(
                            source.getSimpleName())
                    .append(" == null");
        }

        if (condition.length() == 0) return;

        if (plan.create()) {
            out.line(
                    "if (" +
                            condition +
                            ") return " + (plan.targetType().getKind().isPrimitive()
                                    ? MappingEmissionSupport.primitiveDefault(plan.targetType().getKind())
                                    : types.nodeKind(plan.targetType()).isOptional()
                                    && !(compiled.kind() == MappingCompiler.CompiledMethod.Kind.ROOT
                                    && compiled.rootConversion().kind() == ConverterResolver.Conversion.Kind.RAW_CAST)
                                    ? OptionalEmitter.empty(types.nodeKind(plan.targetType())) : "null") + ";");

        } else {
            out.line(
                    "if (" +
                            condition +
                            ") return;");
        }
    }

    private String emitCreateTarget(
            JavaWriter out,
            NameAllocator names,
            MappingCompiler.CompiledMethod compiled,
            GeneratedClass generated) {

        CreatorPlan creation =
                compiled.creation();

        if (creation == null) {
            throw new IllegalStateException(
                    "create mapping has no creation strategy");
        }

        String target =
                names.newName("target");

        String targetType =
                creation.targetType()
                        .toString();

        switch (creation.kind()) {
            case NO_ARGS:
                out.line(targetType + " " + target + " = " +
                        CreatorEmitter.expression(creation, java.util.Collections.emptyList(), false) + ";");

                return target;

            case FACTORY: {
                ExecutableElement factory =
                        creation.executable();

                String call = CreatorEmitter.expression(creation, java.util.Collections.emptyList(), false);

                String cast = context.typeUtils.isAssignable(
                        factory.getReturnType(), creation.targetType())
                        ? "" : "(" + targetType + ") ";
                out.line(targetType + " " + target + " = " + cast + call + ";");

                return target;
            }

            case CONSTRUCTOR: {
                List<MappingCompiler.ConstructorArgument> arguments =
                        compiled.constructorArguments();

                String[] values =
                        new String[arguments.size()];

                for (int i = 0;
                     i < arguments.size();
                     i++) {

                    int groupedEnd = sourceReads.adjacentDirectReadEnd(compiled.plan(), arguments, i);
                    if (groupedEnd > i + 1) {
                        sourceReads.emitAdjacentDirectReads(out, names, compiled.plan(),
                                arguments, i, groupedEnd, values);
                        i = groupedEnd - 1;
                        continue;
                    }

                    MappingCompiler.ConstructorArgument argument =
                            arguments.get(i);

                    values[i] =
                            valueEmitter.emitValue(
                                    out,
                                    names,
                                    compiled.plan(),
                                    argument.value(),
                                    generated,
                                    true);

                    if (argument.value().type().getKind().isPrimitive() &&
                            !sourceReads.isDirectPrimitiveRead(compiled.plan(), argument.value(), true)) {
                        // Nullable indexed reads, scalar conversions and custom
                        // converters may produce a boxed result. Evaluate it
                        // exactly once: an expression-valued converter must not
                        // be invoked twice by the null/default branch.
                        String raw = names.newName(NameHints.lowerCamel(argument.name()) + "Raw");
                        out.line(JavaExpressions.boxedType(types, argument.value().type()) + " " + raw +
                                " = " + values[i] + ";");
                        values[i] = "(" + raw + " == null ? " +
                                MappingEmissionSupport.primitiveDefault(argument.value().type().getKind()) +
                                " : " + raw + ")";
                    }
                }

                out.line(targetType + " " + target + " = " +
                        CreatorEmitter.expression(creation, java.util.Arrays.asList(values), false) + ";");

                return target;
            }

            default:
                throw new AssertionError(
                        creation.kind());
        }
    }

    /**
     * Emits conversion of one already-read source value.
     *
     * <p>The implementation may emit local variables, loops or structural
     * mapping code and returns the expression/local name containing the final
     * converted value.</p>
     */
    public interface ConversionWriter {

        String emit(JavaWriter out, NameAllocator names, MappingPlan plan,
                    ConverterResolver.Conversion conversion, String source,
                    TypeMirror sourceType, TypeMirror targetType, boolean sourceKnownNonNull,
                    GeneratedClass generated);

        void emitMapUpdate(JavaWriter out, NameAllocator names, MappingPlan plan,
                           ConverterResolver.Conversion conversion, String source, TypeMirror sourceType,
                           TypeMirror targetType, String target, ObjectPolicy policy, boolean sourceKnownNonNull,
                           GeneratedClass generated);
    }
}
