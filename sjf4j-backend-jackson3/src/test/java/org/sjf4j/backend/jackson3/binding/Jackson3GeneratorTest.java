package org.sjf4j.backend.jackson3.binding;

import org.sjf4j.binding.WireValue;
import org.junit.jupiter.api.Test;
import tools.jackson.core.json.JsonFactory;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Jackson3GeneratorTest {

    @Test
    void writesValuesAndNullableDefaults() throws Exception {
        StringWriter output = new StringWriter();
        Jackson3Binder binder = new Jackson3Binder(new JsonFactory());
        Jackson3Generator generator = binder.createGenerator(output);
        generator.beginArray();
        generator.writeString("text");
        generator.writeCharValue('x');
        generator.writeLongValue(1L);
        generator.writeIntValue(2);
        generator.writeShortValue((short) 3);
        generator.writeByteValue((byte) 4);
        generator.writeDoubleValue(5.5d);
        generator.writeFloatValue(6.5f);
        generator.writeBooleanValue(true);
        generator.writeNumberValue(new BigInteger("12345678901234567890"));
        generator.writeNumberValue(new BigDecimal("7.25"));
        generator.writeNumberValue(new AtomicInteger(8));
        generator.writeString(null);
        generator.writeNumber(null);
        generator.writeBigInteger(null);
        generator.writeBigDecimal(null);
        generator.endArray();
        generator.endDocument();
        generator.flush();

        assertEquals("[\"text\",\"x\",1,2,3,4,5.5,6.5,true,12345678901234567890,7.25,8,null,null,null,null]", output.toString());
        generator.close();
    }

    @Test
    void writesPreparedNamesAndFusedProperties() throws Exception {
        StringWriter output = new StringWriter();
        Jackson3Binder binder = new Jackson3Binder(new JsonFactory());
        Jackson3Generator generator = binder.createGenerator(output);
        Jackson3CompiledName text = new Jackson3CompiledName("te\"xt");
        Jackson3CompiledName number = new Jackson3CompiledName("number");
        generator.beginObject();
        generator.writeName(text);
        generator.writeString("value");
        generator.writeName(number);
        generator.writeIntValue(42);
        generator.writeName(new Jackson3CompiledName("decimal"));
        generator.writeBigDecimal(new BigDecimal("1.20"));
        generator.writeName(new Jackson3CompiledName("nullable"));
        generator.writeString(null);
        generator.writeName(new Jackson3CompiledName("nullValue"));
        generator.writeNull();
        generator.endObject();
        generator.close();

        assertEquals("{\"te\\\"xt\":\"value\",\"number\":42,\"decimal\":1.20,\"nullable\":null,\"nullValue\":null}", output.toString());
    }

    @Test
    void writesRawJsonValuesAtRootAndNestedPositions() throws Exception {
        StringWriter root = new StringWriter();
        Jackson3Generator rootGenerator = new Jackson3Binder(new JsonFactory()).createGenerator(root);
        rootGenerator.writeWireValue(new WireValue("[\"汉字\",{\"ok\":true}]".getBytes(StandardCharsets.UTF_8)));
        rootGenerator.close();
        assertEquals("[\\"汉字\\",{\\"ok\\":true}]", root.toString());

        StringWriter nested = new StringWriter();
        Jackson3Generator generator = new Jackson3Binder(new JsonFactory()).createGenerator(nested);
        generator.beginObject();
        generator.writeName("object", false);
        generator.writeWireValue(new WireValue("{\"id\":1}"));
        generator.writeName("items", true);
        generator.beginArray();
        generator.writeWireValue(new WireValue("true"));
        generator.writeArraySeparator();
        generator.writeWireValue(new WireValue("{\"x\":null}"));
        generator.endArray();
        generator.endObject();
        generator.close();
        assertEquals("{\"object\":{\"id\":1},\"items\":[true,{\"x\":null}]}", nested.toString());
    }
}
