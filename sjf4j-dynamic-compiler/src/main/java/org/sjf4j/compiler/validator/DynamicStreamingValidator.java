package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Input;

import java.io.InputStream;
import java.io.Reader;

/** A dynamically compiled validator for serialized JSON input. */
public interface DynamicStreamingValidator {
    default boolean isValid(@Input String json) { return isValid(json, false); }
    default boolean isValid(@Input byte[] json) { return isValid(json, false); }
    default boolean isValid(Reader reader) { return isValid(reader, false); }
    default boolean isValid(InputStream input) { return isValid(input, false); }

    boolean isValid(@Input String json, boolean strictFormat);
    boolean isValid(@Input byte[] json, boolean strictFormat);
    boolean isValid(Reader reader, boolean strictFormat);
    boolean isValid(InputStream input, boolean strictFormat);
}
