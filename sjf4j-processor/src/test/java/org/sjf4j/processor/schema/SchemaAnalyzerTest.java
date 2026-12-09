package org.sjf4j.processor.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.schema.JsonSchema;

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
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema);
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
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema);
        assertEquals(java.util.Set.of(URI.create("https://example.test/a.json?y"),
                URI.create("https://example.test/a.json?z")), analyzed.referencedDocuments);
    }

    @Test
    void recognizesExplicitOlderDraftAtAnySchemaPosition() {
        JsonSchema old = JsonSchema.fromJson(
                "{\"$defs\":{\"child\":{\"$schema\":\"https://json-schema.org/draft/2019-09/schema\"}}}");
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL, old).customDialect);
    }

    @Test
    void draft07RefSkipsSiblingAssertionsButTraversesAddressableDefinitions() {
        JsonSchema schema = JsonSchema.fromJson(
                "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                + "\"definitions\":{\"target\":{\"$ref\":\"https://used.test/value\"}},"
                + "\"$ref\":\"#/definitions/target\","
                + "\"properties\":{\"ignored\":{\"$ref\":\"https://ignored.test/value\"}}}");
        SchemaAnalyzer.Analysis analyzed = SchemaAnalyzer.analyze(RETRIEVAL, schema);
        assertTrue(analyzed.referencedDocuments.contains(RETRIEVAL));
        assertTrue(analyzed.referencedDocuments.contains(URI.create("https://used.test/value")));
        assertFalse(analyzed.referencedDocuments.contains(URI.create("https://ignored.test/value")));
        assertFalse(analyzed.customDialect);
    }

    @Test
    void unknownDialectRequiresFallbackButAbsentDialectDefaultsTo202012() {
        assertTrue(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("{\"$defs\":{\"child\":{\"$schema\":\"https://example.test/custom\"}}}"))
                .customDialect);
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("{\"type\":\"string\"}")).customDialect);
        assertFalse(SchemaAnalyzer.analyze(RETRIEVAL,
                JsonSchema.fromJson("false")).customDialect);
    }
}
