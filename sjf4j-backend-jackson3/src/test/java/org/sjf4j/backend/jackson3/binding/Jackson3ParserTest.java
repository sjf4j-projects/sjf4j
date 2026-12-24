package org.sjf4j.backend.jackson3.binding;

import org.sjf4j.JsonType;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.TypeRegistry;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Jackson3ParserTest {

    @Test
    void exactNumbersAfterTokenLookahead() throws Exception {
        String literal = "0.123456789123456789";
        java.math.BigDecimal expected = new java.math.BigDecimal(literal);
        Jackson3Binder binder = new Jackson3Binder(NodeConfig.EXACT_NUMBERS);
        for (boolean utf8 : new boolean[]{false, true}) {
            for (boolean raw : new boolean[]{false, true}) {
                try (Jackson3Parser parser = utf8
                        ? binder.createParser(literal.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        : binder.createParser(literal)) {
                    assertEquals(JsonType.NUMBER, parser.peek());
                    assertEquals(expected, raw ? parser.readRaw()
                            : parser.readNumberExact());
                    parser.endDocument();
                }
            }
        }
    }

    @Test
    void readsCharsDirectlyWithUtf8AndPrefetchedTokens() throws Exception {
        String json = "[\"A\",\"\\n\",\"é\",\"😀\",null,\"\",12]";
        for (boolean utf8 : new boolean[]{false, true}) {
            Jackson3Parser parser = utf8
                ? new Jackson3Binder().createParser(
                        json.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                : parser(json);
            try {
                assertTrue(parser.beginArray());
                assertEquals(JsonType.STRING, parser.peek());
                assertEquals('A', parser.readCharValue());
                assertEquals('\n', parser.readCharValue());
                assertEquals(Character.valueOf('é'), parser.readChar());
                assertThrows(BindingException.class, parser::readCharValue);
                assertEquals(JsonType.NULL, parser.peek());
                assertNull(parser.readChar());
                BindingException empty = assertThrows(BindingException.class, parser::readChar);
                assertEquals("cannot read char: expected single-character string, but length was 0",
                        empty.getMessage());
                assertThrows(BindingException.class, parser::readCharValue);
                assertFalse(parser.nextElement());
                parser.endDocument();
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void matchesPrefetchedFieldNamesWithoutLosingThePendingValue() throws Exception {
        NameMatcher matcher = new Jackson3NameMatcher("id", "name");

        {
            Jackson3Parser parser =
                     parser("{\"id\":7,\"unknown\":true,\"name\":\"Ada\"}");
            try {
                assertTrue(parser.beginObject());

                assertEquals(0, parser.nextNameMatch(matcher));
                assertEquals(7, parser.readIntValue());

                assertEquals(NameMatcher.UNKNOWN, parser.nextNameMatch(matcher));
                assertEquals("unknown", parser.currentName());
                assertTrue(parser.readBooleanValue());

                assertEquals(1, parser.nextNameMatch(matcher));
                assertEquals("Ada", parser.readString());

                assertEquals(NameMatcher.OBJECT_END, parser.nextNameMatch(matcher));
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void fusedNameMatchingConsumesSuppliedPropertyNameAndKeepsValuePending() throws Exception {
        JsonParser nativeParser = new JsonFactory().createParser(
                ObjectReadContext.empty(),
                "{\\"id\\":7,\\"name\\":\\"Ada\\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(JsonToken.START_OBJECT, nativeParser.nextToken());
        assertEquals(JsonToken.PROPERTY_NAME, nativeParser.nextToken());

        Jackson3Parser parser = new Jackson3Parser(nativeParser);
        try {
            NameMatcher matcher = new Jackson3NameMatcher("id", "name");
            assertEquals(0, parser.nextNameMatch(matcher));
            assertEquals("id", parser.currentName());
            assertEquals(7, parser.readIntValue());

            assertEquals(1, parser.nextNameMatch(matcher));
            assertEquals("name", parser.currentName());
            assertEquals("Ada", parser.readString());

            assertEquals(NameMatcher.OBJECT_END, parser.nextNameMatch(matcher));
            parser.endDocument();
        } finally {
            parser.close();
        }
    }

    @Test
    void expectedNameMatchingHandlesCanonicalAliasesAndUnknownForStringAndUtf8() throws Exception {
        NameMatcher matcher = new Jackson3NameMatcher(
                new String[]{"id", "name"},
                new String[][]{{}, {"legacyName"}});
        String json = "{\"id\":7,\"unknown\":{\"nested\":[1]},"
                + "\"legacyName\":\"Ada\",\"name\":\"Eve\"}";

        for (boolean utf8 : new boolean[]{false, true}) {
            Jackson3Binder binder = new Jackson3Binder();
            Jackson3Parser parser = utf8
                    ? binder.createParser(json.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    : binder.createParser(json);
            try {
                assertTrue(parser.beginObject());
                // Successful prepared-name match.
                assertEquals(0, parser.nextNameMatch(matcher, 0));
                assertEquals(7, parser.readIntValue());

                // A missed expected name must leave the cursor on that name.
                assertEquals(NameMatcher.UNKNOWN, parser.nextNameMatch(matcher, 1));
                assertEquals("unknown", parser.currentName());
                parser.skip();

                // Alias resolution must still use the general matcher.
                assertEquals(1, parser.nextNameMatch(matcher, 0));
                assertEquals("Ada", parser.readString());

                assertEquals(1, parser.nextNameMatch(matcher, 1));
                assertEquals("Eve", parser.readString());

                assertEquals(NameMatcher.OBJECT_END, parser.nextNameMatch(matcher, 2));
                parser.endDocument();
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void preservesPeekAndConditionalStateAcrossObjectsAndArrays() throws Exception {
        {
            Jackson3Parser parser = parser("{\"id\":7,\"name\":\"Ada\"}");
            try {
                assertEquals(JsonType.OBJECT, parser.peek());
                assertFalse(parser.readIfNull());
                assertTrue(parser.beginObject());
                assertEquals("id", parser.nextName());
                assertFalse(parser.readIfNull());
                assertEquals(JsonType.NUMBER, parser.peek());
                assertEquals(7, parser.readIntValue());
                assertEquals("name", parser.nextName());
                assertEquals("Ada", parser.readString());
                assertNull(parser.nextName());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }

        {
            Jackson3Parser parser = parser("[null]");
            try {
                assertTrue(parser.beginArray());
                assertTrue(parser.nextElement());
                assertEquals(JsonType.NULL, parser.peek());
                assertTrue(parser.readIfNull());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void consumesTheCurrentTokenOfASuppliedParser() throws Exception {
        JsonParser nativeParser = new JsonFactory().createParser(
                ObjectReadContext.empty(), "{\"id\":7}");
        nativeParser.nextToken();

        {
            Jackson3Parser parser = new Jackson3Binder(new JsonFactory()).createParser(nativeParser);
            try {
                assertTrue(parser.beginObject());
                assertEquals("id", parser.nextName());
                assertEquals(7, parser.readIntValue());
                assertNull(parser.nextName());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void matchesCanonicalNamesNativelyAndAliasesThroughFallback() throws Exception {
        PojoInfo pojoInfo = TypeRegistry.requireRegisteredPojoInfo(User.class);
        NameMatcher matcher = new Jackson3NameMatcher(pojoInfo.settableProperties);
        int id = matcher.fallback("id");
        int name = matcher.fallback("name");

        {
            Jackson3Parser parser = parser("{\"unknown\":[1,{\"nested\":true}],\"legacyName\":\"Ada\",\"id\":7}");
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
            Jackson3Parser parser = parser("[1.9,128,1.25e2,123456789012345678901234567890,1.20e-3,\"x\",null,\"\",\"xy\"]");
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
    void readsPrimitiveIntsAndLongsWithoutChangingNumericSemantics() throws Exception {
        {
            Jackson3Parser parser = parser("[0,-1,1.9,2147483647,-2147483648,9223372036854775807]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(0, parser.readIntValue());
                assertEquals(-1L, parser.readLongValue());
                assertEquals(1, parser.readIntValue());
                assertEquals(Integer.MAX_VALUE, parser.readIntValue());
                assertEquals(Integer.MIN_VALUE, parser.readIntValue());
                assertEquals(Long.MAX_VALUE, parser.readLongValue());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsRawNodesAndRejectsTrailingDocuments() throws Exception {
        {
            Jackson3Parser parser = parser(
                "{\"text\":\"Ada\",\"number\":7,\"enabled\":true,\"empty\":null,"
                        + "\"nested\":{\"first\":\"one\"},\"items\":[false,{\"second\":2}]}");
            try {
                Map<?, ?> value = (Map<?, ?>) parser.readRaw();

                assertEquals(LinkedHashMap.class, value.getClass());
                assertEquals(Arrays.asList("text", "number", "enabled", "empty", "nested", "items"),
                        Arrays.asList(value.keySet().toArray()));
                assertEquals("Ada", value.get("text"));
                assertEquals(7, value.get("number"));
                assertEquals(true, value.get("enabled"));
                assertNull(value.get("empty"));
                assertEquals(LinkedHashMap.class, value.get("nested").getClass());
                assertEquals(ArrayList.class, value.get("items").getClass());
                assertThrows(Exception.class, parser::peek);
                parser.endDocument();

            } finally {
                parser.close();
            }
        }

        {
            Jackson3Parser parser = parser("null null");
            try {
                assertTrue(parser.readIfNull());
                assertThrows(IOException.class, parser::endDocument);

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsCanonicalUuidWithoutStringAndKeepsPrefetchedState() throws Exception {
        String text = "123e4567-e89b-12d3-a456-426614174000";
        java.util.UUID uuid = java.util.UUID.fromString(text);
        {
            Jackson3Parser parser = parser("[\"" + text + "\",null,\"" + text + "\"]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(JsonType.STRING, parser.peek());
                assertEquals(uuid, parser.readUuid());
                assertNull(parser.readUuid());
                assertFalse(parser.readIfNull());
                assertEquals(uuid, parser.readUuid());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }

        {
            Jackson3Parser parser = parser("{\"id\":\"" + text + "\"}");
            try {
                assertTrue(parser.beginObject());
                assertEquals("id", parser.nextName());
                assertEquals(uuid, parser.readUuid());
                assertNull(parser.nextName());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }

        {
            Jackson3Parser parser = parser("[\"invalid\",42]");
            try {
                assertTrue(parser.beginArray());
                assertThrows(IllegalArgumentException.class, parser::readUuid);
                assertThrows(IOException.class, parser::readUuid);
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsUuidFromUtf8Parser() throws Exception {
        String text = "ffffffff-0000-1234-abcd-000000000000";
        {
            Jackson3Parser parser = new Jackson3Parser(
                new JsonFactory().createParser(ObjectReadContext.empty(),
                        ("\"" + text + "\"").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            try {
                assertEquals(java.util.UUID.fromString(text), parser.readUuid());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsRawCollectionsAcrossSizes() throws Exception {
        for (int count = 0; count <= 8; count++) {
            StringBuilder objectJson = new StringBuilder("{");
            StringBuilder arrayJson = new StringBuilder("[");
            Map<String, Object> expectedObject = new LinkedHashMap<>();
            List<Object> expectedArray = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                if (i != 0) {
                    objectJson.append(',');
                    arrayJson.append(',');
                }
                objectJson.append('"').append("k").append(i).append("\":").append(i);
                arrayJson.append(i);
                expectedObject.put("k" + i, i);
                expectedArray.add(i);
            }
            objectJson.append('}');
            arrayJson.append(']');

            try (Jackson3Parser p = parser(objectJson.toString())) {
                Map<String, Object> value = p.readRawObject();
                assertEquals(LinkedHashMap.class, value.getClass());
                assertEquals(expectedObject, value);
                assertEquals(new ArrayList<>(expectedObject.keySet()),
                        new ArrayList<>(value.keySet()));
                p.endDocument();
            }
            try (Jackson3Parser p = parser(arrayJson.toString())) {
                List<Object> value = p.readRawArray();
                assertEquals(ArrayList.class, value.getClass());
                assertEquals(expectedArray, value);
                p.endDocument();
            }
        }

        try (Jackson3Parser p = parser("{\"a\":1,\"b\":2,\"c\":3,\"d\":4,\"e\":5,\"a\":6,\"f\":[null,{\"ok\":true}]}")) {
            Map<String, Object> value = p.readRawObject();
            assertEquals(Arrays.asList("a", "b", "c", "d", "e", "f"),
                    new ArrayList<>(value.keySet()));
            assertEquals(6, value.get("a"));
            assertEquals(2, ((List<?>) value.get("f")).size());
            p.endDocument();
        }
    }

    @Test
    void logicalArrayTraversalConsumesPendingValues() throws Exception {
        String json = "[\"A\",null,7,{\"id\":3},[\"x\"]]";
        Jackson3Binder binder = new Jackson3Binder();
        for (boolean utf8 : new boolean[]{false, true}) {
            try (Jackson3Parser p = utf8
                    ? binder.createParser(json.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    : binder.createParser(json)) {
                assertTrue(p.beginArray());
                assertTrue(p.nextElement());
                assertEquals("A", p.readString());
                assertTrue(p.nextElement());
                assertNull(p.readString());
                assertTrue(p.nextElement());
                assertThrows(IllegalStateException.class, p::nativeParser);
                assertEquals(7, p.readIntValue());
                assertTrue(p.nextElement());
                assertTrue(p.beginObject());
                assertEquals("id", p.nextName());
                assertEquals(3, p.readIntValue());
                assertNull(p.nextName());
                assertTrue(p.nextElement());
                assertTrue(p.beginArray());
                assertTrue(p.nextElement());
                assertEquals("x", p.readString());
                assertFalse(p.nextElement());
                assertFalse(p.nextElement());
                p.endDocument();
            }
        }
    }

    private static Jackson3Parser parser(String json) throws IOException {
        return new Jackson3Parser(new JsonFactory().createParser(ObjectReadContext.empty(), json));
    }

    static class User {
        public int id;

        @NodeProperty(aliases = "legacyName")
        public String name;
    }
    @Test
    void readsNestedRawValuesAfterArrayEndProbes() throws Exception {
        String json = "[null,{\"a\":[1,true,{\"b\":null}]},[\"x\",2],false]";
        Jackson3Binder binder = new Jackson3Binder();
        for (boolean utf8 : new boolean[]{false, true}) {
            try (Jackson3Parser parser = utf8
                    ? binder.createParser(json.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    : binder.createParser(json)) {
                assertTrue(parser.beginArray());

                assertTrue(parser.nextElement());
                assertNull(parser.readRaw());

                assertTrue(parser.nextElement());
                Map<?, ?> object = (Map<?, ?>) parser.readRaw();
                assertEquals(LinkedHashMap.class, object.getClass());
                List<?> nested = (List<?>) object.get("a");
                assertEquals(3, nested.size());
                assertEquals(1, nested.get(0));
                assertEquals(true, nested.get(1));
                assertNull(((Map<?, ?>) nested.get(2)).get("b"));

                assertTrue(parser.nextElement());
                assertEquals(Arrays.asList("x", 2), parser.readRaw());

                assertTrue(parser.nextElement());
                assertEquals(false, parser.readRaw());

                assertFalse(parser.nextElement());
                parser.endDocument();
            }
        }
    }


}
