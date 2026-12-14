package org.sjf4j.annotation;

import org.sjf4j.annotation.binding.CompiledBinder;

/**
 * Backend selected for a generated Compiled implementation.
 *
 * <p>{@link #AUTO} is resolved by the annotation processor from the backends
 * visible on the current compilation classpath. Backend compatibility is
 * format-specific and is validated during compilation.</p>
 */
public enum Backend {
    AUTO,

    JACKSON3,
    JACKSON2,
    GSON,
    FASTJSON2,
    JSONP,
    SNAKE,

    SIMPLE
}
