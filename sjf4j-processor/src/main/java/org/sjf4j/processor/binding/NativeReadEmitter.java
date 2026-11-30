package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/**
 * Emits backend-native container cursor operations at compile time.
 *
 * <p>This is a code generation contract, not a runtime parser abstraction.
 * Generated code calls the concrete backend APIs directly.</p>
 */
interface NativeReadEmitter {

    void emitObjectStart(JavaWriter out, boolean insideObject);

    /** Enter a container, or adopt its cursor after the start was consumed. */
    void emitArrayStart(JavaWriter out, boolean insideArray);

    /** Hand off a peeked token before invoking a native child reader, if needed. */
    default void prepareDispatchedValue(JavaWriter out, BindingValue value) {}

    void emitArrayLoopStart(JavaWriter out, BindingValue element);

    String arrayElementReadExpression(BindingValue element, String normalRead);
}
