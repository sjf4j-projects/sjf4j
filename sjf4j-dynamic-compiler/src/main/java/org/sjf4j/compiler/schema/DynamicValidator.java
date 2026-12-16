package org.sjf4j.compiler.schema;

import org.sjf4j.schema.ValidationException;

/** @deprecated Use the operation-specific interfaces in {@code org.sjf4j.compiler.validator}. */
@Deprecated
public interface DynamicValidator {

    /** Returns whether the instance is valid, without format assertions by default. */
    default boolean isValid(Object value) {
        return isValid(value, false);
    }

    /** Returns whether the instance passes validation with the selected format behavior. */
    boolean isValid(Object value, boolean strictFormat);

    /**
     * Validates the instance, without format assertions by default.
     * @throws ValidationException if the instance is invalid
     */
    default void requireValid(Object value) {
        requireValid(value, false);
    }

    /**
     * Validates the instance with the selected format behavior.
     * @throws ValidationException if the instance is invalid, carrying the first failure
     */
    void requireValid(Object value, boolean strictFormat);
}
