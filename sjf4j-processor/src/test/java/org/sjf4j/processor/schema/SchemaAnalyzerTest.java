package org.sjf4j.processor.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class SchemaAnalyzerTest {
    private static final URI RETRIEVAL = URI.create("classpath:/schemas/root.json");

    @Test
    void traversesOnlySchemaPositionsAndResolvesNestedIds() {
        JsonSchema schema = JsonSchema.fromJson(
                "{\"$id\":\"https://example.test/root\","
                + "\"$defs\":{\"nested\":{\"$id\":\"nested/part\","
                + "\"$ref\":\"../other#word\","
                + "\"properties\":{\"x\":{\"$ref\":\"#/$defs/child\"}}}},"
                + "\"const\":{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                + "\"$ref\":\"https://ignored.test/\"}}");
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema, SchemaDialect.DRAFT_2020_12);
        assertTrue(analyzed.referencedDocuments.contains(URI.create("https://example.test/other")));
        assertTrue(analyzed.referencedDocuments.contains(URI.create("https://example.test/nested/part")));
        assertEquals(2, analyzed.referencedDocuments.size());
        assertFalse(analyzed.customDialect);
    }

    @Test
    void resolvesQueryOnlyReferencesAndIdsAgainstOriginalPath() {
        JsonSchema schema = JsonSchema.fromJson(
                "{\"$id\":\"https://example.test/a.json?x\","
                        + "\"$defs\":{\"child\":{\"$id\":\"?y\",\"$ref\":\"?z#anchor\"}},"
                        + "\"allOf\":[{\"$ref\":\"?y\"}]}");
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema, SchemaDialect.DRAFT_2020_12);
        assertEquals(java.util.Set.of(URI.create("https://example.test/a.json?y"),
                URI.create("https://example.test/a.json?z")), analyzed.referencedDocuments);
    }

    @Test
    void recognizesExplicitOlderDraftAtAnySchemaPosition() {
        JsonSchema old = JsonSchema.fromJson(
                "{\"$defs\":{\"child\":{\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"}}}");
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL, old, SchemaDialect.DRAFT_2020_12).customDialect);
    }

    @Test
    void draft07RefSkipsSiblingAssertionsButTraversesAddressableDefinitions() {
        JsonSchema schema = JsonSchema.fromJson(
                "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                + "\"definitions\":{\"target\":{\"$ref\":\"https://used.test/value\"}},"
                + "\"$ref\":\"#/definitions/target\","
                + "\"properties\":{\"ignored\":{\"$ref\":\"https://ignored.test/value\"}}}");
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema, SchemaDialect.DRAFT_2020_12);
        assertTrue(analyzed.referencedDocuments.contains(RETRIEVAL));
        assertTrue(analyzed.referencedDocuments.contains(URI.create("https://used.test/value")));
        assertFalse(analyzed.referencedDocuments.contains(URI.create("https://ignored.test/value")));
        assertFalse(analyzed.customDialect);
    }

    @Test
    void configuredDraftControlsReferenceDiscoveryAndExplicitSchemaOverridesIt() {
        JsonSchema schema = JsonSchema.fromJson(
                "{\"$ref\":\"#/definitions/target\",\"definitions\":{\"target\":true},"
                + "\"properties\":{\"ignored\":{\"$ref\":\"https://ignored.test/value\"}}}");
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL, schema, SchemaDialect.DRAFT_07)
                .referencedDocuments.contains(URI.create("https://ignored.test/value")));
        assertTrue(SchemaAnalyzer.analyze(RETRIEVAL, schema, SchemaDialect.DRAFT_2020_12)
                .referencedDocuments.contains(URI.create("https://ignored.test/value")));
        JsonSchema explicit = JsonSchema.fromJson(
                "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"prefixItems\":[{\"$ref\":\"https://used.test/value\"}]}");
        assertTrue(SchemaAnalyzer.analyze(RETRIEVAL, explicit, SchemaDialect.DRAFT_07)
                .referencedDocuments.contains(URI.create("https://used.test/value")));
    }

    @Test
    void unknownDialectRequiresFallbackButAbsentDialectDefaultsTo202012() {
        assertTrue(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("{\"$defs\":{\"child\":{\"$schema\":\"https://example.test/custom\"}}}"), SchemaDialect.DRAFT_2020_12)
                .customDialect);
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("{\"type\":\"string\"}"), SchemaDialect.DRAFT_2020_12).customDialect);
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("false"), SchemaDialect.DRAFT_2020_12).customDialect);
    }
}
