package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.schema.ValidationException;

import java.io.InputStream;
import java.io.Reader;

/**
 * A dynamically compiled validator for serialized JSON input.
 *
 * <p>The generated implementation supplies only the requested
 * {@link StreamingParser} operation. Backend-specific parser creation and
 * serialized-input adapters are shared here.</p>
 *
 * <p>Compilation generates only the requested operation. Calling the other
 * operation throws {@link UnsupportedOperationException}.</p>
 */
public interface DynamicStreamingValidator {

    /**
     * Returns the shared binder selected for this generated validator.
     * Generated validator interfaces override this default method.
     */
    default Binder<?, ?> inputBinder() {
        throw new UnsupportedOperationException("no input binder is configured");
    }

    default boolean isValid(@Input String json) { return isValid(json, false); }
    default boolean isValid(@Input byte[] json) { return isValid(json, false); }
    default boolean isValid(Reader reader) { return isValid(reader, false); }
    default boolean isValid(InputStream input) { return isValid(input, false); }

    /** Returns whether the supplied parser contains a valid document. */
    default boolean isValid(StreamingParser parser, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    /** Returns whether the supplied serialized JSON string is valid. */
    default boolean isValid(@Input String json, boolean strictFormat) {
        return DynamicStreamingIO.withParser(this, json,
                (binder, input) -> binder.createParser((String) input),
                parser -> isValid(parser, strictFormat));
    }

    /** Returns whether the supplied serialized JSON bytes are valid. */
    default boolean isValid(@Input byte[] json, boolean strictFormat) {
        return DynamicStreamingIO.withParser(this, json,
                (binder, input) -> binder.createParser((byte[]) input),
                parser -> isValid(parser, strictFormat));
    }

    /** Returns whether the supplied serialized JSON reader is valid. */
    default boolean isValid(Reader reader, boolean strictFormat) {
        return DynamicStreamingIO.withParser(this, reader,
                (binder, input) -> binder.createParser((Reader) input),
                parser -> isValid(parser, strictFormat));
    }

    /** Returns whether the supplied serialized JSON input stream is valid. */
    default boolean isValid(InputStream input, boolean strictFormat) {
        return DynamicStreamingIO.withParser(this, input,
                (binder, value) -> binder.createParser((InputStream) value),
                parser -> isValid(parser, strictFormat));
    }

    default void requireValid(@Input String json) { requireValid(json, false); }
    default void requireValid(@Input byte[] json) { requireValid(json, false); }
    default void requireValid(Reader reader) { requireValid(reader, false); }
    default void requireValid(InputStream input) { requireValid(input, false); }

    /** Validates the supplied parser document. */
    default void requireValid(StreamingParser parser, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    /** Validates the supplied serialized JSON string. */
    default void requireValid(@Input String json, boolean strictFormat) {
        DynamicStreamingIO.withParser(this, json,
                (binder, input) -> binder.createParser((String) input),
                parser -> {
                    requireValid(parser, strictFormat);
                    return null;
                });
    }

    /** Validates the supplied serialized JSON bytes. */
    default void requireValid(@Input byte[] json, boolean strictFormat) {
        DynamicStreamingIO.withParser(this, json,
                (binder, input) -> binder.createParser((byte[]) input),
                parser -> {
                    requireValid(parser, strictFormat);
                    return null;
                });
    }

    /** Validates the supplied serialized JSON reader. */
    default void requireValid(Reader reader, boolean strictFormat) {
        DynamicStreamingIO.withParser(this, reader,
                (binder, input) -> binder.createParser((Reader) input),
                parser -> {
                    requireValid(parser, strictFormat);
                    return null;
                });
    }

    /** Validates the supplied serialized JSON input stream. */
    default void requireValid(InputStream input, boolean strictFormat) {
        DynamicStreamingIO.withParser(this, input,
                (binder, value) -> binder.createParser((InputStream) value),
                parser -> {
                    requireValid(parser, strictFormat);
                    return null;
                });
    }
}
