package org.sjf4j.compiler.validator;

import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.util.Asserts;

/** Shared serialized-input adapters for dynamically compiled validators. */
final class DynamicStreamingIO {

    private DynamicStreamingIO() {
    }

    static <T, R> R withParser(DynamicStreamingValidator validator, T input, boolean requireValid,
                               ParserFactory<T> factory, ParserAction<R> action) {
        Binder<?, ?> binder = DynamicBinders.get(validator.getClass(), requireValid);
        Asserts.notNull(input, "input");
        try (StreamingParser parser = factory.create(binder, input)) {
            return action.apply(parser);
        } catch (OperationNotCompiledException failure) {
            throw failure;
        } catch (NodeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new BindingException("Failed to read validation input", failure);
        }
    }

    static final class OperationNotCompiledException extends UnsupportedOperationException {
        OperationNotCompiledException(String operation) {
            super(operation + " was not compiled");
        }
    }

    interface ParserFactory<T> {
        StreamingParser create(Binder<?, ?> binder, T input) throws Exception;
    }

    interface ParserAction<R> {
        R apply(StreamingParser parser) throws Exception;
    }
}
