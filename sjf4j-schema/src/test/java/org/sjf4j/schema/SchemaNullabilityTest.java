package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchemaNullabilityTest {
    private static SchemaPlan plan(String json) {
        return JsonSchema.fromJson(json).formulate();
    }

    @Test
    void scalarAssertions() {
        assertTrue(SchemaNullability.isNullable(plan("true")));
        assertFalse(SchemaNullability.isNullable(plan("false")));
        assertTrue(SchemaNullability.isNullable(plan("{}")));
        assertFalse(SchemaNullability.isNullable(plan("{\"type\":\"string\"}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"type\":[\"string\",\"null\"]}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"const\":null}")));
        assertFalse(SchemaNullability.isNullable(plan("{\"enum\":[1,2]}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"enum\":[null,2]}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"minLength\":2}")));
    }

    @Test
    void scalarApplicators() {
        assertFalse(SchemaNullability.isNullable(plan("{\"allOf\":[true,false]}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"anyOf\":[true,false]}")));
        assertFalse(SchemaNullability.isNullable(plan("{\"oneOf\":[true,true]}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"oneOf\":[true,false]}")));
        assertFalse(SchemaNullability.isNullable(plan("{\"not\":true}")));
        assertFalse(SchemaNullability.isNullable(plan("{\"if\":true,\"then\":false}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"if\":false,\"then\":false}")));
    }

    @Test
    void propertyAcrossBranches() {
        String string = "{\"properties\":{\"x\":{\"type\":\"string\"}}}";
        String nullable = "{\"properties\":{\"x\":{\"type\":[\"string\",\"null\"]}}}";
        assertFalse(SchemaNullability.isPropertyNullable(plan(string), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan(string), "y"));
        assertFalse(SchemaNullability.isPropertyNullable(plan("{\"allOf\":[" + string + "," + nullable + "]}"), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan("{\"anyOf\":[" + string + "," + nullable + "]}"), "x"));
        assertFalse(SchemaNullability.isPropertyNullable(plan("{\"oneOf\":[" + string + "," + string + "]}"), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan("{\"anyOf\":[" + string + ",{}]}"), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan("{\"not\":" + string + "}"), "x"));
        assertFalse(SchemaNullability.isPropertyNullable(plan("{\"if\":{},\"then\":" + string + ",\"else\":" + string + "}"), "x"));
    }

    @Test
    void requiredOnlyConditionExcludesPresentTriggerFromFalseArm() {
        String then = "{\"properties\":{\"x\":{\"type\":\"string\"},\"y\":{\"type\":\"string\"}}}";
        String base = "{\"if\":{\"type\":\"object\",\"required\":[\"x\"]},\"then\":" + then + ",\"else\":{}}";
        SchemaPlan p = plan(base);
        assertFalse(SchemaNullability.isPropertyNullable(p, "x"));
        assertTrue(SchemaNullability.isPropertyNullable(p, "y"));
        assertTrue(p.isValid(java.util.Collections.emptyMap()));
        assertFalse(p.isValid(java.util.Collections.singletonMap("x", null)));
        assertTrue(p.isValid(java.util.Collections.singletonMap("y", null)));
        assertTrue(SchemaNullability.isPropertyNullable(plan(base.replace("[\"x\"]", "[\"x\",\"y\"]")), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan(base.replace("\"required\":[\"x\"]",
                "\"required\":[\"x\"],\"minProperties\":2")), "x"));
        assertTrue(SchemaNullability.isPropertyNullable(plan(base.replace("\"object\"", "\"array\"")), "x"));
    }

    @Test
    void conditionalTriggerKeepsDescendantProjectionRelevant() {
        // No root-level projection and no projection in the false arm.
        // The true arm still establishes a precise nested value scope.
        String schema = "{\"if\":{\"required\":[\"x\"]},\"then\":{\"properties\":{\"x\":"
                + "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}},\"else\":{}}";
        SchemaNullability.Scope scope = SchemaNullability.Scope.of(plan(schema));
        assertTrue(scope.projection().test("x"));
        assertTrue(scope.member("x").projection().test("id"));
        assertFalse(scope.member("y").projection().test("id"));

        // A condition with two required names does not imply absence of x
        // in the false arm and must retain the conservative projection.
        SchemaNullability.Scope ambiguous = SchemaNullability.Scope.of(
                plan(schema.replace("[\"x\"]", "[\"x\",\"y\"]")));
        assertFalse(ambiguous.projection().test("x"));
        assertFalse(ambiguous.member("x").projection().test("id"));
    }

    @Test
    void referencesAndCycles() {
        assertFalse(SchemaNullability.isNullable(plan("{\"definitions\":{\"s\":{\"type\":\"string\"}},\"$ref\":\"#/definitions/s\"}")));
        assertTrue(SchemaNullability.isNullable(plan("{\"$ref\":\"#\"}")));
        assertFalse(SchemaNullability.isPropertyNullable(plan("{\"definitions\":{\"s\":{\"properties\":{\"x\":false}}},\"$ref\":\"#/definitions/s\"}"), "x"));
    }

    @Test
    void patternAndAdditionalProperties() {
        SchemaPlan p = plan("{\"properties\":{\"x\":true},\"patternProperties\":{\"^x\":false},\"additionalProperties\":false}");
        assertFalse(SchemaNullability.isPropertyNullable(p, "x"));
        assertFalse(SchemaNullability.isPropertyNullable(p, "y"));
    }

    @Test
    void validationRemainsUnchanged() {
        SchemaPlan p = plan("{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}}");
        assertFalse(SchemaNullability.isPropertyNullable(p, "x"));
        assertFalse(p.isValid(java.util.Collections.singletonMap("x", null)));
        assertTrue(p.isValid(java.util.Collections.emptyMap()));
    }
}
