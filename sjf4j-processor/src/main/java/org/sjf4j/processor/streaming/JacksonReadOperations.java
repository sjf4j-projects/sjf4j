package org.sjf4j.processor.streaming;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

/** Jackson logical cursor with prepared names and optional fully native Jackson 3 reads. */
final class JacksonReadOperations extends ReadOperations {

    private final boolean jackson2;

    JacksonReadOperations(Backend backend) {
        jackson2 = backend == Backend.JACKSON2;
    }

    @Override
    public ReadOperations nativeOperations() {
        return jackson2 ? null : new Jackson3NativeReadOperations();
    }

    @Override
    public boolean usesNameMatcher() {
        return true;
    }

    @Override
    public String matcherType() {
        return jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher";
    }

    @Override
    public boolean supportsDiscriminatorMatcher() {
        return jackson2;
    }

    @Override
    public void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        if (!jackson2) throw new UnsupportedOperationException("No native discriminator matcher");
        out.line("private static final org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher "
                + field + " = new org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher("
                + JavaWriter.stringLiteral(key) + ");");
    }
}
