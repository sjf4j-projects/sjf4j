package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;

import java.util.Arrays;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Scalar codec comparisons preserve logical JSON semantics. */
class NullableValueCodecTest {

    @NodeValue
    public static final class Text {
        final String raw;
        public Text(String raw) { this.raw = raw; }
        @ValueToRaw public String encode() { return raw; }
        @RawToValue public static Text decode(String raw) { return new Text(raw); }
    }

    @NodeValue
    public static final class Numeric {
        final Long raw;
        public Numeric(Long raw) { this.raw = raw; }
        @ValueToRaw public Long encode() { return raw; }
        @RawToValue public static Numeric decode(Long raw) { return new Numeric(raw); }
    }

    @NodeValue
    public static final class Logical {
        final Boolean raw;
        public Logical(Boolean raw) { this.raw = raw; }
        @ValueToRaw public Boolean encode() { return raw; }
        @RawToValue public static Logical decode(Boolean raw) { return new Logical(raw); }
    }

    @Test
    void scalarCodecsKeepDeclaredTypesAndMatchRawValues() {
        Object[] values = {new Text("yes"), new Numeric(4L), new Logical(true)};
        Object[] raw = {"yes", 4, true};
        JsonType[] types = {JsonType.STRING, JsonType.NUMBER, JsonType.BOOLEAN};
        for (int i = 0; i < values.length; i++) {
            assertEquals(types[i], JsonType.of(values[i]));
            assertFalse(Nodes.equals(values[i], null));
            assertFalse(Nodes.equals(null, values[i]));
            assertTrue(Nodes.equals(values[i], raw[i]));
            assertEquals(Nodes.hash(values[i]), Nodes.hash(raw[i]));
        }
        assertEquals(0, Nodes.hash(null));
    }

    @Test
    void scalarComparisonsAndTruthiness() {
        assertTrue(FilterExpr.truth(new Logical(true)));
        assertFalse(FilterExpr.truth(new Logical(false)));
        assertFalse(FilterExpr.truth(new Text("")));
        assertFalse(FilterExpr.truth(new Numeric(0L)));
        assertTrue(FilterExpr.gt(new Text("b"), "a"));
        assertTrue(FilterExpr.ge(new Numeric(3L), 3));
    }

    @Test
    void matchAndBuiltInStringFunctions() {
        Text other = new Text("other");
        Pattern pattern = Pattern.compile("hello");

        assertFalse(FilterExpr.match(other, pattern));
        assertFalse(FilterExpr.match(Arrays.asList(other, new Text("other")), pattern));
        assertTrue(FilterExpr.match(Arrays.asList(other, new Text("hello")), pattern));

        assertEquals(5, FunctionRegistry.invoke("length", other, new Object[0]));
        assertEquals(5, FunctionRegistry.invoke("length", new Text("hello"), new Object[0]));
        assertEquals(false, FunctionRegistry.invoke("match", other, new Object[]{"hello"}));
        assertEquals(false, FunctionRegistry.invoke("search", other, new Object[]{"hello"}));
        assertEquals(false, FunctionRegistry.invoke("match", "hello", new Object[]{other}));
        assertEquals(false, FunctionRegistry.invoke("search", "hello", new Object[]{other}));
        assertEquals(true, FunctionRegistry.invoke("match", "hello", new Object[]{new Text("hello")}));
        assertEquals(true, FunctionRegistry.invoke("search", "hello", new Object[]{new Text("ell")}));
        assertEquals(true, FunctionRegistry.invoke("match", new Text("hello"), new Object[]{"hello"}));
        assertEquals(true, FunctionRegistry.invoke("search", new Text("hello"), new Object[]{"ell"}));
    }
}
