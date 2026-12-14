package org.sjf4j.processor.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.Backend;
import org.sjf4j.processor.type.Scalar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PortableWriteEmitterTest {

    @Test
    void emitsPortableScalarMethods() {
        assertEquals("writeString", PortableWriteEmitter.scalarMethod(Scalar.STRING, false));
        assertEquals("writeCharValue", PortableWriteEmitter.scalarMethod(Scalar.CHARACTER, true));
        assertEquals("writeBoolean", PortableWriteEmitter.scalarMethod(Scalar.BOOLEAN, false));
        assertEquals("writeIntValue", PortableWriteEmitter.scalarMethod(Scalar.INT, true));
        assertEquals("writeNumber", PortableWriteEmitter.scalarMethod(Scalar.NUMBER, false));
        assertEquals("writeBigInteger", PortableWriteEmitter.scalarMethod(Scalar.BIG_INTEGER, false));
        assertEquals("writeBigDecimal", PortableWriteEmitter.scalarMethod(Scalar.BIG_DECIMAL, false));
    }

    @Test
    void sharesPreparedNameAndTypedCodecMetadata() {
        assertEquals("org.sjf4j.backend.jackson2.binding.Jackson2CompiledName",
                StreamingMetadataEmitter.compiledNameType(Backend.JACKSON2));
        assertEquals("org.sjf4j.backend.fastjson2.binding.Fastjson2CompiledName",
                StreamingMetadataEmitter.compiledNameType(Backend.FASTJSON2));
        assertEquals("org.sjf4j.binding.CompiledName",
                StreamingMetadataEmitter.compiledNameType(Backend.GSON));
        assertEquals("writeIntValue", PortableWriteEmitter.codecRawMethod("java.lang.Integer"));
        assertEquals("((java.lang.Integer) rawValue).intValue()",
                PortableWriteEmitter.codecRawArgument("java.lang.Integer"));
        assertNull(PortableWriteEmitter.codecRawMethod("java.util.Map"));
    }
}
