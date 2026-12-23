package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.Scalar;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.Backend;
import org.sjf4j.processor.code.JavaWriter;

import java.io.IOException;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;

class NativeWriteOperationsTest {

    @Test
    void nativeNamesAndScalarsKeepConcreteCalls() throws IOException {
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void write()");
            NativeWriteOperations j2 = NativeWriteOperations.forBackend(Backend.JACKSON2);
            NativeWriteOperations j3 = NativeWriteOperations.forBackend(Backend.JACKSON3);
            NativeWriteOperations f8 = NativeWriteOperations.fastjson2(true);
            NativeWriteOperations f16 = NativeWriteOperations.fastjson2(false);
            NativeWriteOperations jsonp = NativeWriteOperations.forBackend(Backend.JSONP);
            f8.beginDocument(out, "generator");
            j2.writeName(out, "id", "ID");
            j3.writeName(out, "id", "ID");
            j3.writeStringMember(out, "writeMember", "ID", "value");
            f8.writeName(out, "abcdefghi", "ID");
            f8.writeName(out, "名字", "ID");
            f16.writeName(out, "名字", "ID");
            f8.beforeArrayElement(out, "i");
            f8.writeScalar(out, "generator", "nativeGenerator", Scalar.INT, false, "value");
            jsonp.writeScalar(out, "generator", "nativeGenerator", Scalar.FLOAT, true, "value");
            f8.endDocument(out, "generator");
            out.endBlock();
            out.endBlock();
        }
        String code = source.toString();
        assertTrue(code.contains("generator.beginDocument();"));
        assertTrue(code.contains("generator.endDocument();"));
        assertFalse(code.contains("generator.start();"));
        assertFalse(code.contains("generator.end();"));
        assertTrue(code.contains("nativeGenerator.writeFieldName(ID.serializedName);"));
        assertTrue(code.contains("ID.serializedName"));
        assertTrue(code.contains("writeMember(nativeGenerator, ID, value);"));
        assertTrue(code.contains("nativeGenerator.writeName9Raw(ID.rawName0, (int) ID.rawName1);"));
        assertTrue(code.contains("nativeGenerator.writeNameRaw(ID.rawNameUtf8);"));
        assertTrue(code.contains("nativeGenerator.writeNameRaw(ID.rawNameUtf16);"));
        assertTrue(code.contains("if (i != 0)"));
        assertTrue(code.contains("nativeGenerator.writeComma();"));
        assertTrue(code.contains("nativeGenerator.writeInt32(value.intValue());"));
        assertTrue(code.contains("nativeGenerator.write((double) (value));"));
        assertTrue(NativeWriteOperations.fastjson2(true).explicitArraySeparators());
    }

    @Test
    void onlyNativeBackendsSelectWriteOperations() {
        for (Backend backend : Backend.values()) {
            assertNull(NativeWriteOperations.forBackend(backend,
                    org.sjf4j.annotation.binding.Implementation.PORTABLE), backend.name());
            NativeWriteOperations ops = NativeWriteOperations.forBackend(backend);
            boolean specialized = backend == Backend.JACKSON2 || backend == Backend.JACKSON3
                    || backend == Backend.FASTJSON2 || backend == Backend.JSONP;
            if (!specialized) {
                assertNull(ops, backend.name());
                continue;
            }
            assertNotNull(ops, backend.name());
            assertEquals(backend == Backend.JACKSON2 || backend == Backend.JACKSON3
                            || backend == Backend.FASTJSON2 || backend == Backend.JSONP,
                    ops.nativeOutput(), backend.name());
            assertEquals(backend == Backend.FASTJSON2, ops.bufferedOutput(), backend.name());
        }
    }

    @Test
    void codecRawKeepsNativeAndWrapperPaths() {
        NativeWriteOperations jackson = NativeWriteOperations.forBackend(Backend.JACKSON3);
        NativeWriteOperations fastjson = NativeWriteOperations.fastjson2(true);
        assertNull(jackson.codecRawMethod("java.lang.Byte", true));
        assertFalse(jackson.nativeCodecWriter());
        assertEquals("writeByteValue", jackson.codecRawMethod("java.lang.Byte", false));
        assertEquals("((java.lang.Byte) rawValue).byteValue()", jackson.codecRawArgument("java.lang.Byte"));
        assertEquals("writeInt8", fastjson.codecRawMethod("java.lang.Byte", true));
        assertEquals("((java.lang.Byte) rawValue).byteValue()", fastjson.codecRawArgument("java.lang.Byte"));
        assertEquals("writeByteValue", fastjson.codecRawMethod("java.lang.Byte", false));
        assertNull(fastjson.codecRawMethod("java.lang.Number", true));
        assertTrue(NativeWriteOperations.forBackend(Backend.JSONP).nativeCodecWriter());
    }
}
