package org.sjf4j.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.node.NodeMapper;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WireValueTest {

    @Test
    void retainsTextAndConvertsToUtf8BytesOnDemand() {
        String json = "{ \"id\" : 1e3 }";
        WireValue value = new WireValue(json);

        assertEquals(json, value.toString());
        assertArrayEquals(json.getBytes(StandardCharsets.UTF_8), value.toBytes());
    }

    @Test
    void retainsBytesAndDecodesTextOnDemand() {
        byte[] bytes = "{\"name\":\"世界\"}".getBytes(StandardCharsets.UTF_8);
        WireValue value = new WireValue(bytes);

        assertSame(bytes, value.toBytes());
        assertEquals("{\"name\":\"世界\"}", value.toString());
    }

    @Test
    void shallowCopyReusesWireValue() {
        WireValue value = new WireValue("{}");
        assertSame(value, NodeMapper.copy(value));
    }

    @Test
    void rejectsNullRepresentations() {
        assertThrows(NullPointerException.class, () -> new WireValue((String) null));
        assertThrows(NullPointerException.class, () -> new WireValue((byte[]) null));
    }
}
