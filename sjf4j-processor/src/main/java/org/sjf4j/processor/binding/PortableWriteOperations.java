package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.Scalar;

import org.sjf4j.annotation.Backend;
import org.sjf4j.processor.code.JavaWriter;

/** Direct compiled traversal through the common streaming generator contract. */
final class PortableWriteOperations extends WriteOperations {

    PortableWriteOperations(Backend backend) {
        super(compiledNameType(backend), backend == Backend.SIMPLE
                || backend == Backend.GSON || backend == Backend.JSONP);
    }

    // The public writeName(CompiledName) contract expects metadata prepared
    // for the selected backend, even when no native instructions are emitted.
    private static String compiledNameType(Backend backend) {
        switch (backend) {
            case JACKSON2:
                return "org.sjf4j.backend.jackson2.binding.Jackson2CompiledName";
            case JACKSON3:
                return "org.sjf4j.backend.jackson3.binding.Jackson3CompiledName";
            case FASTJSON2:
                return "org.sjf4j.backend.fastjson2.binding.Fastjson2CompiledName";
            default:
                return "org.sjf4j.binding.CompiledName";
        }
    }

    @Override
    void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                     Scalar scalar, boolean primitive, String expression) {
        if (scalar == Scalar.NUMBER) {
            call(out, generator, "writeNumber", expression);
        } else {
            super.writeScalar(out, generator, nativeGenerator, scalar, primitive, expression);
        }
    }

    @Override boolean directOutput() { return true; }

    @Override void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper
                + "(org.sjf4j.binding.StreamingGenerator generator, String value) throws java.io.IOException");
        call(out, "generator", "writeString", "value");
        out.endBlock();
    }
}
