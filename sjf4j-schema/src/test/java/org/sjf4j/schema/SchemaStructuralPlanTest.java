package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SchemaStructuralPlanTest {
    @Test
    void plannedObjectMapsRetainDeclarationOrder() {
        SchemaPlan plan = JsonSchema.fromJson("{\"properties\":{\"z\":true,\"a\":true,\"m\":true},"
                + "\"patternProperties\":{\"^z\":true,\"^a\":true,\"^m\":true},"
                + "\"dependentSchemas\":{\"z\":true,\"a\":true,\"m\":true},"
                + "\"dependencies\":{\"z\":true,\"a\":true,\"m\":true}}").formulate();
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) evaluator;
                assertEquals(Arrays.asList("z", "a", "m"), new ArrayList<>(properties.properties().keySet()));
                assertEquals(Arrays.asList("^z", "^a", "^m"), new ArrayList<>(properties.patternProperties().keySet()));
            } else if (evaluator instanceof Evaluator.DependentSchemasEvaluator) {
                assertEquals(Arrays.asList("z", "a", "m"), new ArrayList<>(
                        ((Evaluator.DependentSchemasEvaluator) evaluator).dependentPlans().keySet()));
            } else if (evaluator instanceof Evaluator.DependenciesEvaluator) {
                assertEquals(Arrays.asList("z", "a", "m"), new ArrayList<>(
                        ((Evaluator.DependenciesEvaluator) evaluator).dependentPlans().keySet()));
            }
        }
    }

    @Test
    void arrayMetadataIsNormalizedAndDefensive() {
        SchemaPlan plan = JsonSchema.fromJson("{\"minItems\":1,\"maxItems\":4,\"uniqueItems\":true,"
                + "\"prefixItems\":[{\"type\":\"integer\"}],\"items\":false,"
                + "\"contains\":true,\"minContains\":0,\"maxContains\":2,\"unevaluatedItems\":false}").formulate();
        int seen = 0;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.ArrayEvaluator) {
                Evaluator.ArrayEvaluator size = (Evaluator.ArrayEvaluator) evaluator;
                assertEquals(1, size.minItems());
                assertEquals(4, size.maxItems());
                assertTrue(size.uniqueItems());
                seen++;
            } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                Evaluator.ItemsEvaluator items = (Evaluator.ItemsEvaluator) evaluator;
                SchemaPlan[] prefixes = items.prefixItemsPlans();
                assertTrue(prefixes[0].isValid(1));
                prefixes[0] = null;
                assertNotNull(items.prefixItemsPlans()[0]);
                assertFalse(items.itemsPlan().isValid(null));
                seen++;
            } else if (evaluator instanceof Evaluator.ContainsEvaluator) {
                Evaluator.ContainsEvaluator contains = (Evaluator.ContainsEvaluator) evaluator;
                assertTrue(contains.containsPlan().isValid(null));
                assertTrue(contains.explicitMinContains());
                assertEquals(0, contains.minContains());
                assertEquals(2, contains.maxContains());
                seen++;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator u = (Evaluator.UnevaluatedEvaluator) evaluator;
                assertNull(u.unevaluatedPropertiesPlan());
                assertFalse(u.unevaluatedItemsPlan().isValid(null));
                seen++;
            }
        }
        assertEquals(4, seen);
    }

    @Test
    void objectMetadataPreservesPatternsAndNestedArrays() {
        SchemaPlan plan = JsonSchema.fromJson("{\"$id\":\"https://example.org/object\","
                + "\"minProperties\":1,\"maxProperties\":4,\"required\":[\"a\"],"
                + "\"properties\":{\"a\":true},\"patternProperties\":{\"^x/.*$\":{\"$id\":\"pattern\",\"type\":\"string\"}},"
                + "\"additionalProperties\":false,\"propertyNames\":true,"
                + "\"dependentRequired\":{\"a\":[\"b\"]},\"dependentSchemas\":{\"a\":true},"
                + "\"dependencies\":{\"x\":[\"y\"],\"b\":false},\"unevaluatedProperties\":false}").formulate();
        int seen = 0;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.ObjectEvaluator) {
                Evaluator.ObjectEvaluator size = (Evaluator.ObjectEvaluator) evaluator;
                assertEquals(1, size.minProperties());
                assertEquals(4, size.maxProperties());
                seen++;
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) evaluator;
                Map<String, SchemaPlan> named = properties.properties();
                named.clear();
                assertNotNull(properties.property("a"));
                Map<String, SchemaPlan> patterns = properties.patternProperties();
                assertEquals("https://example.org/pattern", patterns.get("^x/.*$").schemaUri().toString());
                patterns.clear();
                assertTrue(properties.patternProperties().get("^x/.*$").isValid("ok"));
                assertFalse(properties.additionalPropertiesPlan().isValid(null));
                seen++;
            } else if (evaluator instanceof Evaluator.RequiredEvaluator) {
                Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) evaluator;
                required.required()[0] = "changed";
                assertArrayEquals(new String[]{"a"}, required.required());
                required.dependentRequired().get("a")[0] = "changed";
                assertArrayEquals(new String[]{"b"}, required.dependentRequired().get("a"));
                seen++;
            } else if (evaluator instanceof Evaluator.DependenciesEvaluator) {
                Evaluator.DependenciesEvaluator dependencies = (Evaluator.DependenciesEvaluator) evaluator;
                dependencies.dependentRequired().get("x")[0] = "changed";
                assertArrayEquals(new String[]{"y"}, dependencies.dependentRequired().get("x"));
                dependencies.dependentPlans().clear();
                assertFalse(dependencies.dependentPlans().get("b").isValid(null));
                seen++;
            } else if (evaluator instanceof Evaluator.DependentSchemasEvaluator) {
                Evaluator.DependentSchemasEvaluator dependencies = (Evaluator.DependentSchemasEvaluator) evaluator;
                dependencies.dependentPlans().clear();
                assertTrue(dependencies.dependentPlans().get("a").isValid(null));
                seen++;
            } else if (evaluator instanceof Evaluator.PropertyNamesEvaluator) {
                assertTrue(((Evaluator.PropertyNamesEvaluator) evaluator).plan().isValid("a"));
                seen++;
            } else if (evaluator instanceof Evaluator.UnevaluatedEvaluator) {
                Evaluator.UnevaluatedEvaluator u = (Evaluator.UnevaluatedEvaluator) evaluator;
                assertFalse(u.unevaluatedPropertiesPlan().isValid(null));
                assertNull(u.unevaluatedItemsPlan());
                seen++;
            }
        }
        assertEquals(7, seen);
    }
}
