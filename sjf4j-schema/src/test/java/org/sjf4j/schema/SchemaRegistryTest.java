package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaRegistryTest {

    @Test
    void resolvesEmptyPathReferencesWithoutLosingBasePathOrEncoding() {
        URI base = URI.create("https://example.test/a%20b.json?x%2Fy#old");
        assertEquals(URI.create("https://example.test/a%20b.json?y%2Fz#new"),
                SchemaUtil.resolveUri(base, URI.create("?y%2Fz#new")));
        assertEquals(URI.create("https://example.test/a%20b.json?"),
                SchemaUtil.resolveUri(base, URI.create("?")));
        assertEquals(URI.create("https://example.test/a%20b.json?x%2Fy"),
                SchemaUtil.resolveUri(base, URI.create("")));
        assertEquals(URI.create("https://example.test/a%20b.json?x%2Fy#new"),
                SchemaUtil.resolveUri(base, URI.create("#new")));
        assertEquals(URI.create("https://example.test/other.json?y"),
                SchemaUtil.resolveUri(base, URI.create("other.json?y")));
        assertEquals(URI.create("https://other.test?y"),
                SchemaUtil.resolveUri(base, URI.create("//other.test?y")));
        assertEquals(URI.create("https://example.test/a.json?y"),
                SchemaUtil.resolveUri(URI.create("https://example.test/a.json"), URI.create("?y")));
    }

    @Test
    void resolvesQueryOnlyRefsAndNestedIdsInSameDocument() {
        SchemaRegistry registry = new SchemaRegistry();
        URI root = URI.create("https://example.test/a.json?x");
        URI child = URI.create("https://example.test/a.json?y");
        registry.index(root, JsonSchema.fromJson(
                "{\"$defs\":{\"target\":{\"$id\":\"?y\",\"type\":\"string\"}},"
                        + "\"allOf\":[{\"$ref\":\"?y\"}]}"));
        SchemaPlan plan = registry.resolve(root);
        assertTrue(plan.isValid("text"));
        assertFalse(plan.isValid(42));
        assertTrue(registry.resolve(child).isValid("text"));
        assertNull(registry.resolve(URI.create("https://example.test/?y")));
    }

    @Test
    void resolveOverloadsShareNormalizedFileUriAndDecodedFragment() {
        SchemaRegistry registry = new SchemaRegistry();
        URI document = URI.create("file:///schemas/root%20schema.json");
        registry.index(document, JsonSchema.fromJson(
                "{\"$defs\":{\"word value\":{\"type\":\"string\"}}}"));

        SchemaPlan word = registry.resolve(URI.create(document + "#/$defs/word%20value"));
        assertNotNull(word);
        assertTrue(word.isValid("text"));
        assertFalse(word.isValid(42));
        assertSame(word, registry.resolve("file:/schemas/root%20schema.json", "/$defs/word value"));
        assertSame(registry.resolve(document), registry.resolve(document.toString(), null));
    }

    @Test
    void loadSchemaFromMissingLocalUri_returnsNull() {
        assertNull(new SchemaLoader.Local(SchemaLoader.DEFAULT_JSON_SCHEMA_DIR)
                .load(URI.create("classpath:///json-schemas/missing-schema.json")));
    }

    @Test
    void resolvedPlansExposeCanonicalSchemaNodesAndLocations() {
        SchemaRegistry registry = new SchemaRegistry();
        URI retrieval = URI.create("classpath:/schemas/entry.json");
        registry.index(retrieval, JsonSchema.fromJson(
                "{\"$id\":\"https://example.test/root.json\","
                        + "\"$defs\":{\"word\":{\"$anchor\":\"word\",\"type\":\"string\"},"
                        + "\"nested\":{\"$id\":\"nested.json\","
                        + "\"$defs\":{\"number\":{\"$anchor\":\"number\",\"type\":\"number\"}}}}}"));
        SchemaPlan word = registry.resolve(URI.create("https://example.test/root.json#word"));
        assertNotNull(word);
        assertTrue(word.schema() instanceof ObjectSchema);
        ObjectSchema raw = (ObjectSchema) word.schema();
        assertTrue(raw.dynamicMembers().containsKey("type"));
        assertFalse(raw.dynamicMembers().containsKey("canonicalUri"));
        assertFalse(raw.dynamicMembers().containsKey("retrievalUri"));
        org.junit.jupiter.api.Assertions.assertSame(raw, word.schema());
        assertTrue(word.schemaUri().toString().endsWith("#/$defs/word"));
        assertTrue(registry.resolve(URI.create("classpath:/schemas/entry.json#/$defs/word"))
                .schemaUri().equals(word.schemaUri()));
        SchemaPlan number = registry.resolve(URI.create("https://example.test/nested.json#number"));
        assertNotNull(number);
        assertTrue(number.schemaUri().toString().endsWith("nested.json#/$defs/number"));
        assertTrue(registry.resolve(URI.create("https://example.test/root.json#/$defs/nested/$defs/number"))
                .schemaUri().equals(number.schemaUri()));
    }

    @Test
    void booleanPlanRetainsJsonSchemaIdentity() {
        SchemaRegistry registry = new SchemaRegistry();
        URI uri = URI.create("https://example.test/boolean");
        registry.index(uri, BooleanSchema.FALSE);
        SchemaPlan plan = registry.resolve(uri);
        org.junit.jupiter.api.Assertions.assertSame(BooleanSchema.FALSE, plan.schema());
        org.junit.jupiter.api.Assertions.assertEquals(uri, plan.schemaUri());
    }

    @Test
    void sameModelCanBeIndexedAtDifferentRetrievalUris() {
        URI first = URI.create("https://a.example/root.json");
        URI second = URI.create("https://b.example/root.json");
        JsonSchema model = JsonSchema.fromJson("{\"$ref\":\"leaf.json\"}");
        SchemaRegistry a = new SchemaRegistry();
        SchemaRegistry b = new SchemaRegistry();

        a.index(first, model);
        a.index(first.resolve("leaf.json"), JsonSchema.fromJson("{\"type\":\"string\"}"));
        b.index(second, model);
        b.index(second.resolve("leaf.json"), JsonSchema.fromJson("{\"type\":\"integer\"}"));

        assertTrue(a.resolve(first).isValid("text"));
        assertFalse(a.resolve(first).isValid(42));
        assertTrue(b.resolve(second).isValid(42));
        assertFalse(b.resolve(second).isValid("text"));
    }

    @Test
    void nestedResourceIdentityUsesOwningDocumentAndPointer() {
        URI uri = URI.create("https://example.test/root.json");
        String json = "{\"$defs\":{\"child\":{\"$id\":\"child.json\",\"type\":\"string\"}}}";
        SchemaResource resource = new SchemaResource(uri, JsonSchema.fromJson(json));
        SchemaPlan first = SchemaPlanner.buildPlan(resource, null);
        SchemaPlan second = SchemaPlanner.buildPlan(resource, null);
        SchemaPlan firstChild = first.findFragment("/$defs/child");
        SchemaPlan secondChild = second.findFragment("/$defs/child");
        assertTrue(firstChild.resource.sameResource(secondChild.resource));

        SchemaResource other = new SchemaResource(uri, JsonSchema.fromJson(json));
        SchemaPlan otherChild = SchemaPlanner.buildPlan(other, null).findFragment("/$defs/child");
        assertFalse(firstChild.resource.sameResource(otherChild.resource));

        SchemaRegistry registry = new SchemaRegistry();
        String key = "https://example.test/child.json";
        registry.registerPlans(Collections.singletonMap(key, firstChild));
        registry.registerPlans(Collections.singletonMap(key, secondChild));
        assertSame(firstChild, registry.resolve(key, null));
        assertThrows(SchemaException.class,
                () -> registry.registerPlans(Collections.singletonMap(key, otherChild)));
    }

    @Test
    void index_allowsOrderIndependentDeferredCompilation() {
        ObjectSchema rootSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"http://example.com/root\"," +
                "\"$ref\":\"leaf\"" +
                "}");
        ObjectSchema leafSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"http://example.com/leaf\"," +
                "\"type\":\"string\"," +
                "\"minLength\":1" +
                "}");

        SchemaRegistry registry = new SchemaRegistry();
        registry.index(rootSchema);
        registry.index(leafSchema);

        SchemaPlan plan = rootSchema.formulate(registry);
        assertTrue(plan.validate("x").isValid());
        assertFalse(plan.validate("").isValid());
    }

    @Test
    void index_resolvesRelativeRootIdAgainstRetrievalUri() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"defs/user.json\"," +
                "\"type\":\"string\"" +
                "}");

        SchemaRegistry registry = new SchemaRegistry();
        registry.index(URI.create("file:///schemas/root.json"), schema);

        SchemaResource canonical = registry.findResource(SchemaUtil.normalizeUriKey("file:///schemas/defs/user.json"));
        assertNotNull(canonical);
        assertSame(canonical, registry.findResource(SchemaUtil.normalizeUriKey("file:///schemas/root.json")));
    }

    @Test
    void registerUsesResolveAndCachesRetrievalAliases() {
        SchemaRegistry registry = new SchemaRegistry();
        URI canonical = URI.create("https://example.test/canonical");
        URI retrieval = URI.create("https://example.test/alias");
        JsonSchema schema = JsonSchema.fromJson("{\"$id\":\"https://example.test/canonical\",\"type\":\"integer\"}");
        registry.index(schema);
        SchemaPlan plan = registry.resolve(canonical);
        assertSame(plan, registry.register(retrieval, schema));
        assertSame(plan, registry.findBuiltPlan(retrieval));
        assertSame(plan, registry.resolve(canonical));
        assertSame(plan, registry.register(schema));
    }

    @Test
    void registerBooleanWithAndWithoutUri() {
        SchemaRegistry registry = new SchemaRegistry();
        URI resource = URI.create("https://example.test/boolean");
        SchemaPlan plan = registry.register(resource, BooleanSchema.FALSE);
        assertSame(plan, registry.resolve(resource));
        assertSame(plan, registry.register(resource, BooleanSchema.FALSE));
        assertFalse(registry.register(BooleanSchema.FALSE).isValid(1));
        assertTrue(registry.register(BooleanSchema.TRUE).isValid(null));
    }

    @Test
    void indexIfAbsent_skipsExistingRetrievalUriWithoutConflict() {
        URI retrievalUri = URI.create("http://localhost:1234/schema.json");
        ObjectSchema stringSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"http://localhost:1234/string-schema.json\"," +
                "\"type\":\"string\"" +
                "}");
        ObjectSchema numberSchema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"http://localhost:1234/number-schema.json\"," +
                "\"type\":\"number\"" +
                "}");

        SchemaRegistry registry = new SchemaRegistry();
        registry.index(retrievalUri, stringSchema);
        registry.indexIfAbsent(retrievalUri, numberSchema);

        assertTrue(registry.resolve(retrievalUri).validate("x").isValid());
        assertFalse(registry.resolve(retrievalUri).validate(1).isValid());
        assertNull(registry.resolve(URI.create("http://localhost:1234/number-schema.json")));
    }

    @Test
    void indexRegistryRecompilesReferencedPlans() {
        URI ref = URI.create("https://example.test/common");
        URI root = URI.create("https://example.test/root");

        SchemaRegistry catalog = new SchemaRegistry();
        catalog.index(ref, JsonSchema.fromJson("{\"type\":\"integer\"}"));
        catalog.index(root, JsonSchema.fromJson("{\"$ref\":\"https://example.test/common\"}"));
        assertTrue(catalog.resolve(root).isValid(5));

        SchemaRegistry scoped = new SchemaRegistry();
        scoped.index(ref, JsonSchema.fromJson("{\"type\":\"string\"}"));
        scoped.indexRegistry(catalog);

        assertTrue(scoped.resolve(root).isValid("mocked"));
        assertFalse(scoped.resolve(root).isValid(5));
        assertTrue(catalog.resolve(root).isValid(5));
    }

    @Test
    void indexRegistryDoesNotLeakCanonicalAliases() {
        URI retrieval = URI.create("https://example.test/catalog/entry.json");
        URI canonical = URI.create("https://example.test/canonical");

        SchemaRegistry catalog = new SchemaRegistry();
        catalog.index(retrieval, JsonSchema.fromJson(
                "{\"$id\":\"https://example.test/canonical\",\"type\":\"integer\"}"));

        SchemaRegistry scoped = new SchemaRegistry();
        scoped.index(canonical, JsonSchema.fromJson("{\"type\":\"string\"}"));
        scoped.indexRegistry(catalog);

        assertTrue(scoped.resolve(canonical).isValid("mocked"));
        assertNull(scoped.resolve(retrieval));
    }

    @Test
    void indexRegistryPreservesBooleanResources() {
        URI resource = URI.create("https://example.test/always");
        SchemaRegistry catalog = new SchemaRegistry();
        catalog.index(resource, BooleanSchema.TRUE);

        SchemaRegistry scoped = new SchemaRegistry();
        scoped.indexRegistry(catalog);

        assertTrue(scoped.resolve(resource).isValid(null));
    }

    @Test
    void resolve_fallsBackToGlobalIndexedSchemas() {
        SchemaPlan plan = new SchemaRegistry().resolve(URI.create("https://json-schema.org/draft/2020-12/schema"));

        assertNotNull(plan);
    }

    @Test
    void resolve_fallsBackToGlobalIndexedDraft2019AndDraft7Schemas() {
        assertNotNull(new SchemaRegistry().resolve(URI.create("https://json-schema.org/draft/2019-09/schema")));
        assertNotNull(new SchemaRegistry().resolve(URI.create("https://json-schema.org/draft/2019-09/meta/core")));
        assertNotNull(new SchemaRegistry().resolve(URI.create("http://json-schema.org/draft-07/schema#")));
        assertNotNull(new SchemaRegistry().resolve(URI.create("https://json-schema.org/draft-07/schema")));
    }

    @Test
    void findBuiltPlan_doesNotLazyCompileIndexedSchema() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/user\"," +
                "\"type\":\"string\"" +
                "}");
        URI uri = URI.create("https://example.com/user");

        SchemaRegistry registry = new SchemaRegistry();
        registry.index(schema);

        assertNull(registry.findBuiltPlan(uri));
        assertNotNull(registry.resolve(uri));
        assertNotNull(registry.findBuiltPlan(uri));
    }

    @Test
    void resolve_missingFragment_reportsConsistentSchemaResolveMessage() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/user\"," +
                "\"type\":\"string\"" +
                "}");

        SchemaRegistry registry = new SchemaRegistry();
        registry.register(schema);

        SchemaException ex = assertThrows(SchemaException.class,
                () -> registry.resolve("https://example.com/user", "missing"));
        assertTrue(ex.getMessage().contains("SCHEMA schema.resolve: cannot resolve schema fragment '#missing'"));
        assertTrue(ex.getMessage().contains("schema=https://example.com/user"));
    }

    @Test
    void resolve_missingPointerFragment_reportsConsistentSchemaResolveMessage() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/user\"," +
                "\"properties\":{\"name\":{\"type\":\"string\"}}" +
                "}");

        SchemaRegistry registry = new SchemaRegistry();
        registry.register(schema);

        SchemaException ex = assertThrows(SchemaException.class,
                () -> registry.resolve("https://example.com/user", "/properties/age"));
        assertTrue(ex.getMessage().contains("SCHEMA schema.resolve: cannot resolve schema fragment '#/properties/age'"));
        assertTrue(ex.getMessage().contains("schema=https://example.com/user"));
    }

    @Test
    void createPlan_missingRefResource_reportsResourceAndKeyword() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\"," +
                "\"$ref\":\"http://localhost:1234/draft2020-12/detached-ref.json#/$defs/foo\"" +
                "}");

        SchemaException ex = assertThrows(SchemaException.class,
                () -> schema.formulate(new SchemaRegistry()));
        assertTrue(ex.getMessage().contains("cannot resolve schema resource 'http://localhost:1234/draft2020-12/detached-ref.json'"));
        assertTrue(ex.getMessage().contains("preload or register the referenced schema"));
        assertTrue(ex.getMessage().contains("keyword=/$ref"));
    }

    @Test
    void createPlan_missingRefFragment_reportsFragmentResourceAndKeyword() {
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(JsonSchema.fromJson("{" +
                "\"$id\":\"http://localhost:1234/draft2020-12/detached-ref.json\"," +
                "\"$defs\":{}" +
                "}"));
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\"," +
                "\"$ref\":\"http://localhost:1234/draft2020-12/detached-ref.json#/$defs/foo\"" +
                "}");

        SchemaException ex = assertThrows(SchemaException.class,
                () -> schema.formulate(registry));
        assertTrue(ex.getMessage().contains("cannot resolve schema fragment '#/$defs/foo'"));
        assertTrue(ex.getMessage().contains("resource 'http://localhost:1234/draft2020-12/detached-ref.json'"));
        assertTrue(ex.getMessage().contains("keyword=/$ref"));
    }

    @Test
    void createPlan_missingCustomMetaschema_reportsSchemaKeyword() {
        ObjectSchema schema = (ObjectSchema) JsonSchema.fromJson("{" +
                "\"$id\":\"https://schema/using/no/validation\"," +
                "\"$schema\":\"http://localhost:1234/draft2020-12/metaschema-no-validation.json\"," +
                "\"properties\":{\"badProperty\":false}" +
                "}");

        SchemaException ex = assertThrows(SchemaException.class,
                () -> schema.formulate(new SchemaRegistry()));
        assertTrue(ex.getMessage().contains("cannot resolve $schema 'http://localhost:1234/draft2020-12/metaschema-no-validation.json'"));
        assertTrue(ex.getMessage().contains("preload or register the metaschema"));
        assertTrue(ex.getMessage().contains("keyword=/$schema"));
        assertTrue(ex.getMessage().contains("schema=https://schema/using/no/validation"));
    }

    @Test
    void index_duplicateSchemaUri_reportsConsistentConflictMessage() {
        SchemaRegistry registry = new SchemaRegistry();
        registry.index(JsonSchema.fromJson("{" +
                "\"$id\":\"https://example.com/user\"," +
                "\"type\":\"string\"" +
                "}"));

        SchemaException ex = assertThrows(SchemaException.class,
                () -> registry.index(JsonSchema.fromJson("{" +
                        "\"$id\":\"https://example.com/user\"," +
                        "\"type\":\"integer\"" +
                        "}")));
        assertTrue(ex.getMessage().contains("SCHEMA schema.conflict: duplicate schema uri 'https://example.com/user'"));
        assertTrue(ex.getMessage().contains("schema=https://example.com/user"));
    }

}
