package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UnindexedFragmentTest {

    @Test
    void explicitPointersIntoUnknownKeywordsAndExamples() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"properties\":{\"bar\":{\"$ref\":\"#/properties/foo/unknown~1keyword\"},"
                        + "\"foo\":{\"unknown/keyword\":{\"$ref\":\"#/examples/0\"}}},"
                        + "\"examples\":[{\"type\":\"integer\"}]}").formulate();
        assertTrue(plan.isValid(Map.of("bar", 1)));
        assertFalse(plan.isValid(Map.of("bar", "1")));
        assertNull(plan.findFragment("/properties/foo/unknown~1keyword"));
    }

    @Test
    void booleanTargetsAndUriEscaping() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"$ref\":\"#/unknown%20~0keyword\",\"unknown ~keyword\":false}").formulate();
        assertFalse(plan.isValid(1));
        assertTrue(JsonSchema.fromJson("{\"$ref\":\"#/examples/0\",\"examples\":[true]}")
                .formulate().isValid(null));
    }

    @Test
    void recursiveUnindexedTargetsAreBoundBeforeValidation() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"$ref\":\"#/unknown\",\"unknown\":{\"type\":\"object\","
                        + "\"properties\":{\"child\":{\"$ref\":\"#/unknown\"}}}}").formulate();
        assertTrue(plan.isValid(Map.of("child", Map.of("child", Map.of()))));
        assertFalse(plan.isValid(Map.of("child", 1)));
    }

    @Test
    void directResolutionNeverMutatesPublishedIndexes() {
        URI uri = URI.create("https://example.test/root");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(uri, JsonSchema.fromJson(
                "{\"unknown\":{\"type\":\"integer\"},\"$defs\":{\"known\":true}}"));
        SchemaPlan root = registry.resolve(uri);
        SchemaPlan known = root.findFragment("/$defs/known");
        URI targetUri = URI.create(uri + "#/unknown");
        SchemaPlan target = registry.resolve(targetUri);
        assertTrue(target.isValid(2));
        assertFalse(target.isValid("2"));
        assertNotSame(target, registry.resolve(targetUri, u -> null));
        assertNull(root.findFragment("/unknown"));
        assertSame(known, registry.resolve(URI.create(uri + "#/$defs/known")));
        assertSame(root, registry.resolve(uri));
        assertTrue(registry.resolvedPlans(target).contains(target));
        assertFalse(registry.resolvedPlans().contains(target));
    }

    @Test
    void nestedResourceSuppliesBaseAndDialect() {
        URI uri = URI.create("https://example.test/root.json");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(uri, JsonSchema.fromJson(
                "{\"$defs\":{\"part\":{\"$id\":\"nested/part.json\","
                        + "\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                        + "\"unknown\":{\"$ref\":\"other.json\",\"type\":\"boolean\"}}}}"));
        registry.index(URI.create("https://example.test/nested/other.json"),
                JsonSchema.fromJson("{\"type\":\"integer\"}"));
        SchemaPlan selected = registry.resolve(URI.create(uri + "#/$defs/part/unknown"));
        assertTrue(selected.isValid(1)); // Draft-07 ignores siblings of $ref.
        assertFalse(selected.isValid(true));
        assertEquals(URI.create("https://example.test/nested/part.json#/unknown"), selected.schemaUri());
    }

    @Test
    void missingAndNonSchemaTargetsStillFail() {
        for (String ref : new String[]{"#/absent", "#/examples/0", "#unknown"}) {
            SchemaException error = assertThrows(SchemaException.class, () -> JsonSchema.fromJson(
                    "{\"$ref\":\"" + ref + "\",\"examples\":[42],\"unknown\":{\"$anchor\":\"unknown\"}}")
                    .formulate());
            assertTrue(error.getMessage().contains("cannot resolve schema fragment"));
        }
    }
}
