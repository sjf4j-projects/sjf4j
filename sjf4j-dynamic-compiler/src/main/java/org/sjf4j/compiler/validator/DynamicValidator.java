package org.sjf4j.compiler.validator;

/** A dynamically compiled validator for an already materialized Java value. */
public interface DynamicValidator {
    /** Returns whether the value is valid, without format assertions by default. */
    default boolean isValid(Object value) {
        return isValid(value, false);
    }

    /** Returns whether the value passes validation with the selected format behavior. */
    boolean isValid(Object value, boolean strictFormat);
}
