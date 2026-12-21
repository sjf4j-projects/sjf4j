package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Resource discovery is part of planning, not a second schema traversal. */
class SchemaPlanningResourceLoaderTest {
    private static final URI ROOT = URI.create("classpath:/schemas/root.json");

    @Test
    void resolvesNestedIdsAndOnlyLoadsActualSchemaReferences() {
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$id\":\"classpath:/canonical/root.json\","
                + "\"$defs\":{\"nested\":{\"$id\":\"nested/part.json\","
                + "\"$ref\":\"../other.json#/$defs/value\"}},"
                + "\"$ref\":\"nested/part.json\","
                + "\"const\":{\"$ref\":\"classpath:/ignored.json\"},"
                + "\"default\":{\"$schema\":\"classpath:/ignored-meta.json\"}}"));
        List<URI> loads = new ArrayList<>();
        SchemaPlan plan = registry.resolve(ROOT, uri -> {
            loads.add(uri);
            assertEquals(URI.create("classpath:/canonical/other.json"), uri);
            return JsonSchema.fromJson("{\"$defs\":{\"value\":{\"type\":\"object\"}}}");
        });
        assertEquals(List.of(URI.create("classpath:/canonical/other.json")), loads);
        assertTrue(plan.isValid(Map.of("$ref", "classpath:/ignored.json")));
        assertFalse(plan.isValid(Map.of()));
        assertTrue(registry.resolvedPlans().stream().anyMatch(p ->
                URI.create("classpath:/canonical/nested/part.json").equals(p.schemaUri())));
    }

    @Test
    void resolvesQueryOnlyReferencesUsingSharedUriRules() {
        SchemaRegistry registry = new SchemaRegistry();
        URI root = URI.create("https://example.test/a.json?x");
        registry.index(root, JsonSchema.fromJson(
                "{\"$defs\":{\"child\":{\"$id\":\"?y\",\"$ref\":\"?z#value\"}},"
                + "\"allOf\":[{\"$ref\":\"?y\"}]}"));
        List<URI> loads = new ArrayList<>();
        SchemaPlan plan = registry.resolve(root, uri -> {
            loads.add(uri);
            return JsonSchema.fromJson("{\"$anchor\":\"value\",\"type\":\"integer\"}");
        });
        assertEquals(List.of(URI.create("https://example.test/a.json?z")), loads);
        assertTrue(plan.isValid(1));
        assertFalse(plan.isValid("1"));
    }

    @Test
    void draft07RefDoesNotLoadIgnoredSiblings() {
        SchemaRegistry registry = new SchemaRegistry(SchemaDialect.DRAFT_07);
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"definitions\":{\"target\":{\"$ref\":\"used.json\"}},"
                + "\"$ref\":\"#/definitions/target\","
                + "\"properties\":{\"ignored\":{\"$ref\":\"ignored.json\"}}}"));
        List<URI> loads = new ArrayList<>();
        SchemaPlan plan = registry.resolve(ROOT, uri -> {
            loads.add(uri);
            return JsonSchema.fromJson("true");
        });
        assertEquals(List.of(URI.create("classpath:/schemas/used.json")), loads);
        assertTrue(plan.isValid(null));
    }

    @Test
    void explicitDialectOverridesConfiguredDraft() {
        SchemaRegistry registry = new SchemaRegistry(SchemaDialect.DRAFT_07);
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"prefixItems\":[{\"$ref\":\"item.json\"}]}"));
        List<URI> loads = new ArrayList<>();
        SchemaPlan plan = registry.resolve(ROOT, uri -> {
            if ("https".equals(uri.getScheme())) return null;
            loads.add(uri);
            return JsonSchema.fromJson("{\"type\":\"integer\"}");
        });
        assertEquals(List.of(URI.create("classpath:/schemas/item.json")), loads);
        assertEquals(SchemaDialect.DRAFT_2020_12, plan.dialect());
        assertFalse(plan.isValid(List.of("x")));
    }

    @Test
    void loadsCustomMetaSchemaBeforeVocabularySelection() {
        SchemaRegistry registry = new SchemaRegistry();
        URI meta = URI.create("classpath:/schemas/meta.json");
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$schema\":\"" + meta + "\",\"type\":\"number\",\"properties\":{\"x\":false}}"));
        List<URI> loads = new ArrayList<>();
        SchemaLoader loader = uri -> {
            loads.add(uri);
            return JsonSchema.fromJson("{\"$vocabulary\":{"
                    + "\"https://json-schema.org/draft/2020-12/vocab/core\":true,"
                    + "\"https://json-schema.org/draft/2020-12/vocab/applicator\":true}}");
        };
        SchemaPlan plan = registry.resolve(ROOT, loader);
        assertEquals(List.of(meta), loads);
        assertTrue(plan.hasVocabulary(VocabularyRegistry.DRAFT_2020_12_VOCAB_APPLICATOR));
        assertFalse(plan.hasVocabulary(VocabularyRegistry.DRAFT_2020_12_VOCAB_VALIDATION));
        assertTrue(plan.isValid("ignored type"));
        assertFalse(plan.isValid(Map.of("x", 1)));
    }

    @Test
    void ignoresVocabularyOnOrdinarySchema() {
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"$vocabulary\":{\"https://example.test/unknown\":true},"
                + "\"type\":\"string\"}"));
        SchemaPlan plan = registry.resolve(ROOT);
        assertTrue(plan.isValid("value"));
        assertFalse(plan.isValid(1));
    }

    @Test
    void embeddedResourceDialectResetsInheritedVocabulary() {
        SchemaRegistry registry = new SchemaRegistry();
        URI meta = URI.create("classpath:/schemas/meta.json");
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$schema\":\"" + meta + "\","
                + "\"properties\":{\"child\":{"
                + "\"$id\":\"child.json\","
                + "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"type\":\"integer\"}}}"));
        registry.index(meta, JsonSchema.fromJson(
                "{\"$vocabulary\":{"
                + "\"https://json-schema.org/draft/2020-12/vocab/core\":true,"
                + "\"https://json-schema.org/draft/2020-12/vocab/applicator\":true}}"));
        SchemaPlan plan = registry.resolve(ROOT);
        assertTrue(plan.isValid(Map.of("child", 1)));
        assertFalse(plan.isValid(Map.of("child", "x")));
    }

    @Test
    void rejectsSchemaKeywordOutsideResourceRoot() {
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(ROOT, JsonSchema.fromJson(
                "{\"$defs\":{\"nested\":{"
                + "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\"}}}"));
        SchemaException error = assertThrows(SchemaException.class, () -> registry.resolve(ROOT));
        assertTrue(error.getMessage().contains("$schema is only allowed at the root"));
    }

    @Test
    void rejectsUnknownRequiredVocabulary() {
        SchemaRegistry registry = new SchemaRegistry();
        URI meta = URI.create("classpath:/schemas/meta.json");
        registry.index(ROOT, JsonSchema.fromJson("{\"$schema\":\"" + meta + "\"}"));
        registry.index(meta, JsonSchema.fromJson(
                "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"$vocabulary\":{\"https://example.test/required\":true}}"));
        SchemaException error = assertThrows(SchemaException.class, () -> registry.resolve(ROOT));
        assertTrue(error.getMessage().contains("unsupported required vocabulary"));
        assertTrue(error.getMessage().contains("https://example.test/required"));
    }

    @Test
    void loadsBooleanRootOnceAndReusesCachedPlan() {
        SchemaRegistry registry = new SchemaRegistry();
        List<URI> loads = new ArrayList<>();
        SchemaPlan plan = registry.resolve(ROOT, uri -> {
            loads.add(uri);
            return BooleanSchema.FALSE;
        });
        assertFalse(plan.isValid(null));
        assertEquals(List.of(ROOT), loads);
        assertSame(plan, registry.resolve(ROOT));
        assertSame(plan, registry.resolve(ROOT, uri -> {
            fail("cached boolean resource requested: " + uri);
            return null;
        }));
    }

    @Test
    void loaderIsScopedToOneResolutionAndLocalResourcesWin() {
        SchemaRegistry registry = new SchemaRegistry();
        URI target = URI.create("classpath:/schemas/target.json");
        registry.index(ROOT, JsonSchema.fromJson("{\"$ref\":\"target.json\"}"));
        registry.index(target, JsonSchema.fromJson("false"));
        assertFalse(registry.resolve(ROOT, uri -> {
            fail("already indexed resource requested: " + uri);
            return null;
        }).isValid(1));
        assertNull(registry.resolve(URI.create("classpath:/unloaded.json")));
    }
}
