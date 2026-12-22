package org.sjf4j.processor.binding;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.code.GeneratedClass;

/**
 * Binding-specific realization of shared backend metadata.
 *
 * <p>This is where Native/Portable read and write strategies are selected.
 * BackendDescriptor itself remains independent of Compiled Binding.</p>
 */
final class BindingBackendPlan {

    private final BackendDescriptor descriptor;
    private final NativeReadOperations readOperations;
    private final NativeWriteOperations writeOperations;
    private final boolean directWrite;
    private final String parserType;
    private final String generatorType;

    private BindingBackendPlan(BackendDescriptor descriptor, Implementation implementation) {
        if (descriptor == null) throw new NullPointerException("descriptor");
        if (implementation == null) throw new NullPointerException("implementation");

        this.descriptor = descriptor;
        this.readOperations = NativeReadOperations.forBackend(descriptor.backend(), implementation);
        this.writeOperations = NativeWriteOperations.forBackend(descriptor.backend(), implementation);
        this.parserType = implementation == Implementation.PORTABLE
                ? "org.sjf4j.binding.StreamingParser" : descriptor.parserType();
        this.directWrite = writeOperations != null || implementation == Implementation.PORTABLE
                || descriptor.backend() == Backend.GSON;
        this.generatorType = writeOperations == null && directWrite
                ? "org.sjf4j.binding.StreamingGenerator" : descriptor.generatorType();
    }

    static BindingBackendPlan forImplementation(BackendDescriptor descriptor,
                                                Implementation implementation) {
        return new BindingBackendPlan(descriptor, implementation);
    }

    Backend backend() {
        return descriptor.backend();
    }

    String binderType() {
        return descriptor.binderType();
    }

    String parserType() {
        return parserType;
    }

    String generatorType() {
        return generatorType;
    }

    NativeReadOperations readOperations() {
        return readOperations;
    }

    boolean directWrite() { return directWrite; }

    boolean bufferedWrite() { return writeOperations != null && writeOperations.bufferedOutput(); }

    boolean characterBuffer() {
        if (writeOperations != null) return writeOperations.characterBuffer();
        Backend backend = backend();
        return backend == Backend.SIMPLE || backend == Backend.GSON || backend == Backend.JSONP;
    }

    NativeWriteOperations writeOperations() {
        return writeOperations;
    }

    /** Fastjson2 fixes the native numeric policy once, at construction. */
    void configureBinder(GeneratedClass generated, boolean exactNumbers) {
        boolean fastjson2 = backend() == Backend.FASTJSON2;
        generated.enableBackendBinder(binderType(),
                exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "");
        generated.addField(out -> out.line("private final " + binderType() + " binder;"));
        String policy = fastjson2 ? ".forCompiledRead(" + exactNumbers + ")" : "";
        generated.addConstructorInitializer(out -> {
            out.line("this.binder = "
                    + "org.sjf4j.util.Asserts.notNull(backendBinder, \"backendBinder\")" + policy + ";");
            out.line("if (this.binder.config().exactNumbers != " + exactNumbers
                    + ") throw new IllegalArgumentException(\"CompiledBinder exactNumbers must match Binder config\");");
        });
    }
}
