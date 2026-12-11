package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.Sjf4j;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SchemaValidationTest {

    @Test
    public void testTypeEnumConst() {
        String json =
                "{\n" +
                "  \"type\": \"string\",\n" +
                "  \"enum\": [\"a\", \"b\"],\n" +
                "  \"const\": \"a\"\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid("a"));
        assertFalse(plan.isValid("b"));
        assertFalse(plan.isValid(1));
    }

    @Test
    public void testValidateSuccessReusesSharedResult() {
        JsonSchema schema = JsonSchema.fromJson("{\"type\":\"string\"}");
        SchemaPlan plan = schema.formulate();

        ValidationResult result = plan.validate("ok");
        assertSame(ValidationResult.SUCCESS, result);
    }


    @Test
    public void testInferClassifiesPojoObject() {
        PlainPojo value = new PlainPojo();

        Instance node = Instance.infer(value);

        assertSame(value, node.node());
        assertEquals(JsonType.OBJECT, node.jsonType());
        assertEquals(NodeKind.OBJECT_POJO, node.kind());
        assertFalse(node.kind().isValueCodec());
    }

    @Test
    public void testInstanceRetainsOriginalAndRawForValueEncoding() {
        StringValue value = new StringValue();
        Instance instance = Instance.infer(value);

        assertSame(value, instance.node());
        assertTrue(instance.kind().isValueCodec());
        assertEquals("value", instance.raw());
        assertEquals(JsonType.STRING, instance.jsonType());
        assertEquals(1, value.encodes);

        SchemaPlan nullPlan = JsonSchema.fromJson("{\"type\":\"null\",\"const\":null}").formulate();
        assertFalse(nullPlan.isValid(value));
        assertTrue(nullPlan.isValid(null));
        assertTrue(JsonSchema.fromJson("{\"type\":\"string\",\"const\":\"value\"}").formulate().isValid(value));
        assertFalse(JsonSchema.fromJson("{\"enum\":[null]}").formulate().isValid(value));
        assertTrue(JsonSchema.fromJson("{\"enum\":[\"value\"]}").formulate().isValid(value));

        // Reusing the wrapper must never expose a stale converted value.
        instance.reuse("plain", "plain", NodeKind.VALUE_STRING);
        assertEquals("plain", instance.node());
        assertEquals("plain", instance.raw());
        assertFalse(instance.kind().isValueCodec());
    }

    @Test
    public void testEncodedContainerValueIsAtomicForStructureKeywords() {
        MapValue objectValue = new MapValue();
        Instance mapInstance = Instance.infer(objectValue);
        assertSame(objectValue, mapInstance.node());
        assertEquals(Collections.emptyMap(), mapInstance.raw());
        assertEquals(JsonType.UNKNOWN, mapInstance.jsonType());
        assertEquals(NodeKind.VALUE_CODEC_MAP, mapInstance.kind());
        assertTrue(mapInstance.kind().isValueCodec());
        assertTrue(JsonSchema.fromJson("{\"const\":{}}").formulate().isValid(objectValue));
        assertFalse(JsonSchema.fromJson("{\"type\":\"object\"}").formulate().isValid(objectValue));

        ListValue listValue = new ListValue();
        Instance listInstance = Instance.infer(listValue);
        assertSame(listValue, listInstance.node());
        assertEquals(Collections.emptyList(), listInstance.raw());
        assertEquals(JsonType.UNKNOWN, listInstance.jsonType());
        assertEquals(NodeKind.VALUE_CODEC_LIST, listInstance.kind());
        assertTrue(JsonSchema.fromJson("{\"const\":[]}").formulate().isValid(listValue));
        assertFalse(JsonSchema.fromJson("{\"type\":\"array\"}").formulate().isValid(listValue));
    }

    @Test
    public void testNumberKeywords() {
        String json =
                "{\n" +
                "  \"type\": \"number\",\n" +
                "  \"minimum\": 0,\n" +
                "  \"exclusiveMaximum\": 10,\n" +
                "  \"multipleOf\": 2\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(2));
        assertTrue(plan.isValid(8));
        assertFalse(plan.isValid(10));
        assertFalse(plan.isValid(3));
    }

    @Test
    public void testExactNumericBounds() {
        BigInteger max = new BigInteger("18446744073709551615");
        SchemaPlan maximum = JsonSchema.fromNode(Collections.singletonMap("maximum", max)).formulate();
        assertTrue(maximum.isValid(max));
        assertFalse(maximum.isValid(max.add(BigInteger.ONE)));
        SchemaPlan minimum = JsonSchema.fromNode(Collections.singletonMap("minimum", max.negate())).formulate();
        assertTrue(minimum.isValid(max.negate()));
        assertFalse(minimum.isValid(max.negate().subtract(BigInteger.ONE)));

        BigDecimal bound = new BigDecimal("972783798187987123879878123.18878137");
        BigDecimal delta = new BigDecimal("0.000000001");
        SchemaPlan exclusiveMaximum = JsonSchema.fromNode(
                Collections.singletonMap("exclusiveMaximum", bound)).formulate();
        assertTrue(exclusiveMaximum.isValid(bound.subtract(delta)));
        assertFalse(exclusiveMaximum.isValid(bound));
        assertFalse(exclusiveMaximum.isValid(bound.add(delta)));
        SchemaPlan exclusiveMinimum = JsonSchema.fromNode(
                Collections.singletonMap("exclusiveMinimum", bound.negate())).formulate();
        assertTrue(exclusiveMinimum.isValid(bound.negate().add(delta)));
        assertFalse(exclusiveMinimum.isValid(bound.negate()));
        assertFalse(exclusiveMinimum.isValid(bound.negate().subtract(delta)));

        SchemaPlan largeLong = JsonSchema.fromJson("{\"maximum\":9007199254740992}").formulate();
        assertFalse(largeLong.isValid(9007199254740993L));
        SchemaPlan huge = JsonSchema.fromNode(
                Collections.singletonMap("exclusiveMinimum", new BigDecimal("1e400"))).formulate();
        assertTrue(huge.isValid(new BigDecimal("2e400")));
        assertFalse(huge.isValid(new BigDecimal("1e400")));
    }

    @Test
    public void testMultipleOfDoesNotRoundQuotient() {
        SchemaPlan three = JsonSchema.fromJson("{\"multipleOf\":3}").formulate();
        assertTrue(three.isValid(300000000000000000000d));
        assertFalse(three.isValid(100000000000000000000d));
        assertTrue(three.isValid(new BigInteger("300000000000000000000")));
        assertFalse(three.isValid(new BigInteger("100000000000000000000")));
        assertFalse(three.isValid(Double.MIN_VALUE));
        assertTrue(three.isValid(6L));
        assertFalse(three.isValid(7L));
        assertTrue(three.isValid(12.0d));
        assertTrue(three.isValid(-12.0f));
        assertFalse(three.isValid(12.5d));
        assertFalse(three.isValid(-12.5f));
        assertFalse(three.isValid(Math.nextDown(6.0d)));
        assertFalse(three.isValid(Math.nextUp(6.0f)));
        assertTrue(three.isValid(-0.0d));
        assertTrue(three.isValid(9007199254740990d));
        assertFalse(three.isValid(9007199254740992d));

        SchemaPlan tenth = JsonSchema.fromNode(
                Collections.singletonMap("multipleOf", new BigDecimal("0.1"))).formulate();
        assertTrue(tenth.isValid(0.3d));
        assertTrue(tenth.isValid(0.3f));
        assertFalse(tenth.isValid(new BigDecimal("0.300000000000000001")));
    }

    @Test
    public void testExactNumericEqualityAndUniqueness() {
        BigDecimal first = new BigDecimal("0.123456789123456789");
        BigDecimal second = new BigDecimal("0.123456789123456790");
        SchemaPlan constPlan = JsonSchema.fromNode(Collections.singletonMap("const", first)).formulate();
        assertTrue(constPlan.isValid(first));
        assertFalse(constPlan.isValid(second));
        SchemaPlan enumPlan = JsonSchema.fromNode(
                Collections.singletonMap("enum", Collections.singletonList(first))).formulate();
        assertTrue(enumPlan.isValid(first));
        assertFalse(enumPlan.isValid(second));
        SchemaPlan unique = JsonSchema.fromJson("{\"uniqueItems\":true}").formulate();
        assertTrue(unique.isValid(Arrays.asList(first, second)));
        assertFalse(unique.isValid(Arrays.asList(first, first.setScale(20))));
        assertFalse(unique.isValid(Arrays.asList(0.1f, new BigDecimal("0.10"))));
        assertFalse(unique.isValid(Arrays.asList(1e18d, 1000000000000000000L)));
        assertTrue(unique.isValid(Arrays.asList(
                Collections.singletonMap("value", first), Collections.singletonMap("value", second))));
        assertFalse(unique.isValid(Arrays.asList(
                Collections.singletonList(first), Collections.singletonList(first.setScale(20)))));
    }

    @Test
    public void testStringKeywords() {
        String json =
                "{\n" +
                    "  \"type\": \"string\",\n" +
                    "  \"minLength\": 2,\n" +
                    "  \"maxLength\": 4,\n" +
                    "  \"pattern\": \"^[a-z]+$\"\n" +
                    "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid("ab"));
        assertTrue(plan.isValid("abcd"));
        assertFalse(plan.isValid("a"));
        assertFalse(plan.isValid("abcde"));
        assertFalse(plan.isValid("AB"));
    }

    @Test
    public void testJsonContentMediaType() {
        SchemaRegistry registry = new SchemaRegistry(SchemaDialect.DRAFT_07);
        SchemaPlan json = JsonSchema.fromJson("{\"contentMediaType\":\"application/json\"}").formulate(registry);
        SchemaPlan base64Json = JsonSchema.fromJson("{\"contentEncoding\":\"base64\",\"contentMediaType\":\"application/json\"}").formulate(registry);

        assertTrue(json.isValid("{\"foo\":\"bar\"}"));
        assertFalse(json.isValid("{:}"));
        assertFalse(json.isValid("{\"foo\":\"bar\",}"));
        assertFalse(json.isValid("{\"foo\":\"bar\":}"));
        for (String content : Arrays.asList(",1", ":1", "1,", "1:", "tru", "01", "1.", "1e",
                "\"\\x\"", "\"line\nbreak\"")) {
            assertFalse(json.isValid(content), content);
        }
        assertFalse(json.isValid("{\"" + (char) 1 + "\":1}"));
        assertFalse(base64Json.isValid("/w=="));
        SchemaPlan base64 = JsonSchema.fromJson("{\"contentEncoding\":\"base64\"}").formulate(registry);
        assertTrue(base64.isValid("/w=="));
        assertTrue(base64Json.isValid("eyJmb28iOiAiYmFyIn0K"));
        assertFalse(base64Json.isValid("ezp9Cg=="));
    }

    @Test
    public void testStringLengthCountsCodePoints() {
        String json =
                "{\n" +
                "  \"type\": \"string\",\n" +
                "  \"minLength\": 2,\n" +
                "  \"maxLength\": 2\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid("e\u0301"));
    }

    @Test
    public void testArrayKeywords() {
        String json =
                "{\n" +
                        "  \"type\": \"array\",\n" +
                        "  \"minItems\": 1,\n" +
                        "  \"maxItems\": 3,\n" +
                        "  \"uniqueItems\": true,\n" +
                        "  \"items\": { \"type\": \"integer\" }\n" +
                        "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Arrays.asList(1, 2)));
        assertFalse(plan.isValid(Collections.emptyList()));
        assertFalse(plan.isValid(Arrays.asList(1, 1)));
        assertFalse(plan.isValid(Arrays.asList(1, "a")));
    }

    @Test
    public void testTupleItems() {
        String json =
                "{\n" +
                "  \"type\": \"array\",\n" +
                "  \"prefixItems\": [\n" +
                "    { \"type\": \"string\" },\n" +
                "    { \"type\": \"number\" }\n" +
                "  ],\n" +
                "  \"items\": false\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Arrays.asList("a", 1)));
        assertFalse(plan.isValid(Arrays.asList("a", 1, 2)));
    }

    @Test
    public void testDraft2019TupleItemsCompatibility() {
        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"," +
                "\"type\":\"array\"," +
                "\"items\":[{" +
                "\"type\":\"string\"},{\"type\":\"number\"}]," +
                "\"additionalItems\":false" +
                "}");
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Arrays.asList("a", 1)));
        assertFalse(plan.isValid(Arrays.asList("a", 1, 2)));
        assertFalse(plan.isValid(Arrays.asList(1, 2)));
    }

    @Test
    public void testObjectProperties() {
        String json =
                "{\n" +
                        "  \"type\": \"object\",\n" +
                        "  \"required\": [\"a\"],\n" +
                        "  \"properties\": {\n" +
                        "    \"a\": { \"type\": \"number\" },\n" +
                        "    \"b\": { \"type\": \"string\" }\n" +
                        "  }\n" +
                        "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> ok = new HashMap<String, Object>();
        ok.put("a", 1);
        ok.put("b", "x");

        Map<String, Object> bad = new HashMap<String, Object>();
        bad.put("b", "x");

        assertTrue(plan.isValid(ok));
        assertFalse(plan.isValid(bad));
    }

    @Test
    public void testAdditionalAndPatternProperties() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"patternProperties\": {\n" +
                "    \"^x-\": { \"type\": \"number\" }\n" +
                "  },\n" +
                "  \"additionalProperties\": false\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> ok = new HashMap<String, Object>();
        ok.put("x-a", 1);

        Map<String, Object> bad = new HashMap<String, Object>();
        bad.put("y", 1);

        assertTrue(plan.isValid(ok));
        assertFalse(plan.isValid(bad));
    }

    @Test
    public void testAdditionalPropertiesFalseErrorMessage() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"additionalProperties\": false\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> bad = new HashMap<String, Object>();
        bad.put("y", 1);

        ValidationResult result = plan.validate(bad, true, false);
        assertFalse(result.isValid());
        assertEquals("false", result.getLastError().getKeyword());
        assertEquals("/y", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/additionalProperties", result.getLastError().getKeywordPs().rootedPointerExpr());
        assertEquals("<inline>", result.getLastError().getSchemaUriText());
        assertEquals("schema 'false' always fails",
                result.getLastError().getMessage());

        ValidationException ex = assertThrows(ValidationException.class, () -> plan.requireValid(bad));
        assertTrue(ex.getMessage().contains("/additionalProperties"));
        assertTrue(ex.getMessage().contains("instance=/y"));
        assertTrue(ex.getMessage().contains("schema=<inline>"));
        assertTrue(ex.getMessage().contains("schema 'false' always fails"));
    }

    @Test
    public void testNestedKeywordPathForTypeError() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"properties\": {\n" +
                "    \"name\": { \"type\": \"string\" }\n" +
                "  }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> bad = new HashMap<String, Object>();
        bad.put("name", 1);

        ValidationResult result = plan.validate(bad, true, false);
        assertFalse(result.isValid());
        assertEquals("type", result.getLastError().getKeyword());
        assertEquals("/name", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/properties/name/type", result.getLastError().getKeywordPs().rootedPointerExpr());
    }

    @Test
    public void testNestedKeywordPathForNullLeafTypeError() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"properties\": {\n" +
                "    \"name\": { \"type\": \"string\" }\n" +
                "  }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> bad = new HashMap<>();
        bad.put("name", null);

        ValidationResult result = plan.validate(bad, true, false);
        assertFalse(result.isValid());
        assertEquals("type", result.getLastError().getKeyword());
        assertEquals("/name", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/properties/name/type", result.getLastError().getKeywordPs().rootedPointerExpr());
    }

    @Test
    public void testArrayItemTypeErrorUsesIndexedInstancePathForNullLeaf() {
        JsonSchema schema = JsonSchema.fromJson("{\"type\":\"array\",\"items\":{\"type\":\"string\"}}");
        SchemaPlan plan = schema.formulate();

        ValidationResult result = plan.validate(Arrays.asList("ok", null), true, false);
        assertFalse(result.isValid());
        assertEquals("type", result.getLastError().getKeyword());
        assertEquals("/1", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/items/type", result.getLastError().getKeywordPs().rootedPointerExpr());
    }

    @Test
    public void testReferencedPatternErrorPathForConvertedLeaf() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"properties\": {\n" +
                "    \"site\": { \"$ref\": \"#/$defs/httpsUri\" }\n" +
                "  },\n" +
                "  \"$defs\": {\n" +
                "    \"httpsUri\": { \"type\": \"string\", \"pattern\": \"^https://\" }\n" +
                "  }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> bad = new HashMap<>();
        bad.put("site", URI.create("ftp://example.com"));

        ValidationResult result = plan.validate(bad, true, false);
        assertFalse(result.isValid());
        assertEquals("pattern", result.getLastError().getKeyword());
        assertEquals("/site", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/$defs/httpsUri/pattern", result.getLastError().getKeywordPs().rootedPointerExpr());
    }

    @Test
    public void testPropertyNamesErrorUsesMemberInstancePath() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"propertyNames\": { \"pattern\": \"^[a-z]+$\" }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> bad = new HashMap<String, Object>();
        bad.put("Bad-Name", 1);

        ValidationResult result = plan.validate(bad, true, false);
        assertFalse(result.isValid());
        assertEquals("propertyNames", result.getLastError().getKeyword());
        assertEquals("/Bad-Name", result.getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/propertyNames", result.getLastError().getKeywordPs().rootedPointerExpr());
    }

    @Test
    public void testDependentRequired() {
        String json =
                "{\n" +
                "  \"type\": \"object\",\n" +
                "  \"dependentRequired\": {\n" +
                "    \"a\": [\"b\"]\n" +
                "  }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> ok = new HashMap<>();
        ok.put("a", 1);
        ok.put("b", 2);

        Map<String, Object> bad = new HashMap<>();
        bad.put("a", 1);

        assertTrue(plan.isValid(ok));
        assertFalse(plan.isValid(bad));
    }

    @Test
    public void testDraft2019DependenciesCompatibility() {
        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"," +
                "\"type\":\"object\"," +
                "\"properties\":{" +
                "\"credit_card\":{\"type\":\"number\"}," +
                "\"billing_address\":{\"type\":\"string\"}," +
                "\"name\":{\"type\":\"string\"}" +
                "}," +
                "\"dependencies\":{" +
                "\"credit_card\":[\"billing_address\"]," +
                "\"name\":{\"required\":[\"billing_address\"]}" +
                "}" +
                "}");
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"credit_card\":1,\"billing_address\":\"x\"}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"credit_card\":1}")));
        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"name\":\"x\",\"billing_address\":\"y\"}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"name\":\"x\"}")));
    }

    @Test
    public void testDraft2020DependenciesCompatibility() {
        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\"," +
                "\"type\":\"object\"," +
                "\"dependencies\":{\"a\":[\"b\"]}" +
                "}");
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"a\":1,\"b\":2}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"a\":1}")));
    }

    @Test
    public void testLogicKeywords() {
        String json =
                "{\n" +
                "  \"oneOf\": [\n" +
                "    { \"type\": \"string\" },\n" +
                "    { \"type\": \"number\" }\n" +
                "  ]\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid("a"));
        assertTrue(plan.isValid(1));
        assertFalse(plan.isValid(true));
    }

    @Test
    public void testFailFastOneOfSkipsPropertiesInFailedCandidate() {
        SchemaPlan plan = JsonSchema.fromJson("{" +
                "\"oneOf\":[" +
                "{\"required\":[\"missing\"],\"properties\":{\"present\":true}}," +
                "{\"required\":[\"present\"]}" +
                "]}").formulate();
        int[] entrySetCalls = {0};
        Map<String, Object> instance = new HashMap<String, Object>() {
            @Override
            public Set<Map.Entry<String, Object>> entrySet() {
                entrySetCalls[0]++;
                return super.entrySet();
            }
        };
        instance.put("present", 1);

        assertTrue(plan.isValid(instance));
        assertEquals(0, entrySetCalls[0]);
    }

    @Test
    public void testFailFastOneOfChecksLaterMatchingCandidate() {
        SchemaPlan plan = JsonSchema.fromJson("{" +
                "\"oneOf\":[{\"required\":[\"a\"]},{\"required\":[\"a\"]}]" +
                "}").formulate();

        ValidationResult result = plan.validate(Collections.singletonMap("a", 1), true, false);
        assertFalse(result.isValid());
        assertEquals("oneOf", result.getLastError().getKeyword());
    }

    @Test
    public void testNonFailFastAggregatesErrorsAfterRequiredFailure() {
        SchemaPlan plan = JsonSchema.fromJson("{" +
                "\"required\":[\"missing\"]," +
                "\"properties\":{\"present\":{\"type\":\"string\"}}" +
                "}").formulate();

        ValidationResult result = plan.validate(Collections.singletonMap("present", 1));
        assertFalse(result.isValid());
        List<ValidationResult.Detail> errors = result.getErrors();
        assertEquals(2, errors.size());
        assertEquals("required", errors.get(0).getKeyword());
        assertEquals("type", errors.get(1).getKeyword());
    }

    @Test
    public void testIfThenElse() {
        String json =
                "{\n" +
                "  \"if\": { \"properties\": { \"a\": { \"const\": 1 } } },\n" +
                "  \"then\": { \"required\": [\"b\"] },\n" +
                "  \"else\": { \"required\": [\"c\"] }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        Map<String, Object> ok1 = new HashMap<>();
        ok1.put("a", 1);
        ok1.put("b", 2);

        Map<String, Object> ok2 = new HashMap<>();
        ok2.put("a", 2);
        ok2.put("c", 3);

        Map<String, Object> ok3 = new HashMap<>();
        ok3.put("a", 2);
        ok3.put("d", 4);

        assertTrue(plan.isValid(ok1));
        assertTrue(plan.isValid(ok2));
        assertFalse(plan.isValid(ok3));
    }

    @Test
    public void testDependentSchemas1() {
        String json =
                "{\n" +
                        "  \"type\": \"object\",\n" +
                        "  \"properties\": {\n" +
                        "    \"a\": { \"type\": \"number\" },\n" +
                        "    \"b\": { \"type\": \"string\" }\n" +
                        "  },\n" +
                        "  \"dependentSchemas\": {\n" +
                        "    \"a\": {\n" +
                        "      \"required\": [\"b\"]\n" +
                        "    }\n" +
                        "  }\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"a\":1,\"b\":\"x\"}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"a\":1}")));
        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"b\":\"x\"}")));
    }

    @Test
    public void testPropertyNames1() {
        String json =
                "{\n" +
                        "  \"type\": \"object\",\n" +
                        "  \"propertyNames\": {\n" +
                        "    \"pattern\": \"^[a-z]+$\"\n" +
                        "  }\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"abc\":1}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"Abc\":1}")));
    }

    @Test
    public void testContains1() {
        String json =
                "{\n" +
                        "  \"type\": \"array\",\n" +
                        "  \"contains\": { \"type\": \"number\" }\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(JsonArray.fromJson("[\"a\",1]")));
        assertFalse(plan.isValid(JsonArray.fromJson("[\"a\",\"b\"]")));
    }

    @Test
    public void testContainsMinMax() {
        String json =
                "{\n" +
                        "  \"type\": \"array\",\n" +
                        "  \"contains\": { \"type\": \"number\" },\n" +
                        "  \"minContains\": 2\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(JsonArray.fromJson("[1,2]")));
        assertFalse(plan.isValid(JsonArray.fromJson("[1,\"a\"]")));
    }

    @Test
    public void testUnevaluatedProperties1() {
        String json =
                "{\n" +
                        "  \"type\": \"object\",\n" +
                        "  \"properties\": {\n" +
                        "    \"a\": { \"type\": \"number\" }\n" +
                        "  },\n" +
                        "  \"unevaluatedProperties\": false\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"a\":1}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"a\":1,\"b\":2}")));
    }

    @Test
    public void testUnevaluatedPropertiesAllOf() {
        String json =
                "{\n" +
                        "  \"allOf\": [\n" +
                        "    { \"properties\": { \"a\": { \"type\": \"number\" } } },\n" +
                        "    { \"properties\": { \"b\": { \"type\": \"string\" } } }\n" +
                        "  ],\n" +
                        "  \"unevaluatedProperties\": false\n" +
                        "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"a\":1,\"b\":\"x\"}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"a\":1,\"b\":\"x\",\"c\":3}")));
    }

    @Test
    public void testUnevaluatedItems1() {
        String json =
                "{\n" +
                "  \"type\": \"array\",\n" +
                "  \"prefixItems\": [\n" +
                "    { \"type\": \"number\" }\n" +
                "  ],\n" +
                "  \"unevaluatedItems\": false\n" +
                "}";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(JsonArray.fromJson("[1]")));
        assertFalse(plan.isValid(JsonArray.fromJson("[1,2]")));
    }

    @Test
    public void testFormatEmail() {
        String json =
                "{\n" +
                "  \"type\": \"string\",\n" +
                "  \"format\": \"email\"\n" +
                "}";

        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid("a@b.com"));
        assertTrue(plan.isValid("not-email"));

        ValidationResult result = plan.validate("not-email", false, true);
        assertFalse(result.isValid());
    }

    @Test
    public void testFormatAssertionVocabularyForcesValidation() {
        ObjectSchema metaSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"http://localhost:1234/draft2020-12/format-assertion-true.json\"," +
                "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\"," +
                "\"$vocabulary\":{" +
                "\"https://json-schema.org/draft/2020-12/vocab/core\":true," +
                "\"https://json-schema.org/draft/2020-12/vocab/format-assertion\":true" +
                "}," +
                "\"$dynamicAnchor\":\"meta\"," +
                "\"allOf\":[" +
                "{\"$ref\":\"https://json-schema.org/draft/2020-12/meta/core\"}," +
                "{\"$ref\":\"https://json-schema.org/draft/2020-12/meta/format-assertion\"}" +
                "]" +
                "}");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{\"$schema\":\"http://localhost:1234/draft2020-12/format-assertion-true.json\",\"type\":\"string\",\"format\":\"email\"}");
        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("a@b.com"));
        assertFalse(plan.isValid("not-email"));
    }

    @Test
    public void testValidationKeywordRemainsActiveWhenVocabularyIsOptional() {
        ObjectSchema metaSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/meta/no-validation\"," +
                "\"$vocabulary\":{" +
                "\"https://json-schema.org/draft/2020-12/vocab/core\":true," +
                "\"https://json-schema.org/draft/2020-12/vocab/validation\":false" +
                "}" +
                "}");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://example.com/meta/no-validation\"," +
                "\"type\":\"string\"" +
                "}");

        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("ok"));
        assertFalse(plan.isValid(1));
    }

    @Test
    public void testMissingValidationVocabularyLeavesValidationKeywordsInactive() {
        ObjectSchema metaSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/meta/core-only\"," +
                "\"$vocabulary\":{" +
                "\"https://json-schema.org/draft/2020-12/vocab/core\":true" +
                "}" +
                "}");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://example.com/meta/core-only\"," +
                "\"type\":\"string\"" +
                "}");
        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("ok"));
        assertTrue(plan.isValid(1));
    }

    @Test
    public void testOptionalFormatAssertionVocabularyStillForcesAssertionWhenRecognized() {
        ObjectSchema metaSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/meta/format-optional\"," +
                "\"$vocabulary\":{" +
                "\"https://json-schema.org/draft/2020-12/vocab/core\":true," +
                "\"https://json-schema.org/draft/2020-12/vocab/format-assertion\":false" +
                "}" +
                "}");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://example.com/meta/format-optional\"," +
                "\"type\":\"string\"," +
                "\"format\":\"email\"" +
                "}");
        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("a@b.com"));
        assertFalse(plan.isValid("not-email"));
    }

    @Test
    public void testFormatAnnotationVocabularyAloneDoesNotForceAssertion() {
        ObjectSchema metaSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/meta/format-annotation-only\"," +
                "\"$vocabulary\":{" +
                "\"https://json-schema.org/draft/2020-12/vocab/core\":true," +
                "\"https://json-schema.org/draft/2020-12/vocab/validation\":true," +
                "\"https://json-schema.org/draft/2020-12/vocab/format-annotation\":true" +
                "}" +
                "}");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://example.com/meta/format-annotation-only\"," +
                "\"type\":\"string\"," +
                "\"format\":\"email\"" +
                "}");
        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("a@b.com"));
        assertTrue(plan.isValid("not-email"));
    }

    @Test
    public void testDraft2019FormatVocabularyActivatesFormatWithoutAssertion() {
        SchemaLoader loader = new SchemaLoader.Local(SchemaLoader.DEFAULT_JSON_SCHEMA_DIR);
        URI uri = loader.resolve(URI.create("draft2019-09/schema.json"));
        JsonSchema metaSchema = loader.load(uri);
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(uri, metaSchema);

        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"," +
                "\"type\":\"string\"," +
                "\"format\":\"email\"" +
                "}");
        SchemaPlan plan = schema.formulate(registry);

        assertTrue(plan.isValid("a@b.com"));
        assertTrue(plan.isValid("not-email"));
        assertFalse(plan.validate("not-email", false, true).isValid());
    }

    @Test
    public void testDraft2019RecursiveKeywordsCompatibility() {
        JsonSchema schema = JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"," +
                "\"$recursiveAnchor\":true," +
                "\"type\":\"object\"," +
                "\"properties\":{" +
                "\"value\":{\"type\":\"string\"}," +
                "\"child\":{\"$recursiveRef\":\"#\"}" +
                "}" +
                "}");
        SchemaPlan plan = schema.formulate();

        assertTrue(plan.isValid(Sjf4j.global().fromJson("{\"value\":\"root\",\"child\":{\"value\":\"leaf\"}}")));
        assertFalse(plan.isValid(Sjf4j.global().fromJson("{\"value\":\"root\",\"child\":{\"value\":1}}")));
    }

    @Test
    public void testUnknownKeywordIgnored() {
        String json =
                "{\n" +
                "  \"type\": \"string\",\n" +
                "  \"x-internal\": {\n" +
                "    \"$id\": \"ignored\",\n" +
                "    \"type\": 123\n" +
                "  }\n" +
                "}\n";
        JsonSchema schema = JsonSchema.fromJson(json);

        SchemaPlan plan = assertDoesNotThrow(() -> schema.formulate());
        assertTrue(plan.isValid("ok"));
        assertFalse(plan.isValid(1));
    }

    @Test
    public void testUnknownFormatIgnoredInStrictMode() {
        JsonSchema schema = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"unknown\"}");
        SchemaPlan plan = assertDoesNotThrow(() -> schema.formulate());

        assertTrue(plan.validate("still-valid", false, true).isValid());
    }

    @Test
    public void testStrictFormatValidators() {
        JsonSchema hostname = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"hostname\"}");
        SchemaPlan hostnamePlan = hostname.formulate();
        assertTrue(hostnamePlan.validate("hostname", false, true).isValid());

        JsonSchema ipv6 = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"ipv6\"}");
        SchemaPlan ipv6Plan = ipv6.formulate();
        assertTrue(ipv6Plan.validate("::1", false, true).isValid());

        JsonSchema relativeJsonPointer = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"relative-json-pointer\"}");
        SchemaPlan relativeJsonPointerPlan = relativeJsonPointer.formulate();
        assertTrue(relativeJsonPointerPlan.validate("0#", false, true).isValid());

        JsonSchema uriTemplate = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"uri-template\"}");
        SchemaPlan uriTemplatePlan = uriTemplate.formulate();
        assertTrue(uriTemplatePlan.validate("http://example.com/dictionary", false, true).isValid());
    }

    @Test
    public void testStrictFormatValidatorsForDraft2020Fixes() {
        SchemaPlan time = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"time\"}").formulate();
        assertTrue(time.validate("23:59:60Z", false, true).isValid());
        assertTrue(time.validate("01:29:60+01:30", false, true).isValid());
        assertFalse(time.validate("23:59:60+00:30", false, true).isValid());
        assertFalse(time.validate("12:00:00", false, true).isValid());

        SchemaPlan dateTime = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"date-time\"}").formulate();
        assertTrue(dateTime.validate("1998-12-31T23:59:60Z", false, true).isValid());
        assertFalse(dateTime.validate("+11963-06-19T08:30:06.283185Z", false, true).isValid());
        assertFalse(dateTime.validate("1990-12-31T15:59:59-24:00", false, true).isValid());

        SchemaPlan duration = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"duration\"}").formulate();
        assertTrue(duration.validate("P1Y2M3DT4H5M6S", false, true).isValid());
        assertFalse(duration.validate("P", false, true).isValid());
        assertFalse(duration.validate("PT", false, true).isValid());
        assertFalse(duration.validate("P1YT", false, true).isValid());
        assertFalse(duration.validate("PT0.5S", false, true).isValid());
        assertFalse(duration.validate("P1Y2D", false, true).isValid());
        assertFalse(duration.validate("PT1H2S", false, true).isValid());

        SchemaPlan email = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"email\"}").formulate();
        assertTrue(email.validate("\"joe bloggs\"@example.com", false, true).isValid());
        assertTrue(email.validate("joe.bloggs@[127.0.0.1]", false, true).isValid());
        assertTrue(email.validate("joe.bloggs@[IPv6:::1]", false, true).isValid());
        assertFalse(email.validate("joe bloggs@example.com", false, true).isValid());

        SchemaPlan idnEmail = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"idn-email\"}").formulate();
        assertTrue(idnEmail.validate("실례@실례.테스트", false, true).isValid());
        assertTrue(idnEmail.validate("\u0085@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a\u0001@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a b@example.com", false, true).isValid());
        // RFC 6531 extends SMTP quoted strings; spaces and @ remain valid when quoted.
        assertTrue(idnEmail.validate("\"a b\"@example.com", false, true).isValid());
        assertTrue(idnEmail.validate("\"a@b\"@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("\"a\\©\"@example.com", false, true).isValid());
        assertFalse(idnEmail.validate(".a@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a..b@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("δοκ,ιμή@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("δοκιμή(σχόλιο)@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a.@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a\ud800@example.com", false, true).isValid());
        assertFalse(idnEmail.validate("a\udc00@example.com", false, true).isValid());
        assertTrue(idnEmail.validate("a😀.用户+tag@example.com", false, true).isValid());
        assertTrue(idnEmail.validate("\"δοκ,ιμή(σχόλιο)\"@example.com", false, true).isValid());
        assertFalse(email.validate("a😀@example.com", false, true).isValid());
        for (char special : new char[]{',', '(', ')', ':', ';', '<', '>', '[', ']', '\\'}) {
            String address = "a" + special + "b@example.com";
            assertFalse(idnEmail.validate(address, false, true).isValid(), address);
            assertFalse(email.validate(address, false, true).isValid(), address);
        }

        SchemaPlan relativeJsonPointer = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"relative-json-pointer\"}").formulate();
        assertTrue(relativeJsonPointer.validate("2147483648/a", false, true).isValid());
        assertTrue(relativeJsonPointer.validate("999999999999999999999999999999999999999999999999/a", false, true).isValid());
        assertFalse(relativeJsonPointer.validate("١/foo", false, true).isValid());
        assertFalse(relativeJsonPointer.validate("01/a", false, true).isValid());

        SchemaPlan uriTemplate = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"uri-template\"}").formulate();
        assertTrue(uriTemplate.validate("a%41b{+a.b,%41:9999}{var*}", false, true).isValid());
        assertFalse(uriTemplate.validate("a|b", false, true).isValid());
        assertTrue(uriTemplate.validate("a'b", false, true).isValid());
        assertTrue(uriTemplate.validate("a~b", false, true).isValid());
        assertTrue(uriTemplate.validate("{=a,b}", false, true).isValid());
        assertFalse(uriTemplate.validate("{,}", false, true).isValid());
        assertTrue(uriTemplate.validate("a😀b", false, true).isValid());
        assertFalse(uriTemplate.validate("a%4", false, true).isValid());
        assertFalse(uriTemplate.validate("a\u0085b", false, true).isValid());
        assertFalse(uriTemplate.validate("a\ud800b", false, true).isValid());
        assertFalse(uriTemplate.validate("a b", false, true).isValid());
        assertFalse(uriTemplate.validate("{a,,b}", false, true).isValid());
        assertFalse(uriTemplate.validate("{a..b}", false, true).isValid());
        assertFalse(uriTemplate.validate("{a:01}", false, true).isValid());
        assertFalse(uriTemplate.validate("{a:10000}", false, true).isValid());
        assertFalse(uriTemplate.validate("{a* :1}", false, true).isValid());
        assertFalse(uriTemplate.validate("{,+a}", false, true).isValid());
        assertFalse(uriTemplate.validate("foo}bar", false, true).isValid());

        SchemaPlan iri = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"iri\"}").formulate();
        assertTrue(iri.validate("http://[2001:0db8:85a3:0000:0000:8a2e:0370:7334]", false, true).isValid());
        assertFalse(iri.validate("http://2001:0db8:85a3:0000:0000:8a2e:0370:7334", false, true).isValid());

        SchemaPlan iriReference = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"iri-reference\"}").formulate();
        assertTrue(iriReference.validate("//[2001:0db8:85a3:0000:0000:8a2e:0370:7334]/path", false, true).isValid());
        assertFalse(iriReference.validate("//2001:0db8:85a3:0000:0000:8a2e:0370:7334/path", false, true).isValid());

        SchemaPlan regex = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"regex\"}").formulate();
        assertFalse(regex.validate("\\a", false, true).isValid());

        SchemaPlan hostname = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"hostname\"}").formulate();
        assertFalse(hostname.validate("xn--X", false, true).isValid());
        assertFalse(hostname.validate("xn--al-0ea", false, true).isValid());
        assertFalse(hostname.validate("xn--S-jib3p", false, true).isValid());
        assertFalse(hostname.validate("xn--A-2hc5h", false, true).isValid());
        assertFalse(hostname.validate("xn--ngb6iyr", false, true).isValid());
        assertFalse(hostname.validate("xn--11b2er09f", false, true).isValid());
        assertFalse(hostname.validate("XN--aa---o47jg78q", false, true).isValid());
        assertTrue(hostname.validate("xn--11b2ezcw70k", false, true).isValid());

        SchemaPlan idnHostname = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"idn-hostname\"}").formulate();
        assertTrue(idnHostname.validate("a\u3002b", false, true).isValid());
        assertFalse(idnHostname.validate("\u3002", false, true).isValid());
        assertFalse(idnHostname.validate("example\u3002", false, true).isValid());
        assertFalse(idnHostname.validate("\u0903hello", false, true).isValid());
        assertFalse(idnHostname.validate("a\u00b7l", false, true).isValid());
        assertFalse(idnHostname.validate("\u03b1\u0375", false, true).isValid());
        assertFalse(idnHostname.validate("\u05f3\u05d1", false, true).isValid());
        assertFalse(idnHostname.validate("def\u30fbabc", false, true).isValid());
        assertFalse(idnHostname.validate("\u0628\u0660\u06f0", false, true).isValid());
        assertFalse(idnHostname.validate("\u0915\u200d\u0937", false, true).isValid());
        assertTrue(idnHostname.validate("\u0628\u064a\u200c\u0628\u064a", false, true).isValid());
        if (FormatUtil.isIcu4jAvailable()) {
            assertFalse(idnHostname.validate("0a.\u05d0", false, true).isValid());
            assertFalse(idnHostname.validate("a\u05d0", false, true).isValid());
            assertFalse(idnHostname.validate("\u05d00\u0660", false, true).isValid());
            assertFalse(idnHostname.validate("xn--7a", false, true).isValid());
            assertFalse(idnHostname.validate("xn--0ca24w", false, true).isValid());
            assertFalse(idnHostname.validate("xn---9uc", false, true).isValid());
        }
    }

    @Test
    public void testIcu4jAvailableOnSchemaTestRuntime() {
        assertTrue(FormatUtil.isIcu4jAvailable());
    }

    @Test
    public void testStrictFormatContractsForInternetIdentifiers() {
        SchemaPlan email = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"email\"}").formulate();
        assertTrue(email.validate("user+tag@example.com", false, true).isValid());
        assertFalse(email.validate("user@example..com", false, true).isValid());

        SchemaPlan dateTime = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"date-time\"}").formulate();
        assertTrue(dateTime.validate("2024-02-29T12:30:00Z", false, true).isValid());
        assertFalse(dateTime.validate("2023-02-29T12:30:00Z", false, true).isValid());

        SchemaPlan uri = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"uri\"}").formulate();
        assertTrue(uri.validate("https://example.com/a%20path?query=value#fragment", false, true).isValid());
        assertFalse(uri.validate("https://example.com/a space", false, true).isValid());

        SchemaPlan iri = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"iri\"}").formulate();
        assertTrue(iri.validate("https://例え.テスト/検索", false, true).isValid());
        assertFalse(iri.validate("https://例え.テスト/has space", false, true).isValid());

        SchemaPlan idnHostname = JsonSchema.fromJson("{\"type\":\"string\",\"format\":\"idn-hostname\"}").formulate();
        assertTrue(idnHostname.validate("例え.テスト", false, true).isValid());
        assertFalse(idnHostname.validate("例え..テスト", false, true).isValid());
    }

    @Test
    public void testNullSubschemaRejected() {
        JsonSchema schema = JsonSchema.fromJson("{\"items\":null}");
        assertThrows(SchemaException.class, () -> schema.formulate());
    }

    @Test
    public void testContainsUnevaluatedItems() {
        String json =
                "{\n" +
                "  \"type\": \"array\",\n" +
                "  \"contains\": { \"type\": \"number\" },\n" +
                "  \"unevaluatedItems\": false\n" +
                "}";
        JsonSchema schema = JsonSchema.fromJson(json);
        SchemaPlan plan = schema.formulate();

        plan.requireValid(JsonArray.fromJson("[1]"));
        assertTrue(plan.isValid(JsonArray.fromJson("[1]")));
        assertFalse(plan.isValid(JsonArray.fromJson("[1,\"x\"]")));
    }



    @Test
    public void testUniqueItemsSemanticEquality() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"type\":\"array\",\"uniqueItems\":true}"
        ).formulate();

        // Numeric equality must ignore Java boxed types.
        assertFalse(plan.isValid(Arrays.asList(1, 1.0)));
        assertFalse(plan.isValid(Arrays.asList(1L, new java.math.BigDecimal("1.00"))));

        // Null values.
        assertFalse(plan.isValid(Arrays.asList(null, null)));

        // Object property order is irrelevant.
        Map<String, Object> a = new java.util.LinkedHashMap<>();
        a.put("x", 1);
        a.put("y", 2);

        Map<String, Object> b = new java.util.LinkedHashMap<>();
        b.put("y", 2.0);
        b.put("x", 1L);

        assertFalse(plan.isValid(Arrays.asList(a, b)));

        // Nested arrays compare recursively.
        assertFalse(plan.isValid(Arrays.asList(
                Arrays.asList(1, 2),
                Arrays.asList(1.0, 2L)
        )));

        assertTrue(plan.isValid(Arrays.asList(1, 2, 3)));
    }

    @Test
    public void testUniqueItemsLargeArrayAndHashCollisions() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"type\":\"array\",\"uniqueItems\":true}"
        ).formulate();

        List<Object> values = new java.util.ArrayList<>();
        for (int i = 0; i < 64; i++) {
            values.add(i);
        }

        assertTrue(plan.isValid(values));

        // Same JSON number, different Java type.
        values.add(1.0);
        assertFalse(plan.isValid(values));

        // Aa and BB have the same Java String hash.
        List<Object> collisions = new java.util.ArrayList<>();
        for (int i = 0; i < 32; i++) {
            collisions.add("item-" + i);
        }
        collisions.add("Aa");
        collisions.add("BB");

        assertTrue(plan.isValid(collisions));

        collisions.add("Aa");
        assertFalse(plan.isValid(collisions));
    }














    @NodeValue
    public static class StringValue {
        private int encodes;

        @ValueToRaw
        public String encode() {
            encodes++;
            return "value";
        }

        @RawToValue
        public static StringValue decode(String raw) {
            return new StringValue();
        }
    }

    @NodeValue
    public static class MapValue {
        private int encodes;

        @ValueToRaw
        public Map<String, Object> encode() {
            encodes++;
            return Collections.emptyMap();
        }

        @RawToValue
        public static MapValue decode(Map<String, Object> raw) {
            return new MapValue();
        }
    }

    @NodeValue
    public static class ListValue {
        private int encodes;

        @ValueToRaw
        public List<Object> encode() {
            encodes++;
            return Collections.emptyList();
        }

        @RawToValue
        public static ListValue decode(List<Object> raw) {
            return new ListValue();
        }
    }

    public static class PlainPojo {
        public String value = "value";
    }

}
