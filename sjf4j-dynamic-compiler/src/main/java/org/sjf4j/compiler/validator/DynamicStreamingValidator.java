package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Input;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.util.Asserts;

import java.io.InputStream;
import java.io.Reader;

/** A dynamically compiled validator for serialized JSON input. */
public interface DynamicStreamingValidator {

    default boolean isValid(StreamingParser parser, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default void requireValid(StreamingParser parser, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    default boolean isValid(@Input String input) { return isValid(input, false); }

    default boolean isValid(@Input String input, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default boolean isValid(@Input byte[] input) { return isValid(input, false); }

    default boolean isValid(@Input byte[] input, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default boolean isValid(Reader input) { return isValid(input, false); }

    default boolean isValid(Reader input, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default boolean isValid(InputStream input) { return isValid(input, false); }

    default boolean isValid(InputStream input, boolean strictFormat) {
        throw new UnsupportedOperationException("isValid was not compiled");
    }

    default void requireValid(@Input String input) { requireValid(input, false); }

    default void requireValid(@Input String input, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    default void requireValid(@Input byte[] input) { requireValid(input, false); }

    default void requireValid(@Input byte[] input, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    default void requireValid(Reader input) { requireValid(input, false); }

    default void requireValid(Reader input, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    default void requireValid(InputStream input) { requireValid(input, false); }

    default void requireValid(InputStream input, boolean strictFormat) {
        throw new UnsupportedOperationException("requireValid was not compiled");
    }

    /** Shared input adapters for the isValid operation. */
    interface IsValid extends DynamicStreamingValidator {
        Binder<?, ?> inputBinder();

        @Override
        default boolean isValid(@Input String input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                return isValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default boolean isValid(@Input byte[] input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                return isValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default boolean isValid(Reader input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                return isValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default boolean isValid(InputStream input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                return isValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

    }

    /** Shared input adapters for the requireValid operation. */
    interface RequireValid extends DynamicStreamingValidator {
        Binder<?, ?> inputBinder();

        @Override
        default void requireValid(@Input String input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                requireValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default void requireValid(@Input byte[] input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                requireValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default void requireValid(Reader input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                requireValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

        @Override
        default void requireValid(InputStream input, boolean strictFormat) {
            Asserts.notNull(input, "input");
            try (StreamingParser parser = inputBinder().createParser(input)) {
                requireValid(parser, strictFormat);
            } catch (NodeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new BindingException("Failed to read validation input", failure);
            }
        }

    }
}
