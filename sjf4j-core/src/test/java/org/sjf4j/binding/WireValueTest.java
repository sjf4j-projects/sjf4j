package org.sjf4j.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.node.NodeMapper;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WireValueTest {

    @Test
    void retainsTextWithoutCreatingEncodedBytes() {
        WireValue value = new WireValue("{ \"id\" : 1e3 }");
        assertTrue(value.isText());
        assertFalse(value.isBytes());
        assertEquals("{ \"id\" : 1e3 }", value.text());
        assertThrows(IllegalStateException.class, value::bytes);
        assertThrows(IllegalStateException.class, value::charset);
    }

    @Test
    void defaultsByteValuesToUtf8AndDefensivelyCopies() {
        byte[] input = "{\"name\":\"世界\"}".getBytes(StandardCharsets.UTF_8);
        WireValue value = new WireValue(input);
        input[0] = 0;

        assertTrue(value.isBytes());
        assertFalse(value.isText());
        assertArrayEquals("{\"name\":\"世界\"}".getBytes(StandardCharsets.UTF_8), value.bytes());
        assertEquals(StandardCharsets.UTF_8, value.charset());

        byte[] returned = value.bytes();
        returned[0] = 0;
        assertArrayEquals("{\"name\":\"世界\"}".getBytes(StandardCharsets.UTF_8), value.bytes());
    }

    @Test
    void retainsExplicitCharset() {
        byte[] input = "{\"name\":\"café\"}".getBytes(StandardCharsets.ISO_8859_1);
        WireValue value = new WireValue(input, StandardCharsets.ISO_8859_1);
        assertArrayEquals(input, value.bytes());
        assertEquals(StandardCharsets.ISO_8859_1, value.charset());
    }

    @Test
    void shallowCopyReusesImmutableWireValue() {
        WireValue value = new WireValue("{}");
        assertSame(value, NodeMapper.copy(value));
    }

    @Test
    void rejectsNullRepresentations() {
        assertThrows(NullPointerException.class, () -> new WireValue((String) null));
        assertThrows(NullPointerException.class, () -> new WireValue((byte[]) null));
        assertThrows(NullPointerException.class, () -> new WireValue(new byte[0], null));
    }
}
