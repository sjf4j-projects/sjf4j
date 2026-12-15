package org.sjf4j.backend.jsonp.binding;

import org.sjf4j.JsonType;

import jakarta.json.Json;
import jakarta.json.stream.JsonParser;
import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.TypeRegistry;

import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonpParserTest {

    @Test
    void exposesLogicalTokensAndConditionalConsumption() throws Exception {
        {
            JsonpParser parser = parser("{\"id\":null}");
            try {
                assertEquals(JsonType.OBJECT, parser.peek());
                assertTrue(parser.beginObject());
                assertEquals("id", parser.nextName());
                assertEquals(JsonType.NULL, parser.peek());
                assertTrue(parser.readIfNull());
                assertNull(parser.nextName());
                assertThrows(Exception.class, parser::peek);
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void matchesNamesAndAliasesUsingTheCoreFallback() throws Exception {
        PojoInfo pojoInfo = TypeRegistry.requireRegisteredPojoInfo(User.class);
        NameMatcher matcher = new NameMatcher(pojoInfo.settableProperties);
        int id = matcher.fallback("id");
        int name = matcher.fallback("name");

        {
            JsonpParser parser = parser("{\"unknown\":[1,{\"nested\":true}],\"legacyName\":\"Ada\",\"id\":7}");
            try {
                assertTrue(parser.beginObject());
                assertEquals(NameMatcher.UNKNOWN, parser.nextNameMatch(matcher));
                parser.skip();
                assertEquals(name, parser.nextNameMatch(matcher));
                assertEquals("Ada", parser.readString());
                assertEquals(id, parser.nextNameMatch(matcher));
                assertEquals(7, parser.readIntValue());
                assertEquals(NameMatcher.OBJECT_END, parser.nextNameMatch(matcher));
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsScalarsWithCoreNumericAndCharacterSemantics() throws Exception {
        {
            JsonpParser parser = parser("[1.9,128,1.25e2,123456789012345678901234567890,1.20e-3,\"x\",null,\"\",\"xy\"]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(1, parser.readIntValue());
                assertThrows(ArithmeticException.class, parser::readByteValue);
                assertEquals(125d, parser.readDoubleValue());
                assertEquals(new BigInteger("123456789012345678901234567890"), parser.readBigInteger());
                assertEquals(new BigDecimal("0.00120"), parser.readBigDecimal());
                assertEquals('x', parser.readCharValue());
                assertThrows(BindingException.class, parser::readCharValue);
                assertThrows(BindingException.class, parser::readCharValue);
                assertThrows(BindingException.class, parser::readCharValue);
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsIntShortAndByteThroughNativeIntegerConversions() throws Exception {
        {
            JsonpParser parser = parser("[2147483647,-2147483648,32767,-32768,127,-128,1.9]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(Integer.MAX_VALUE, parser.readIntValue());
                assertEquals(Integer.MIN_VALUE, parser.readIntValue());
                assertEquals(Short.MAX_VALUE, parser.readShortValue());
                assertEquals(Short.MIN_VALUE, parser.readShortValue());
                assertEquals(Byte.MAX_VALUE, parser.readByteValue());
                assertEquals(Byte.MIN_VALUE, parser.readByteValue());
                assertEquals(1, parser.readIntValue());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void detectsShortAndByteOverflowAfterNativeIntRead() throws Exception {
        {
            JsonpParser parser = parser("[32768,-32769,128,-129,7]");
            try {
                assertTrue(parser.beginArray());
                assertThrows(ArithmeticException.class, parser::readShortValue);
                assertThrows(ArithmeticException.class, parser::readShortValue);
                assertThrows(ArithmeticException.class, parser::readByteValue);
                assertThrows(ArithmeticException.class, parser::readByteValue);
                assertEquals(7, parser.readIntValue());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void preservesRawNodeAndNumberSemantics() throws Exception {
        {
            JsonpParser parser = parser(
                "{\"text\":\"Ada\",\"number\":7,\"large\":123456789012345678901234567890,"
                        + "\"decimal\":1e10000,\"enabled\":true,\"empty\":null,"
                        + "\"nested\":{\"first\":\"one\"},\"items\":[false,{\"second\":2}]}");
            try {

                Map<?, ?> value = (Map<?, ?>) parser.readRaw(NodeConfig.DEFAULT);

                assertEquals(LinkedHashMap.class, value.getClass());
                assertEquals(Arrays.asList("text", "number", "large", "decimal", "enabled", "empty", "nested", "items"),
                        Arrays.asList(value.keySet().toArray()));
                assertEquals(7, value.get("number"));
                assertEquals(new BigInteger("123456789012345678901234567890"), value.get("large"));
                assertEquals(new BigDecimal("1e10000"), value.get("decimal"));
                assertNull(value.get("empty"));
                assertEquals(LinkedHashMap.class, value.get("nested").getClass());
                assertEquals(ArrayList.class, value.get("items").getClass());
                assertThrows(Exception.class, parser::peek);
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void skipsStructuresAndRejectsTrailingDocuments() throws Exception {
        {
            JsonpParser parser = parser("[{\"discard\":[1,{\"nested\":true},null]},\"kept\"]");
            try {
                assertTrue(parser.beginArray());
                parser.skip();
                assertEquals("kept", parser.readString());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }

        {
            JsonpParser parser = parser("null null");
            try {
                assertThrows(Exception.class, parser::readIfNull);

            } finally {
                parser.close();
            }
        }

    }

    @Test
    void retainsTheCurrentEventOfASuppliedParser() throws Exception {
        JsonParser nativeParser = Json.createParser(new StringReader("[1,2]"));
        nativeParser.next();
        nativeParser.next();

        {
            JsonpParser parser = new JsonpParser(nativeParser);
            try {
                assertEquals(1, parser.readIntValue());
                assertEquals(2, parser.readIntValue());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void closesTheSuppliedParser() throws Exception {
        JsonParser nativeParser = Json.createParser(new StringReader("null"));
        AtomicBoolean closed = new AtomicBoolean();
        JsonParser tracked = (JsonParser) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] { JsonParser.class },
                (proxy, method, arguments) -> {
                    if (method.getName().equals("close")) {
                        closed.set(true);
                    }
                    return method.invoke(nativeParser, arguments);
                });
        JsonpParser parser = new JsonpParser(tracked);
        parser.close();
        assertTrue(closed.get());
    }

    @Test
    void skipCompositeRejectsPrematureEofFromCustomParser() throws Exception {
        JsonParser delegate = Json.createParser(new StringReader("[1,2]"));
        JsonParser truncated = (JsonParser) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{JsonParser.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("hasNext")) {
                        return false;
                    }
                    if (method.getName().equals("currentEvent")) {
                        return JsonParser.Event.START_ARRAY;
                    }
                    return method.invoke(delegate, args);
                });
        {
            JsonpParser parser = new JsonpParser(truncated);
            try {
                IOException error = assertThrows(IOException.class, parser::skip);
                assertTrue(error.getMessage().contains("composite end"));

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void startsAtFirstEventWhenCurrentEventIsUnsupported() throws Exception {
        JsonParser delegate = Json.createParser(new StringReader("[7]"));
        JsonParser legacy = (JsonParser) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{JsonParser.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("currentEvent")) {
                        throw new UnsupportedOperationException();
                    }
                    return method.invoke(delegate, args);
                });
        {
            JsonpParser parser = new JsonpParser(legacy);
            try {
                assertTrue(parser.beginArray());
                assertEquals(7, parser.readIntValue());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsBoundaryIntegerNumbers() throws Exception {
        {
            JsonpParser parser = parser("[9223372036854775807,-9223372036854775808,9223372036854775808]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(Long.MAX_VALUE, parser.readLongValue());
                assertEquals(Long.MIN_VALUE, parser.readLongValue());
                assertThrows(ArithmeticException.class, parser::readLongValue);
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void rawCollectionsPreserveValuesAcrossSizes() throws Exception {
        for (int size = 0; size <= 8; size++) {
            StringBuilder objectJson = new StringBuilder("{");
            StringBuilder arrayJson = new StringBuilder("[");
            for (int i = 0; i < size; i++) {
                if (i != 0) {
                    objectJson.append(',');
                    arrayJson.append(',');
                }
                objectJson.append('"').append("k").append(i).append("\":").append(i);
                arrayJson.append(i);
            }
            objectJson.append('}');
            arrayJson.append(']');

            try (JsonpParser p = parser(objectJson.toString())) {
                Map<String, Object> result = p.readRawObject(NodeConfig.DEFAULT);
                assertEquals(LinkedHashMap.class, result.getClass());
                assertEquals(size, result.size());
                for (int i = 0; i < size; i++) {
                    assertEquals("k" + i, new ArrayList<>(result.keySet()).get(i));
                    assertEquals(i, ((Number) result.get("k" + i)).intValue());
                }
                p.endDocument();
            }
            try (JsonpParser p = parser(arrayJson.toString())) {
                List<Object> result = p.readRawArray(NodeConfig.DEFAULT);
                assertEquals(ArrayList.class, result.getClass());
                assertEquals(size, result.size());
                for (int i = 0; i < size; i++) {
                    assertEquals(i, ((Number) result.get(i)).intValue());
                }
                p.endDocument();
            }
        }

        try (JsonpParser p = parser("{\"a\":1,\"b\":2,\"c\":3,\"a\":4,\"d\":[null,{\"ok\":true}]}")) {
            Map<String, Object> result = p.readRawObject(NodeConfig.DEFAULT);
            assertEquals(Arrays.asList("a", "b", "c", "d"),
                    new ArrayList<>(result.keySet()));
            assertEquals(4, ((Number) result.get("a")).intValue());
            assertEquals(2, ((List<?>) result.get("d")).size());
            p.endDocument();
        }
    }

    private static JsonpParser parser(String json) {
        return new JsonpParser(Json.createParser(new StringReader(json)));
    }

    static class User {
        public int id;

        @NodeProperty(aliases = "legacyName")
        public String name;
    }
}
