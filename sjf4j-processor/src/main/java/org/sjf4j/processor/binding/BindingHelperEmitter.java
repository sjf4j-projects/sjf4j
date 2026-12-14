package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.streaming.StreamingMetadataEmitter;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;

/**
 * Registers generated binder helper methods and their compile-time metadata.
 * Keeps per-instance Codec initialization separate from the method emitter.
 */
final class BindingHelperEmitter {

    private final StreamingMetadataEmitter metadata;
    private final ReadEmitter reads;
    private final WriteEmitter writes;
    private final TypeNames names;
    private final BindingCompiler compiler;

    BindingHelperEmitter(CompilationContext context, ReadEmitter reads, WriteEmitter writes, TypeNames names, BindingCompiler compiler) {
        this.metadata = new StreamingMetadataEmitter(context, names);
        this.reads = reads;
        this.writes = writes;
        this.names = names;
        this.compiler = compiler;
    }

    void emit(TypePlan value, GeneratedClass generated) {
        if (value.direction() == TypePlan.Direction.READ_FROM && reads.registerPortable(generated, value)) return;
        if (value.kind() == TypePlan.Kind.ONE_OF) {
            if (value.direction() == TypePlan.Direction.READ_FROM) {
                emitOneOfRead(value, generated);
                return;
            }
            emitOneOfWriteMetadata(value, generated);
        }
        if (value.isCodec()) {
            metadata.emitCodecMetadata(value, generated);
            return;
        }
        if (!value.helperRequired()) return;

        if (value.direction() == TypePlan.Direction.READ_FROM) {
            emitReadHelper(value, generated);
        } else if (compiler.writeHelper(value)) {
            emitWriteHelper(value, generated);
        }
    }

    private void emitOneOfRead(TypePlan value, GeneratedClass generated) {
        if (value.oneOfByJsonType()) {
            reads.registerOneOfHelpers(generated, value);
            return;
        }
        if (value.oneOfKey() == null) {
            metadata.emitOneOfReadMetadata(value, generated);
            return;
        }

        reads.registerDiscriminatorMatcher(generated, value);
        reads.registerOneOfHelpers(generated, value);
    }

    private void emitOneOfWriteMetadata(TypePlan value, GeneratedClass generated) {
        for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
            TypePlan.OneOfSubtype subtype = value.oneOfSubtypes().get(i);
            if (!subtype.cachedPojo) continue;
            String name = names.field(value, "subtypePojo:" + i,
                    TypeNames.fieldType(subtype.type) + "_POJO_INFO");
            generated.addField(out -> out.line(
                    "private static final org.sjf4j.meta.PojoInfo " + name
                            + " = org.sjf4j.meta.TypeRegistry.requireRegisteredPojoInfo("
                            + subtype.type + ".class);"));
        }
    }

    private void emitReadHelper(TypePlan value, GeneratedClass generated) {
        reads.registerNameMatcherFields(generated, value);
        // Reserve the packed-name fallback helper before source emission.
        reads.prepareHelperNames(value);
        reads.registerHelpers(generated, value);
    }

    private void emitWriteHelper(TypePlan value, GeneratedClass generated) {
        // The streaming-only backend may delegate a whole dynamic graph to Runtime.
        if ((value.kind() == TypePlan.Kind.POJO
                || value.kind() == TypePlan.Kind.JOJO) && writes.usesCompiledNames()) {
            writes.prepareCompiledNames(value);
            writes.registerCompiledNames(generated, value);
        }
        writes.registerHelpers(generated, value);
    }
}
