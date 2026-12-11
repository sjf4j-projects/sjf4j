package org.sjf4j.processor.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

import java.io.IOException;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;

class WriteOperationsTest {

    @Test
    void logicalOutputUsesExplicitSeparators() throws IOException {
        WriteOperations ops = WriteOperations.forBackend(Backend.SIMPLE);
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void write()");
            ops.beginObject(out);
            ops.beforeObjectMember(out, "memberCount++");
            ops.writeName(out, "name", "NAME");
            ops.writeScalar(out, "generator", null, Scalar.INT, true, "value");
            ops.endObject(out);
            out.endBlock();
            out.endBlock();
        }
        String code = source.toString();
        assertTrue(code.contains("generator.beginObject();"));
        assertTrue(code.contains("if (memberCount++ > 0)"));
        assertTrue(code.contains("generator.writeObjectSeparator();"));
        assertTrue(code.contains("generator.writeName(NAME);"));
        assertTrue(code.contains("generator.writeIntValue(value);"));
        assertTrue(code.contains("generator.endObject();"));
        assertTrue(ops.writesNullableValues());
        assertFalse(ops.indexedListTraversal());
    }

    @Test
    void nativeNamesAndScalarsKeepConcreteCalls() throws IOException {
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void write()");
            WriteOperations j2 = WriteOperations.forBackend(Backend.JACKSON2);
            WriteOperations j3 = WriteOperations.forBackend(Backend.JACKSON3);
            WriteOperations f8 = WriteOperations.fastjson2(true);
            WriteOperations f16 = WriteOperations.fastjson2(false);
            WriteOperations jsonp = WriteOperations.forBackend(Backend.JSONP);
            j2.writeName(out, "id", "ID");
            j3.writeName(out, "id", "ID");
            j3.writeStringMember(out, true, "ID", "value");
            j3.writeStringMember(out, false, "ID", "value");
            f8.writeName(out, "abcdefghi", "ID");
            f8.writeName(out, "名字", "ID");
            f16.writeName(out, "名字", "ID");
            f8.beforeArrayElement(out, "i");
            f8.writeScalar(out, "generator", "nativeGenerator", Scalar.INT, false, "value");
            jsonp.writeScalar(out, "generator", "nativeGenerator", Scalar.FLOAT, true, "value");
            out.endBlock();
            out.endBlock();
        }
        String code = source.toString();
        assertTrue(code.contains("nativeGenerator.writeFieldName(ID);"));
        assertTrue(code.contains("nativeGenerator.writeName(ID);"));
        assertTrue(code.contains("Jackson3NativeWriteSupport.writeStringMemberIncludeNulls(nativeGenerator, ID, value);"));
        assertTrue(code.contains("Jackson3NativeWriteSupport.writeStringMemberOmitNulls(nativeGenerator, ID, value);"));
        assertTrue(code.contains("nativeGenerator.writeName9Raw(ID.rawName0, (int) ID.rawName1);"));
        assertTrue(code.contains("nativeGenerator.writeNameRaw(ID.rawNameUtf8);"));
        assertTrue(code.contains("nativeGenerator.writeNameRaw(ID.rawNameUtf16);"));
        assertTrue(code.contains("if (i != 0)"));
        assertTrue(code.contains("nativeGenerator.writeComma();"));
        assertTrue(code.contains("nativeGenerator.writeInt32(value.intValue());"));
        assertTrue(code.contains("nativeGenerator.write((double) (value));"));
        assertFalse(WriteOperations.fastjson2(true).explicitObjectSeparators());
        assertTrue(WriteOperations.fastjson2(true).explicitArraySeparators());
    }

    @Test
    void outputCapabilitiesMatchExistingPlanningBoundaries() {
        for (Backend backend : Backend.values()) {
            WriteOperations ops = WriteOperations.forBackend(backend);
            boolean nativeOutput = backend == Backend.JACKSON2 || backend == Backend.JACKSON3
                    || backend == Backend.FASTJSON2 || backend == Backend.GSON || backend == Backend.JSONP;
            assertEquals(nativeOutput, ops.nativeOutput(), backend.name());
            assertEquals(nativeOutput || backend == Backend.JACKSON2 || backend == Backend.JACKSON3,
                    ops.directOutput(), backend.name());
            assertEquals(backend == Backend.FASTJSON2, ops.bufferedOutput(), backend.name());
        }
    }

    @Test
    void portableUsesBackendPreparedNamesThroughCommonContract() throws IOException {
        for (Backend backend : Backend.values()) {
            WriteOperations ops = WriteOperations.forBackend(backend,
                    org.sjf4j.annotation.binding.Implementation.PORTABLE);
            assertTrue(ops.directOutput(), backend.name());
            assertFalse(ops.nativeOutput(), backend.name());
            assertFalse(ops.encodedEnums(), backend.name());
            StringWriter source = new StringWriter();
            try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
                out.beginBlock("class Generated");
                ops.emitCompiledName(out, "NAME", "name");
                out.beginBlock("void write()");
                ops.writeName(out, "name", "NAME");
                ops.writeScalar(out, "generator", null, Scalar.NUMBER, false, "value");
                out.endBlock();
                out.endBlock();
            }
            String code = source.toString();
            String nameType;
            switch (backend) {
                case JACKSON2: nameType = "Jackson2CompiledName"; break;
                case JACKSON3: nameType = "Jackson3CompiledName"; break;
                case FASTJSON2: nameType = "Fastjson2CompiledName"; break;
                default: nameType = "CompiledName";
            }
            assertTrue(code.contains(nameType + " NAME = new "), code);
            assertTrue(code.contains("generator.writeName(NAME);"), code);
            assertTrue(code.contains("generator.writeNumber(value);"), code);
            assertFalse(code.contains("nativeGenerator"), code);
        }
    }

    @Test
    void codecRawKeepsNativeAndWrapperPaths() {
        WriteOperations jackson = WriteOperations.forBackend(Backend.JACKSON3);
        WriteOperations fastjson = WriteOperations.fastjson2(true);
        assertEquals("writeNumber", jackson.codecRawMethod("java.lang.Byte", true));
        assertTrue(jackson.nativeCodecWriter());
        assertEquals("writeByteValue", jackson.codecRawMethod("java.lang.Byte", false));
        assertEquals("((java.lang.Byte) rawValue).byteValue()", jackson.codecRawArgument("java.lang.Byte"));
        assertEquals("writeInt8", fastjson.codecRawMethod("java.lang.Byte", true));
        assertEquals("((java.lang.Byte) rawValue).byteValue()", fastjson.codecRawArgument("java.lang.Byte"));
        assertEquals("writeByteValue", fastjson.codecRawMethod("java.lang.Byte", false));
        assertNull(fastjson.codecRawMethod("java.lang.Number", true));
        assertTrue(WriteOperations.forBackend(Backend.GSON).nativeCodecWriter());
        assertTrue(WriteOperations.forBackend(Backend.JSONP).nativeCodecWriter());
    }
}
