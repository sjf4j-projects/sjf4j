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
                        + "\"foo\":{\"unknown/keyword\":{\"$ref\":\"#/$defs/int\"}}},"
                        + "\"$defs\":{\"int\":{\"type\":\"integer\"}}}").formulate();
        assertTrue(plan.isValid(Map.of("bar", 1)));
        assertFalse(plan.isValid(Map.of("bar", "1")));
        assertNull(plan.findFragment("/properties/foo/unknown~1keyword"));

        SchemaPlan example = JsonSchema.fromJson(
                "{\"$ref\":\"#/examples/0\",\"examples\":[{\"type\":\"integer\"}]}").formulate();
        assertTrue(example.isValid(1));
        assertFalse(example.isValid("1"));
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
    void recursivePointersReusePendingPlansButNewAnchorsAreUnsupported() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"$ref\":\"#/unknown\",\"unknown\":{\"type\":\"object\","
                        + "\"properties\":{\"child\":{\"$ref\":\"#/unknown\"}}}}").formulate();
        assertTrue(plan.isValid(Map.of("child", Map.of("child", Map.of()))));
        assertFalse(plan.isValid(Map.of("child", 1)));

        SchemaPlan chained = JsonSchema.fromJson(
                "{\"$ref\":\"#/unknown\",\"unknown\":{\"$ref\":\"#/other\"},"
                        + "\"other\":{\"type\":\"integer\"}}").formulate();
        assertTrue(chained.isValid(1));
        assertFalse(chained.isValid("1"));

        JsonSchema anchor = JsonSchema.fromJson(
                "{\"$ref\":\"#/unknown\",\"unknown\":{\"$anchor\":\"node\",\"$ref\":\"#node\"}}");
        assertThrows(SchemaException.class, anchor::formulate);
    }

    @Test
    void siblingMissesAreIndependentOfReferenceOrder() {
        for (String first : new String[]{"#/unknown", "#/unknown/child"}) {
            String second = first.equals("#/unknown") ? "#/unknown/child" : "#/unknown";
            SchemaPlan plan = JsonSchema.fromJson(
                    "{\"allOf\":[{\"$ref\":\"" + first + "\"},{\"$ref\":\"" + second + "\"}],"
                            + "\"$defs\":{\"int\":{\"type\":\"integer\"}},"
                            + "\"unknown\":{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                            + "\"child\":{\"$ref\":\"#/$defs/int\",\"type\":\"boolean\"}}}").formulate();
            // The unindexed parent is not a recognized schema ancestor,
            // regardless of whether a sibling ref has already selected it.
            assertFalse(plan.isValid(1));
            assertFalse(plan.isValid(true));
        }
        SchemaPlan repeated = JsonSchema.fromJson(
                "{\"allOf\":[{\"$ref\":\"#/unknown\"},{\"$ref\":\"#/unknown\"}],"
                        + "\"unknown\":{\"type\":\"integer\"}}").formulate();
        assertTrue(repeated.isValid(1));
        assertFalse(repeated.isValid("1"));
    }

    @Test
    void cachedPointerResolutionNeverMutatesPublishedFragmentIndexes() {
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
        assertSame(target, registry.resolve(targetUri, u -> null));
        assertSame(target, registry.findBuiltPlan(targetUri));
        assertNull(root.findFragment("/unknown"));
        assertSame(known, registry.resolve(URI.create(uri + "#/$defs/known")));
        assertSame(root, registry.resolve(uri));
        assertTrue(registry.resolvedPlans().contains(target));
    }

    @Test
    void fallbackStaysWithinTheAddressedResource() {
        URI uri = URI.create("https://example.test/root.json");
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(uri, JsonSchema.fromJson(
                "{\"$defs\":{\"part\":{\"$id\":\"nested/part.json\","
                        + "\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                        + "\"unknown\":{\"$ref\":\"other.json\",\"type\":\"boolean\"}}}}"));
        registry.index(URI.create("https://example.test/nested/other.json"),
                JsonSchema.fromJson("{\"type\":\"integer\"}"));
        registry.resolve(uri); // Publish the recognized embedded resource first.
        assertThrows(SchemaException.class,
                () -> registry.resolve(URI.create(uri + "#/$defs/part/unknown")));
        SchemaPlan selected = registry.resolve(URI.create("https://example.test/nested/part.json#/unknown"));
        assertTrue(selected.isValid(1)); // Draft-07 ignores siblings of $ref.
        assertFalse(selected.isValid(true));
        assertEquals(URI.create("https://example.test/nested/part.json#/unknown"), selected.schemaUri());
    }

    @Test
    void inheritsDialectFromRecognizedAncestorInSameResource() {
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"$ref\":\"#/$defs/part/unknown\",\"$defs\":{"
                        + "\"int\":{\"type\":\"integer\"},\"part\":{"
                        + "\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                        + "\"unknown\":{\"$ref\":\"#/$defs/int\",\"type\":\"boolean\"}}}}").formulate();
        assertTrue(plan.isValid(1));
        assertFalse(plan.isValid(true));
    }

    @Test
    void fallbackCannotIntroduceNewResources() {
        for (String target : new String[]{
                "{\"$id\":\"child.json\",\"type\":\"integer\"}",
                "{\"properties\":{\"child\":{\"$id\":\"child.json\",\"type\":\"integer\"}}}"}) {
            SchemaRegistry registry = new SchemaRegistry();
            URI rootUri = URI.create("https://example.test/root.json");
            registry.index(rootUri, JsonSchema.fromJson("{\"unknown\":" + target + "}"));
            SchemaPlan root = registry.resolve(rootUri);
            assertThrows(SchemaException.class,
                    () -> registry.resolve(URI.create(rootUri + "#/unknown")));
            assertNull(registry.resolve(URI.create("https://example.test/child.json")));
            assertNull(root.findFragment("/unknown"));
            assertSame(root, registry.resolve(rootUri));
        }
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
