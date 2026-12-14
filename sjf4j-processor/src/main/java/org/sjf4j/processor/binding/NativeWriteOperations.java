package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;
/** Native generator capabilities; delimiters are implicit unless overridden. */
abstract class NativeWriteOperations extends WriteOperations {
    NativeWriteOperations(String compiledNameType) { super(compiledNameType); }

    @Override final boolean nativeOutput() { return true; }
    @Override boolean explicitArraySeparators() { return false; }
    @Override void beforeArrayElement(JavaWriter out, String ordinal) {}
    @Override void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        if (nativeGenerator == null) writeLogicalNull(out, generator);
        else writeNull(out, nativeGenerator);
    }
    @Override void writeNull(JavaWriter out) { writeNull(out, "nativeGenerator"); }
}
