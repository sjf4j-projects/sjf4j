package org.sjf4j.backend.jsonp.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.binding.CompiledName;
import org.sjf4j.binding.WireValue;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonpGeneratorTest {

    @Test
    void writesStructuralPrimitiveAndGenericNumberValues() throws Exception {
        StringWriter output = new StringWriter();
        JsonpGenerator generator = new JsonpBinder().createGenerator(output);

        generator.beginObject();
        generator.writeName("values");
        generator.beginArray();
        generator.writeStringValue("text");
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
        generator.endArray();
        generator.endObject();
        generator.endDocument();
        generator.flush();

        assertEquals("{\"values\":[\"text\",\"x\",1,2,3,4,5.5,6.5,true,12345678901234567890,7.25,8,null,null]}",
                output.toString());
        generator.close();
    }

    @Test
    void writesCompiledNames() throws Exception {
        StringWriter output = new StringWriter();
        JsonpGenerator generator = new JsonpBinder().createGenerator(output);

        generator.beginObject();
        generator.writeName(new CompiledName("te\"xt"));
        generator.writeString("value");
        generator.writeName(new CompiledName("number"));
        generator.writeIntValue(42);
        generator.endObject();
        generator.close();

        assertEquals("{\"te\\\"xt\":\"value\",\"number\":42}", output.toString());
    }

    @Test
    void writesRawJsonValuesAtRootAndNestedPositions() throws Exception {
        StringWriter root = new StringWriter();
        JsonpGenerator rootGenerator = new JsonpBinder().createGenerator(root);
        rootGenerator.writeWireValue(new WireValue("[\"汉字\",{\"ok\":true}]".getBytes(StandardCharsets.UTF_8)));
        rootGenerator.close();
        assertEquals("[\\"汉字\\",{\\"ok\\":true}]", root.toString());

        StringWriter nested = new StringWriter();
        JsonpGenerator generator = new JsonpBinder().createGenerator(nested);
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
