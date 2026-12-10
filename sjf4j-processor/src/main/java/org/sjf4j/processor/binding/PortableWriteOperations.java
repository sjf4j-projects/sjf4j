package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** Direct compiled traversal through the common streaming generator contract. */
final class PortableWriteOperations extends WriteOperations {

    PortableWriteOperations(boolean characterBuffer) {
        super("org.sjf4j.binding.CompiledName", characterBuffer);
    }

    @Override boolean directOutput() { return true; }

    @Override void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper
                + "(org.sjf4j.binding.StreamingGenerator generator, String value) throws java.io.IOException");
        call(out, "generator", "writeString", "value");
        out.endBlock();
    }
}
