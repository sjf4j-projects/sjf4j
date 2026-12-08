package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.Format;
import org.sjf4j.util.Asserts;

/** Compile-time description of one concrete binding backend. */
final class BackendSpec {

    private final Format format;
    private final Backend backend;
    private final String binderType;
    private final String parserType;
    private final String generatorType;

    /*
     * Marker from the native backend library itself. This is deliberately
     * separate from the SJF4J adapter types: an aggregate SJF4J artifact may
     * expose every adapter while leaving third-party JSON/YAML libraries
     * optional. Null means no external library is required.
     */
    private final String libraryMarkerType;

    BackendSpec(Format format, Backend backend, String binderType,
                String parserType, String generatorType, String libraryMarkerType) {
        this.format = Asserts.notNull(format, "format");
        this.backend = Asserts.notNull(backend, "backend");
        this.binderType = Asserts.notNull(binderType, "binderType");
        this.parserType = Asserts.notNull(parserType, "parserType");
        this.generatorType = Asserts.notNull(generatorType, "generatorType");
        this.libraryMarkerType = libraryMarkerType;
    }

    Format format() {
        return format;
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

}

}
