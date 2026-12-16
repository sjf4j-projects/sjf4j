package org.sjf4j.compiler.validator;

import org.sjf4j.schema.ValidationException;

/** A dynamically compiled validator that throws on the first validation failure. */
public interface DynamicRequireValidator {
    /** Validates the value without format assertions by default. */
    default void requireValid(Object value) {
        requireValid(value, false);
    }

    /**
     * Validates the value with the selected format behavior.
     * @throws ValidationException if the value is invalid
     */
    void requireValid(Object value, boolean strictFormat);
}
