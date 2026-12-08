package org.sjf4j.processor.streaming;

import org.sjf4j.processor.code.JavaWriter;
/** Native generator capabilities; delimiters are implicit unless overridden. */
abstract class NativeWriteOperations extends WriteOperations {
    NativeWriteOperations(String compiledNameType) { super(compiledNameType); }

    @Override public final boolean nativeOutput() { return true; }
    @Override public final boolean writesNullableValues() { return false; }
    @Override public final boolean indexedListTraversal() { return true; }
    @Override public final boolean explicitObjectSeparators() { return false; }
    @Override public boolean explicitArraySeparators() { return false; }
    @Override public void beforeObjectMember(JavaWriter out, int ordinal) {}
    @Override public void beforeObjectMember(JavaWriter out, String ordinal) {}
    @Override public void beforeArrayElement(JavaWriter out, String ordinal) {}
    @Override public void writeNull(JavaWriter out) { writeNull(out, "nativeGenerator"); }
}
