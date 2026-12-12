package org.sjf4j.processor.schema;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SchemaDiagnosticMetadataTest {

    @Test
    void keywordDiagnosticSeparatesResourceUriAndNestedPointer() {
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.diagnostic(
                "classpath:/schemas/model.json#/$defs/person/properties/a~1b",
                "minimum");

        assertNotNull(diagnostic);
        assertEquals("minimum", diagnostic.keyword);
        assertEquals("classpath:/schemas/model.json", diagnostic.resourceUri);
        assertEquals("/$defs/person/properties/a~1b/minimum", diagnostic.keywordPointer);

        SchemaCheck.TypeCheck check = new SchemaCheck.TypeCheck(
                Collections.singletonList("integer"), diagnostic);
        assertSame(diagnostic, check.diagnostic);
    }

    @Test
    void keywordDiagnosticDecodesUriFragmentBeforeBuildingPointer() {
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.diagnostic(
                "classpath:/schema%20draft.json#/$defs/name%20with%20space",
                "minLength");

        assertEquals("classpath:/schema%20draft.json", diagnostic.resourceUri);
        assertEquals("/$defs/name with space/minLength", diagnostic.keywordPointer);
    }

    @Test
    void booleanFalseDiagnosticPointsAtSchemaLocationWithoutInventingKeywordToken() {
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.schemaDiagnostic(
                "classpath:/schemas/model.json#/properties/child",
                "false");

        assertEquals("false", diagnostic.keyword);
        assertEquals("classpath:/schemas/model.json", diagnostic.resourceUri);
        assertEquals("/properties/child", diagnostic.keywordPointer);
    }

    @Test
    void rawPointerTokensWithSpacesAndPlusRemainValid() {
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.diagnostic(
                "classpath:/schemas/model.json#/properties/name with+plus",
                "minLength");

        assertEquals("classpath:/schemas/model.json", diagnostic.resourceUri);
        assertEquals("/properties/name with+plus/minLength", diagnostic.keywordPointer);
    }

    @Test
    void nestedIdDiagnosticUsesThePlannedLocation() {
        org.sjf4j.schema.SchemaRegistry registry = new org.sjf4j.schema.SchemaRegistry();
        java.net.URI root = java.net.URI.create("classpath:/schemas/root.json");
        registry.index(root, org.sjf4j.schema.JsonSchema.fromJson(
                "{\"properties\":{\"child\":{\"$id\":\"child.json\",\"minimum\":1}}}"));
        org.sjf4j.schema.SchemaPlan plan = registry.resolve(java.net.URI.create(root + "#/properties/child"));
        SchemaCheck.Diagnostic diagnostic = SchemaCompiler.diagnostic(plan.schemaUri().toString(), "minimum");
        assertEquals("classpath:/schemas/child.json", diagnostic.resourceUri);
        assertEquals("/minimum", diagnostic.keywordPointer);
    }

    @Test
    void unchangedIdKeepsThePlannedNestedPointer() {
        org.sjf4j.schema.SchemaRegistry registry = new org.sjf4j.schema.SchemaRegistry();
        java.net.URI root = java.net.URI.create("classpath:/schemas/root.json");
        registry.index(root, org.sjf4j.schema.JsonSchema.fromJson(
                "{\"properties\":{\"child\":{\"$id\":\"root.json\"}}}"));
        assertEquals(root + "#/properties/child",
                registry.resolve(java.net.URI.create(root + "#/properties/child")).schemaUri().toString());
    }

    @Test
    void unsupportedAnchorLocationDoesNotProduceAnInvalidJsonPointer() {
        assertNull(SchemaCompiler.diagnostic("classpath:/schemas/model.json#person", "type"));
    }
}
