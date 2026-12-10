package org.sjf4j.compiler;

/** Java compilation or generated-class loading failed. */
public final class CompilationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public CompilationException(String message) {
        super(message);
    }

    public CompilationException(String message, Throwable cause) {
        super(message, cause);
    }
}
