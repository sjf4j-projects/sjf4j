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
    void nullDeclaredMembersAreValidatedAsJsonNull() {
        SchemaPlan string = JsonSchema.fromJson(
                "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}}").formulate();
        SchemaPlan nullable = JsonSchema.fromJson(
                "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":[\"string\",\"null\"]}}}").formulate();

        assertFalse(string.isValid(new Pojo()));
        assertTrue(nullable.isValid(new Pojo()));
        assertFalse(string.isValid(new Jojo()));
        assertTrue(nullable.isValid(new Jojo()));
        assertFalse(string.isValid(Collections.singletonMap("x", null)));
        assertTrue(nullable.isValid(Collections.singletonMap("x", null)));
    }

    @Test
    void objectPresenceKeepsTheOriginalPojoAndJojoBoundaries() {
        SchemaPlan empty = JsonSchema.fromJson(
                "{\"type\":\"object\",\"maxProperties\":0}").formulate();
        SchemaPlan nonEmpty = JsonSchema.fromJson(
                "{\"type\":\"object\",\"minProperties\":1}").formulate();

        assertFalse(empty.isValid(new Pojo()));
        assertTrue(nonEmpty.isValid(new Pojo()));

        // A JOJO's object view combines gettable declared fields and dynamic members.
        assertFalse(empty.isValid(new Jojo()));
        assertTrue(nonEmpty.isValid(new Jojo()));
    }

    @Test
    void requiredUsesTheOriginalRepresentationPresence() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"required\":[\"x\"]}").formulate();
        assertTrue(plan.isValid(new Pojo()));
        assertTrue(plan.isValid(new Jojo()));
        assertFalse(plan.isValid(Collections.emptyMap()));
        assertTrue(plan.isValid(Collections.singletonMap("x", null)));
    }
}
