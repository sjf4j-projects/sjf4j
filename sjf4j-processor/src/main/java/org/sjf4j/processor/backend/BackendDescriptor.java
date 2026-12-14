package org.sjf4j.processor.backend;

import org.sjf4j.annotation.Backend;

import java.util.Objects;

/**
 * Immutable compile-time metadata for one concrete SJF4J backend adapter.
 *
 * <p>This descriptor contains no Compiled feature strategy. Native and
 * Portable execution choices belong to the operation that consumes it.</p>
 */
public final class BackendDescriptor {

    private final Backend backend;
    private final String binderType;
    private final String parserType;
    private final String generatorType;
    private final String libraryMarkerType;

    BackendDescriptor(Backend backend, String binderType, String parserType,
                      String generatorType, String libraryMarkerType) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.binderType = Objects.requireNonNull(binderType, "binderType");
        this.parserType = Objects.requireNonNull(parserType, "parserType");
        this.generatorType = Objects.requireNonNull(generatorType, "generatorType");
        this.libraryMarkerType = libraryMarkerType;
    }

    public Backend backend() {
        return backend;
    }

    public String binderType() {
        return binderType;
    }

    public String parserType() {
        return parserType;
    }

    public String generatorType() {
        return generatorType;
    }

    public String libraryMarkerType() {
        return libraryMarkerType;
    }
}
