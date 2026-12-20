package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeNames;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;

/** Coordinates source emission for compiled binder methods and helpers. */
final class BindingEmitter {

    private final ReadEmitter reads;
    private final WriteEmitter writes;
    private final BindingHelperEmitter helpers;
    private boolean stringHelperEmitted;
    private boolean byteOrderFieldEmitted;

    BindingEmitter(CompilationContext context, BindingBackendPlan backend, TypeNames names,
                   BindingCompiler compiler, boolean includeNulls, boolean exactNumbers,
                   boolean allowUnknownProperties, boolean allowNullProperties, String readConfig) {
        this.reads = new ReadEmitter(context, backend, names, compiler, exactNumbers,
                allowUnknownProperties, allowNullProperties, readConfig);
        this.writes = new WriteEmitter(context, backend, names, compiler, includeNulls);
        this.helpers = new BindingHelperEmitter(context, reads, writes, names, compiler);
    }

    void emitMethod(BindingCompiler.CompiledMethod method, GeneratedClass generated) {
        if (reads.packedNames() && !byteOrderFieldEmitted
                && method.plan().direction() == TypePlan.Direction.READ_FROM) {
            String endianField = reads.packedNameGuardField();
            generated.addHelper(endianField, out -> reads.emitPackedNameGuard(out, endianField));
            byteOrderFieldEmitted = true;
        }

        if (method.plan().direction() == TypePlan.Direction.READ_FROM) {
            reads.registerEnums(method.value());
        }
        if (method.plan().direction() == TypePlan.Direction.WRITE_TO) {
            writes.registerEnums(method.value());
            writes.registerWriteOutput(method.plan().writeOutput());
            if (!stringHelperEmitted && writes.needsStringHelper(method.value())) {
                writes.prepareStringHelpers();
                writes.registerStringHelpers(generated);
                stringHelperEmitted = true;
            }
        }

        generated.addMethod(out -> {
            if (method.plan().direction() == TypePlan.Direction.READ_FROM) {
                reads.emitMethod(out, method);
            } else {
                writes.emitMethod(out, method);
            }
        });
    }

    void emitHelper(TypePlan value, GeneratedClass generated) {
        reads.registerEnums(value);
        writes.registerEnums(value);
        helpers.emit(value, generated);
    }

    void emitEnumFields(GeneratedClass generated) {
        reads.emitEnumFields(generated);
        if (writes.hasEnumFields()) writes.registerEnumFields(generated);
    }

}
