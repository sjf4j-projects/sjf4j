package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.util.Asserts;
import org.sjf4j.processor.code.GeneratedClass;

/** Compile-time description of one concrete binding backend. */
final class BackendSpec {

    private final Backend backend;
    private final String binderType;
    private final String parserType;
    private final String generatorType;
    private final ReadOperations readOperations;
    private final WriteOperations writeOperations;

    /*
     * Marker from the native backend library itself. This is deliberately
     * separate from the SJF4J adapter types: an aggregate SJF4J artifact may
     * expose every adapter while leaving third-party JSON/YAML libraries
     * optional. Null means no external library is required.
     */
    private final String libraryMarkerType;

    BackendSpec(Backend backend, String binderType,
                String parserType, String generatorType, String libraryMarkerType) {
        this(backend, binderType, parserType, generatorType, libraryMarkerType, Implementation.NATIVE_FIRST);
    }

    private BackendSpec(Backend backend, String binderType, String parserType,
                        String generatorType, String libraryMarkerType, Implementation implementation) {
        this.backend = Asserts.notNull(backend, "backend");
        this.binderType = Asserts.notNull(binderType, "binderType");
        this.parserType = Asserts.notNull(parserType, "parserType");
        this.generatorType = Asserts.notNull(generatorType, "generatorType");
        this.readOperations = ReadOperations.forBackend(backend, implementation);
        this.writeOperations = WriteOperations.forBackend(backend, implementation);
        this.libraryMarkerType = libraryMarkerType;
    }

    /** Catalog entries remain immutable; a portable interface gets its own operations. */
    BackendSpec forImplementation(Implementation implementation) {
        if (implementation == Implementation.NATIVE_FIRST) return this;
        return new BackendSpec(backend, binderType, "org.sjf4j.binding.StreamingParser",
                "org.sjf4j.binding.StreamingGenerator", libraryMarkerType, implementation);
    }

    Backend backend() {
        return backend;
    }

    String binderType() {
        return binderType;
    }

    String parserType() {
        return parserType;
    }

    String generatorType() {
        return generatorType;
    }

    String libraryMarkerType() {
        return libraryMarkerType;
    }

    ReadOperations readOperations() {
        return readOperations;
    }

    WriteOperations writeOperations() {
        return writeOperations;
    }

    /** Fastjson2 fixes the native numeric policy once, at construction. */
    void configureBinder(GeneratedClass generated, boolean exactNumbers) {
        boolean fastjson2 = backend == Backend.FASTJSON2;
        generated.enableBackendBinder(binderType,
                fastjson2 && exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "");
        generated.addField(out -> out.line("private final " + binderType + " binder;"));
        String policy = fastjson2 ? ".forCompiledRead(" + exactNumbers + ")" : "";
        generated.addConstructorInitializer(out -> out.line("this.binder = "
                + "org.sjf4j.util.Asserts.notNull(backendBinder, \"backendBinder\")" + policy + ";"));
    }
}
