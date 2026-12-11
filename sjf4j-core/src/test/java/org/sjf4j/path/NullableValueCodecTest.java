package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.NodeKind;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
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
    void codecLiteralIsConvertedAtEvaluationTime() {
        Map<String, Object> raw = new LinkedHashMap<>();
        MapValue value = new MapValue(raw);
        FilterExpr expr = new FilterExpr.LiteralExpr(value);
        NodeWalker.Access access = new NodeWalker.Access();
        assertSame(value, expr.eval(null, null, access));
        assertSame(raw, expr.evalValueRaw(null, null, access));
        assertSame(NodeKind.VALUE_CODEC_MAP, access.kind);
        raw.put("x", 1);
        assertSame(raw, expr.evalValueRaw(null, null, access));
        assertSame(NodeKind.VALUE_CODEC_MAP, access.kind);

        FilterExpr nullable = new FilterExpr.LiteralExpr(new Text(null));
        assertNull(nullable.evalValueRaw(null, null, access));
        assertSame(NodeKind.VALUE_CODEC_STRING, access.kind);
    }

    @Test
    void scalarComparisonsAndTruthiness() {
        assertTrue(FilterExpr.truth(new Logical(true), null));
        assertFalse(FilterExpr.truth(new Logical(false), null));
        assertFalse(FilterExpr.truth(new Text(""), null));
        assertFalse(FilterExpr.truth(new Numeric(0L), null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.GT, new Text("b"), null, "a", null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.GE, new Numeric(3L), null, 3, null));
    }

    @Test
    void matchAndBuiltInStringFunctions() {
        Text other = new Text("other");
        Pattern pattern = Pattern.compile("hello");

        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, other, null, pattern, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, Arrays.asList(other, new Text("other")), null, pattern, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.MATCH, Arrays.asList(other, new Text("hello")), null, pattern, null));

        assertEquals(5, FunctionRegistry.invoke("length", other, null, new Object[0]));
        assertEquals(5, FunctionRegistry.invoke("length", new Text("hello"), null, new Object[0]));
        assertEquals(false, FunctionRegistry.invoke("match", other, null, new Object[]{"hello"}));
        assertEquals(false, FunctionRegistry.invoke("search", other, null, new Object[]{"hello"}));
        assertEquals(false, FunctionRegistry.invoke("match", "hello", null, new Object[]{other}));
        assertEquals(false, FunctionRegistry.invoke("search", "hello", null, new Object[]{other}));
        assertEquals(true, FunctionRegistry.invoke("match", "hello", null, new Object[]{new Text("hello")}));
        assertEquals(true, FunctionRegistry.invoke("search", "hello", null, new Object[]{new Text("ell")}));
        assertEquals(true, FunctionRegistry.invoke("match", new Text("hello"), null, new Object[]{"hello"}));
        assertEquals(true, FunctionRegistry.invoke("search", new Text("hello"), null, new Object[]{"ell"}));
    }

    @NodeValue
    public static final class MapValue {
        final Map<String, Object> raw;
        MapValue(Map<String, Object> raw) { this.raw = raw; }
        @ValueToRaw public Map<String, Object> encode() { return raw; }
        @RawToValue public static MapValue decode(Map<String, Object> raw) { return new MapValue(raw); }
    }

    @NodeValue
    public static final class ListValue {
        final List<Object> raw;
        ListValue(List<Object> raw) { this.raw = raw; }
        @ValueToRaw public List<Object> encode() { return raw; }
        @RawToValue public static ListValue decode(List<Object> raw) { return new ListValue(raw); }
    }

    @Test
    void valueRawKindSurvivesBothSidesFunctionsAndDynamicArrays() {
        Map<String, Object> raw = Collections.singletonMap("x", 1);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("left", new MapValue(raw));
        row.put("right", new MapValue(Collections.singletonMap("x", 1L)));
        row.put("object", raw);
        row.put("list", new ListValue(Collections.singletonList(1)));
        row.put("array", Collections.singletonList(1));
        row.put("text", new Text(null));
        row.put("otherText", new Text(null));
        row.put("nil", null);
        row.put("items", Collections.singletonList(row.get("right")));
        NodeWalker.Access access = new NodeWalker.Access();
        FilterExpr left = new FilterExpr.PathExpr(JsonPath.parse("@.left"));
        FilterExpr right = new FilterExpr.PathExpr(JsonPath.parse("@.right"));
        FilterExpr object = new FilterExpr.PathExpr(JsonPath.parse("@.object"));
        assertSame(raw, left.evalValueRaw(row, row, access));
        assertSame(NodeKind.VALUE_CODEC_MAP, access.kind);
        assertSame(raw, object.evalValueRaw(row, row, access));
        assertSame(NodeKind.OBJECT_MAP, access.kind);
        FilterExpr value = new FilterExpr.FunctionExpr("value", Collections.singletonList(left), RegexEngine.DEFAULT);
        assertSame(raw, value.evalValueRaw(row, row, access));
        assertSame(NodeKind.VALUE_CODEC_MAP, access.kind);
        FilterExpr array = new FilterExpr.ArrayExpr(Collections.singletonList(right));
        FilterExpr plainArray = new FilterExpr.ArrayExpr(Collections.singletonList(object));
        FilterExpr sameArray = new FilterExpr.ArrayExpr(Collections.singletonList(left));
        assertTrue(new FilterExpr.BinaryExpr(left, array, FilterExpr.Op.IN).evalTruth(row, row, access));
        assertFalse(new FilterExpr.BinaryExpr(left, plainArray, FilterExpr.Op.IN).evalTruth(row, row, access));
        assertTrue(new FilterExpr.BinaryExpr(sameArray, array, FilterExpr.Op.EQ).evalTruth(row, row, access));
        assertFalse(new FilterExpr.BinaryExpr(sameArray, plainArray, FilterExpr.Op.EQ).evalTruth(row, row, access));
        FilterExpr nestedA = new FilterExpr.ArrayExpr(Collections.singletonList(sameArray));
        FilterExpr nestedB = new FilterExpr.ArrayExpr(Collections.singletonList(array));
        assertTrue(new FilterExpr.BinaryExpr(nestedA, nestedB, FilterExpr.Op.EQ).evalTruth(row, row, access));
        FilterExpr length = new FilterExpr.FunctionExpr("length", Collections.singletonList(array), RegexEngine.DEFAULT);
        assertEquals(1, length.evalValueRaw(row, row, access));
        assertSame(NodeKind.VALUE_NUMBER, access.kind);

        String[] matches = {
                "@.left == @.right", "@.left in @.items", "@.left in [@.right]",
                "value(@.left) == @.right", "@.left.value() == @.right",
                "@.text == @.otherText", "@.text != @.nil",
                "length(@.left) == null", "count(@.list) == null",
                "length(@.object) == 1", "count(@.array) == 1"
        };
        String[] nonMatches = {
                "@.left == @.object", "@.object == @.left", "@.list == @.array",
                "@.left in [@.object]", "@.text == @.nil", "@.nil == @.text",
                "match(@.text, 'x')", "search(@.text, 'x')"
        };
        for (String expr : matches)
            assertEquals(Collections.singletonList(row), JsonPath.parse("$[?(" + expr + ")]").find(Collections.singletonList(row)), expr);
        for (String expr : nonMatches)
            assertTrue(JsonPath.parse("$[?(" + expr + ")]").find(Collections.singletonList(row)).isEmpty(), expr);
    }

}
