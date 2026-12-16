package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Input;
import org.sjf4j.schema.ValidationException;

import java.io.InputStream;
import java.io.Reader;

/** A dynamically compiled streaming validator that throws on the first failure. */
public interface DynamicStreamingRequireValidator {
    default void requireValid(@Input String json) { requireValid(json, false); }
    default void requireValid(@Input byte[] json) { requireValid(json, false); }
    default void requireValid(Reader reader) { requireValid(reader, false); }
    default void requireValid(InputStream input) { requireValid(input, false); }

    /** @throws ValidationException if the input is invalid */
    void requireValid(@Input String json, boolean strictFormat);
    /** @throws ValidationException if the input is invalid */
    void requireValid(@Input byte[] json, boolean strictFormat);
    /** @throws ValidationException if the input is invalid */
    void requireValid(Reader reader, boolean strictFormat);
    /** @throws ValidationException if the input is invalid */
    void requireValid(InputStream input, boolean strictFormat);
}
