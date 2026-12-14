package org.sjf4j.processor.binding.jackson;

import org.sjf4j.processor.binding.NativeReadOperations;

import org.sjf4j.annotation.Backend;

/** Jackson portable cursor with prepared names and optional fully native reads. */
public final class JacksonReadOperations extends NativeReadOperations {

    private final boolean jackson2;

    public JacksonReadOperations(Backend backend) {
        jackson2 = backend == Backend.JACKSON2;
    }

    @Override
    protected NativeReadOperations nativeOperations() {
        return new JacksonNativeReadOperations(jackson2);
    }

    @Override
    public boolean usesNameMatcher() {
        return true;
    }

    @Override
    protected String matcherType() {
        return jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher";
    }

}
