package org.sjf4j.processor.backend;

/** Raised when a requested backend cannot be resolved for a compiled format. */
public final class BackendResolutionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    BackendResolutionException(String message) {
        super(message);
    }
}
