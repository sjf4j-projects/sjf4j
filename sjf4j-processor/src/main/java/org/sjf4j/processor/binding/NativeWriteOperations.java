package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;
/** Native generator capabilities; delimiters are implicit unless overridden. */
abstract class NativeWriteOperations extends WriteOperations {
    NativeWriteOperations(String compiledNameType) { super(compiledNameType); }

    @Override final boolean nativeOutput() { return true; }
    @Override final boolean writesNullableValues() { return false; }
    @Override final boolean indexedListTraversal() { return true; }
    @Override final boolean explicitObjectSeparators() { return false; }
    @Override boolean explicitArraySeparators() { return false; }
    @Override void beforeObjectMember(JavaWriter out, int ordinal) {}
    @Override void beforeObjectMember(JavaWriter out, String ordinal) {}
    @Override void beforeArrayElement(JavaWriter out, String ordinal) {}
    @Override void writeNull(JavaWriter out) { writeNull(out, "nativeGenerator"); }
}
