package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Collections;

import org.sjf4j.regex.RegexEngine;

import static org.junit.jupiter.api.Assertions.*;

class GlobalSchemasTest {

    @Test
    void globalResourcesSharePlansAndIgnoreLocalReferences() {
        URI canonical = URI.create("https://example.test/global-schemas/root.json");
        URI alias = canonical.resolve("alias.json");
        URI leaf = canonical.resolve("leaf.json");
        JsonSchema schema = JsonSchema.fromJson("{\"$id\":\"root.json\",\"$ref\":\"leaf.json\"}");
        GlobalSchemas.index(alias, schema);
        GlobalSchemas.index(alias, schema);

        SchemaRegistry first = new SchemaRegistry();
        SchemaRegistry second = new SchemaRegistry();
        first.index(leaf, JsonSchema.fromJson("{\"type\":\"string\"}"));
        second.index(leaf, JsonSchema.fromJson("{\"type\":\"boolean\"}"));

        // A global resource cannot resolve dependencies from the caller.
        assertThrows(SchemaException.class, () -> first.resolve(alias));
        GlobalSchemas.index(leaf, JsonSchema.fromJson("{\"type\":\"integer\"}"));
        SchemaPlan a = first.resolve(alias);
        assertSame(a, second.resolve(canonical));
        assertSame(a, first.resolve(canonical));
        assertSame(a, second.resolve(alias));
        assertSame(a, GlobalSchemas.resolve(alias));
        assertSame(GlobalSchemas.resolve(leaf), ((Evaluator.RefEvaluator) a.evaluators[0]).plan);
        assertTrue(a.isValid(1));
        assertFalse(a.isValid("value"));
        assertFalse(a.isValid(true));
        assertTrue(first.resolve(leaf).isValid("value"));
        assertTrue(second.resolve(leaf).isValid(true));
        assertNull(first.findBuiltPlan(canonical));
        assertNull(second.findBuiltPlan(alias));

        JsonSchema ref = JsonSchema.fromJson("{\"$ref\":\"" + alias + "\"}");
        assertSame(a, ((Evaluator.RefEvaluator) ref.formulate(first).evaluators[0]).plan);
    }

    @Test
    void vocabularyLookupDoesNotPlanGlobalMetaschema() {
        URI uri = URI.create("https://example.test/global-schemas/vocabulary");
        GlobalSchemas.index(uri, JsonSchema.fromJson(
                "{\"$vocabulary\":{\"https://json-schema.org/draft/2020-12/vocab/core\":true,"
                        + "\"https://json-schema.org/draft/2020-12/vocab/validation\":true},"
                        + "\"$ref\":\"missing\"}"));
        JsonSchema schema = JsonSchema.fromJson("{\"$schema\":\"" + uri + "\",\"type\":\"integer\"}");
        SchemaPlan plan = schema.formulate();
        assertTrue(plan.isValid(1));
        assertFalse(plan.isValid("value"));
        assertThrows(SchemaException.class, () -> GlobalSchemas.resolve(uri));

        SchemaRegistry local = new SchemaRegistry();
        local.index(uri, BooleanSchema.TRUE);
        assertThrows(SchemaException.class, () -> schema.formulate(local));
    }

    @Test
    void globalPlansUseTheDefaultRegexEngine() {
        URI uri = URI.create("https://example.test/global-schemas/regex");
        JsonSchema schema = JsonSchema.fromJson("{\"pattern\":\"original\"}");
        GlobalSchemas.index(uri, schema);
        SchemaRegistry local = new SchemaRegistry(PlanningOptions.builder()
                .regexEngine((expression, flags) -> RegexEngine.JDK_ENGINE.create("replacement", flags))
                .build());
        SchemaPlan shared = local.resolve(uri);
        assertSame(shared, GlobalSchemas.resolve(uri));
        assertTrue(shared.isValid("original"));
        assertFalse(shared.isValid("replacement"));

        // A local definition can still be indexed and compiled after a global lookup.
        local.index(uri, schema);
        SchemaPlan overridden = local.resolve(uri);
        assertNotSame(shared, overridden);
        assertTrue(overridden.isValid("replacement"));
        assertFalse(overridden.isValid("original"));
        assertSame(shared, GlobalSchemas.resolve(uri));
    }

    @Test
    void globalDynamicRefCanRebindToLocalScope() {
        URI uri = URI.create("https://example.test/global-schemas/dynamic");
        GlobalSchemas.index(uri, JsonSchema.fromJson(
                "{\"$defs\":{\"node\":{\"$dynamicAnchor\":\"node\",\"type\":\"string\"}},"
                        + "\"properties\":{\"child\":{\"$dynamicRef\":\"#node\"}}}"));
        SchemaPlan shared = GlobalSchemas.resolve(uri);
        assertTrue(shared.isValid(Collections.singletonMap("child", "text")));
        assertFalse(shared.isValid(Collections.singletonMap("child", Collections.emptyMap())));
        SchemaPlan local = JsonSchema.fromJson(
                "{\"$dynamicAnchor\":\"node\",\"type\":\"object\",\"$ref\":\"" + uri + "\"}").formulate();
        assertTrue(local.isValid(Collections.singletonMap("child", Collections.emptyMap())));
        assertFalse(local.isValid(Collections.singletonMap("child", "text")));
    }

