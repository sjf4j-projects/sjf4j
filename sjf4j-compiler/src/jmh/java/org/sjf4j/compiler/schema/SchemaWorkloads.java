package org.sjf4j.compiler.schema;

/** Identical schema and instance texts for all benchmark implementations. */
final class SchemaWorkloads {
    static final String SIMPLE = "{\"type\":\"object\",\"required\":[\"name\",\"age\"],"
            + "\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2},"
            + "\"age\":{\"type\":\"integer\",\"minimum\":18}},\"additionalProperties\":false}";

    static final String NESTED = "{\"type\":\"object\",\"required\":[\"id\",\"items\"],"
            + "\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":1},"
            + "\"items\":{\"type\":\"array\",\"minItems\":1,\"items\":{\"$ref\":\"#/$defs/item\"}}},"
            + "\"additionalProperties\":false,\"$defs\":{\"item\":{\"type\":\"object\","
            + "\"required\":[\"sku\",\"quantity\",\"price\"],\"properties\":{"
            + "\"sku\":{\"type\":\"string\",\"minLength\":2},"
            + "\"quantity\":{\"type\":\"integer\",\"minimum\":1},"
            + "\"price\":{\"type\":\"integer\",\"minimum\":0}},\"additionalProperties\":false}}}";

    private SchemaWorkloads() {}

    static String schema(String shape) {
        switch (shape) {
            case "simple": return SIMPLE;
            case "nested": return NESTED;
            default: throw new IllegalArgumentException(shape);
        }
    }

    static String instance(String shape, boolean valid) {
        if ("simple".equals(shape)) return "{\"name\":\"Alice\",\"age\":" + (valid ? 21 : 17) + "}";
        if ("nested".equals(shape)) {
            return "{\"id\":\"order-1\",\"items\":["
                    + "{\"sku\":\"A1\",\"quantity\":2,\"price\":10},"
                    + "{\"sku\":\"B2\",\"quantity\":1,\"price\":20},"
                    + "{\"sku\":\"C3\",\"quantity\":" + (valid ? 3 : 0) + ",\"price\":30}]}";
        }
        throw new IllegalArgumentException(shape);
    }
}
