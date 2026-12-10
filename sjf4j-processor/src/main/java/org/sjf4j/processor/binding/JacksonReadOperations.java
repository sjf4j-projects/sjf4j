package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

/** Jackson portable cursor with prepared names and optional fully native reads. */
final class JacksonReadOperations extends ReadOperations {

    private final boolean jackson2;
    private final boolean nativeFirst;

    JacksonReadOperations(Backend backend, boolean nativeFirst) {
        jackson2 = backend == Backend.JACKSON2;
        this.nativeFirst = nativeFirst;
    }

    @Override
    ReadOperations nativeOperations() {
        return nativeFirst ? new JacksonNativeReadOperations(jackson2) : null;
    }

    @Override
    boolean usesNameMatcher() {
        return true;
    }

    @Override
    String matcherType() {
        return jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher";
    }

    @Override
    boolean supportsDiscriminatorMatcher() {
        return jackson2;
    }

    @Override
    void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        if (!jackson2) throw new UnsupportedOperationException("No native discriminator matcher");
        out.line("private static final org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher "
                + field + " = new org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher("
                + JavaWriter.stringLiteral(key) + ");");
    }
}