    @Test
    void globalCircularReferencesReusePublishedPlans() {
        URI a = URI.create("https://example.test/global-schemas/cycle-a");
        URI b = URI.create("https://example.test/global-schemas/cycle-b");
        GlobalSchemas.index(a, JsonSchema.fromJson("{\"$ref\":\"" + b + "\"}"));
        GlobalSchemas.index(b, JsonSchema.fromJson("{\"properties\":{\"next\":{\"$ref\":\"" + a + "\"}}}"));
        SchemaPlan first = GlobalSchemas.resolve(a);
        SchemaPlan second = new SchemaRegistry().resolve(b);
        assertSame(second, ((Evaluator.RefEvaluator) first.evaluators[0]).plan);
        assertSame(first, new SchemaRegistry().resolve(a));
        assertTrue(first.isValid(Collections.singletonMap("next", Collections.emptyMap())));
    }

    @Test
    void localResourcesTakePrecedenceOverGlobals() {
        URI uri = URI.create("https://example.test/global-schemas/shadow");
        GlobalSchemas.index(JsonSchema.fromJson("{\"$id\":\"" + uri + "\",\"type\":\"string\"}"));

        SchemaRegistry local = new SchemaRegistry();
        local.index(uri, JsonSchema.fromJson("{\"type\":\"integer\"}"));
        assertTrue(local.resolve(uri).isValid(1));
        assertFalse(local.resolve(uri).isValid("value"));

        SchemaRegistry other = new SchemaRegistry();
        assertTrue(other.resolve(uri).isValid("value"));
        assertFalse(other.resolve(uri).isValid(1));
    }

    @Test
    void booleanResourcesSharePlans() {
        URI uri = URI.create("https://example.test/global-schemas/boolean");
        GlobalSchemas.index(uri, BooleanSchema.FALSE);
        GlobalSchemas.index(uri, BooleanSchema.FALSE);

        SchemaRegistry first = new SchemaRegistry();
        SchemaRegistry second = new SchemaRegistry();
        assertNull(first.findBuiltPlan(uri));
        assertNull(second.findBuiltPlan(uri));
        SchemaPlan a = first.resolve(uri);
        assertNotNull(a);
        assertFalse(a.isValid("value"));
        assertSame(a, first.resolve(uri));
        SchemaPlan b = second.resolve(uri);
        assertNotNull(b);
        assertSame(a, b);
        assertSame(a, GlobalSchemas.resolve(uri));
        assertFalse(b.isValid(null));

        JsonSchema ref = JsonSchema.fromJson("{\"$ref\":\"" + uri + "\"}");
        assertFalse(ref.formulate().isValid(1));
        SchemaRegistry local = new SchemaRegistry();
        local.index(uri, BooleanSchema.TRUE);
        assertTrue(local.resolve(uri).isValid(1));
        assertThrows(SchemaException.class, () -> GlobalSchemas.index(uri, BooleanSchema.TRUE));
    }

    @Test
    void conflictingAliasesDoNotReplaceExistingResources() {
        URI alias = URI.create("https://example.test/global-schemas/conflict-alias");
        URI canonical = alias.resolve("conflict-canonical");
        JsonSchema original = JsonSchema.fromJson("{\"type\":\"string\"}");
        GlobalSchemas.index(alias, original);
        JsonSchema conflict = JsonSchema.fromJson("{\"$id\":\"" + canonical + "\",\"type\":\"integer\"}");

        assertThrows(SchemaException.class, () -> GlobalSchemas.index(alias, conflict));
        assertSame(conflict, GlobalSchemas.REGISTRY.findResource(canonical.toString()).schema);
        assertSame(original, GlobalSchemas.REGISTRY.findResource(alias.toString()).schema);
        assertThrows(SchemaException.class, () -> GlobalSchemas.index(JsonSchema.fromJson("{}")));
        assertThrows(SchemaException.class, () -> GlobalSchemas.index(BooleanSchema.TRUE));
        assertThrows(SchemaException.class,
                () -> GlobalSchemas.index(URI.create("relative.json"), original));
    }

    @Test
    void draft07CanonicalAndHttpsAliasRemainAvailable() {
        SchemaRegistry registry = new SchemaRegistry();
        SchemaPlan canonical = registry.resolve(URI.create("http://json-schema.org/draft-07/schema"));
        assertNotNull(canonical);
        assertSame(canonical, registry.resolve(URI.create("https://json-schema.org/draft-07/schema")));
    }
}
