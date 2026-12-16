package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Input;
import org.sjf4j.schema.ValidationException;

import java.io.InputStream;
import java.io.Reader;

/**
 * A dynamically compiled validator for serialized JSON input.
 *
 * <p>Compilation generates only the requested operation. Calling the other
 * operation on that instance throws {@link UnsupportedOperationException}.</p>
 */
public interface DynamicStreamingValidator {
    default boolean isValid(@Input String json) { return isValid(json, false); }
    default boolean isValid(@Input byte[] json) { return isValid(json, false); }
    default boolean isValid(Reader reader) { return isValid(reader, false); }
    default boolean isValid(InputStream input) { return isValid(input, false); }

    /**
     * @throws UnsupportedOperationException if this operation was not compiled
     */
    default boolean isValid(@Input String json, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }
    default boolean isValid(@Input byte[] json, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }
    default boolean isValid(Reader reader, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }
    default boolean isValid(InputStream input, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default void requireValid(@Input String json) { requireValid(json, false); }
    default void requireValid(@Input byte[] json) { requireValid(json, false); }
    default void requireValid(Reader reader) { requireValid(reader, false); }
    default void requireValid(InputStream input) { requireValid(input, false); }

    /** @throws ValidationException if the input is invalid */
    default void requireValid(@Input String json, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }
    /** @throws ValidationException if the input is invalid */
    default void requireValid(@Input byte[] json, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }
    /** @throws ValidationException if the input is invalid */
    default void requireValid(Reader reader, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }
    /** @throws ValidationException if the input is invalid */
    default void requireValid(InputStream input, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }
}
