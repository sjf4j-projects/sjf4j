package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class SchemaPresenceTest {
    public static class Pojo {
        public String x;
    }

    public static class Jojo extends JsonObject {
        public String x;
    }

    @Test
    void declaredNullIsPresentAndValidatedAsJsonNull() {
        SchemaPlan string = JsonSchema.fromJson(
                "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}}").formulate();
        SchemaPlan nullable = JsonSchema.fromJson(
                "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":[\"string\",\"null\"]}},\"required\":[\"x\"],\"minProperties\":1}").formulate();

        Pojo pojo = new Pojo();
        assertFalse(string.isValid(pojo));
        assertTrue(nullable.isValid(pojo));

        Jojo jojo = new Jojo();
        assertFalse(string.isValid(jojo));
        assertTrue(nullable.isValid(jojo));

        assertFalse(string.isValid(Collections.singletonMap("x", null)));
        assertTrue(nullable.isValid(Collections.singletonMap("x", null)));
    }

    @Test
    void declaredNullCountsAsAProperty() {
        SchemaPlan empty = JsonSchema.fromJson(
                "{\"type\":\"object\",\"maxProperties\":0}").formulate();
        SchemaPlan nonEmpty = JsonSchema.fromJson(
                "{\"type\":\"object\",\"minProperties\":1}").formulate();

        assertFalse(empty.isValid(new Pojo()));
        assertTrue(nonEmpty.isValid(new Pojo()));
        assertFalse(empty.isValid(new Jojo()));
        assertTrue(nonEmpty.isValid(new Jojo()));
    }

    @Test
    void requiredChecksPresenceNotNonNullValue() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"required\":[\"x\"]}").formulate();
        assertTrue(plan.isValid(new Pojo()));
        assertTrue(plan.isValid(new Jojo()));
        assertFalse(plan.isValid(Collections.emptyMap()));
    }
}
