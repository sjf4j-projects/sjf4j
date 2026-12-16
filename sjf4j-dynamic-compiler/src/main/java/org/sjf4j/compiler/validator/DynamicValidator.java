package org.sjf4j.compiler.validator;

import org.sjf4j.schema.ValidationException;

/**
 * A dynamically compiled validator for an already materialized Java value.
 *
 * <p>Compilation generates only the requested operation. Calling the other
 * operation on that instance throws {@link UnsupportedOperationException}.</p>
 */
public interface DynamicValidator {
    /** Returns whether the value is valid, without format assertions by default. */
    default boolean isValid(Object value) {
        return isValid(value, false);
    }

    /**
     * Returns whether the value passes validation with the selected format behavior.
     * @throws UnsupportedOperationException if this operation was not compiled
     */
    default boolean isValid(Object value, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    /** Validates the value without format assertions by default. */
    default void requireValid(Object value) {
        requireValid(value, false);
    }

    /**
     * Validates the value with the selected format behavior.
     * @throws ValidationException if the value is invalid
     * @throws UnsupportedOperationException if this operation was not compiled
     */
    default void requireValid(Object value, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }
}
