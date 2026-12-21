package org.sjf4j.compiler.codegen;

import org.junit.jupiter.api.Test;
import org.sjf4j.schema.JsonSchema;

import java.util.Arrays;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.sjf4j.compiler.codegen.ModelPlan.Kind.*;

class ModelPlannerTest {
    private static ModelPlan plan(String schema) {
        return ModelPlanner.plan(JsonSchema.fromJson(schema).formulate());
    }

    @Test
    void closedObjectPrefersPojoWithTypedMembers() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"active\"],\"properties\":{"
                + "\"active\":{\"type\":\"boolean\"},\"display-name\":{\"type\":\"string\"},"
                + "\"count\":{\"type\":\"integer\"},\"price\":{\"type\":\"number\"},"
                + "\"items\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}}}");
        assertEquals(POJO, model.kind);
        assertEquals(Arrays.asList("active", "display-name", "count", "price", "items"),
                new ArrayList<>(model.properties.keySet()));
        assertEquals(BOOLEAN, model.properties.get("active").kind);
        assertEquals(STRING, model.properties.get("display-name").kind);
        assertEquals(NUMBER, model.properties.get("count").kind);
        assertEquals(NUMBER, model.properties.get("price").kind);
        assertEquals(LIST, model.properties.get("items").kind);
        assertEquals(STRING, model.properties.get("items").item.kind);
        assertThrows(UnsupportedOperationException.class,
                () -> model.properties.put("other", ModelPlan.ANY));
    }

    @Test
    void openObjectsWithUnobservedExtrasPreferPojo() {
        String prefix = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}";
        for (String suffix : Arrays.asList("}", ",\"additionalProperties\":true}")) {
            ModelPlan model = plan(prefix + suffix);
            assertEquals(POJO, model.kind);
            assertTrue(model.skipUnobserved);
            assertEquals(STRING, model.properties.get("name").kind);
        }
        for (String suffix : Arrays.asList(",\"additionalProperties\":{\"type\":\"integer\"}}",
                ",\"additionalProperties\":false,\"patternProperties\":{\"^x\":{\"type\":\"boolean\"}}}",
                ",\"patternProperties\":{\"^x\":true}}")) {
            ModelPlan model = plan(prefix + suffix);
            assertEquals(JOJO, model.kind);
            assertFalse(model.skipUnobserved);
            assertEquals(STRING, model.properties.get("name").kind);
        }
    }

    @Test
    void nullableMembersStayDynamicEvenInClosedObjects() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"name\":{\"type\":\"string\"},\"nullable\":{\"type\":[\"string\",\"null\"]},"
                + "\"anything\":true,\"nothing\":{\"type\":\"null\"}}}");
        assertEquals(JOJO, model.kind);
        assertEquals(1, model.properties.size());
        assertEquals(STRING, model.properties.get("name").kind);
    }

    @Test
    void nullableObjectRootsRetainTheirShape() {
        String schema = "{\"type\":[\"object\",\"null\"],\"additionalProperties\":false,"
                + "\"properties\":{\"name\":{\"type\":\"string\"}}}";
        ModelPlan closed = plan(schema);
        assertEquals(POJO, closed.kind);
        assertTrue(closed.nullable);
        assertEquals(STRING, closed.properties.get("name").kind);
        assertFalse(closed.properties.get("name").nullable);
        ModelPlan open = plan(schema.replace("\"additionalProperties\":false,", ""));
        assertEquals(POJO, open.kind);
        assertTrue(open.nullable);
        assertEquals(STRING, open.properties.get("name").kind);

        ModelPlan recursive = plan("{\"type\":[\"object\",\"null\"],\"properties\":{"
                + "\"next\":{\"$ref\":\"#\"},\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}}}");
        assertEquals(JOJO, recursive.kind);
        assertTrue(recursive.nullable);
        assertFalse(recursive.properties.containsKey("next"));
        assertSame(recursive, recursive.properties.get("children").item);
    }

    @Test
    void nullableValuesUseOnePlanAtEveryDepth() {
        assertSame(ModelPlan.NULLABLE_STRING, plan("{\"type\":[\"string\",\"null\"]}"));
        assertSame(ModelPlan.NULLABLE_BOOLEAN, plan("{\"type\":[\"boolean\",\"null\"]}"));
        assertSame(ModelPlan.NULLABLE_NUMBER, plan("{\"type\":[\"integer\",\"null\"]}"));
        ModelPlan list = plan("{\"type\":[\"array\",\"null\"],\"items\":{\"type\":[\"array\",\"null\"],"
                + "\"items\":{\"type\":[\"number\",\"null\"]}}}");
        assertEquals(LIST, list.kind);
        assertTrue(list.nullable);
        assertTrue(list.item.nullable);
        assertSame(ModelPlan.NULLABLE_NUMBER, list.item.item);
        ModelPlan objects = plan("{\"type\":\"array\",\"items\":{\"type\":[\"object\",\"null\"],"
                + "\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}}");
        assertEquals(POJO, objects.item.kind);
        assertTrue(objects.item.nullable);
        assertEquals(STRING, objects.item.properties.get("id").kind);
        ModelPlan unique = plan("{\"type\":\"array\",\"uniqueItems\":true,\"items\":{\"type\":[\"string\",\"null\"]}}");
        assertSame(ModelPlan.NULLABLE_STRING, unique.item);
    }

    @Test
    void heterogeneousMembersUseDynamicStorageInsteadOfObjectFields() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"mixed\":{\"type\":[\"string\",\"integer\"]},\"known\":{\"type\":\"string\"}}}");
        assertEquals(JOJO, model.kind);
        assertFalse(model.properties.containsKey("mixed"));
        assertEquals(STRING, model.properties.get("known").kind);
    }

    @Test
    void nestedObjectsChooseRepresentationIndependently() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"open\":{\"type\":\"object\"},"
                + "\"closed\":{\"type\":\"array\",\"items\":{\"type\":\"object\","
                + "\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}}}}");
        assertEquals(POJO, model.kind);
        assertEquals(JOJO, model.properties.get("open").kind);
        ModelPlan closed = model.properties.get("closed");
        assertEquals(LIST, closed.kind);
        assertEquals(POJO, closed.item.kind);
        assertEquals(STRING, closed.item.properties.get("id").kind);
    }

    @Test
    void unsupportedShapesRemainConservative() {
        assertEquals(ANY, plan("true").kind);
        assertEquals(ANY, plan("false").kind);
        assertEquals(ANY, plan("{\"properties\":{\"name\":{\"type\":\"string\"}}}").kind);
        assertEquals(ANY, plan("{\"type\":[\"string\",\"integer\"]}").kind);
        assertEquals(STRING, plan("{\"$defs\":{\"s\":{\"type\":\"string\"}},\"$ref\":\"#/$defs/s\"}").kind);
        ModelPlan tuple = plan("{\"type\":\"array\",\"prefixItems\":[{\"type\":\"string\"}],"
                + "\"items\":{\"type\":\"integer\"}}");
        assertEquals(LIST, tuple.kind);
        assertEquals(ANY, tuple.item.kind);
        assertEquals(ANY, plan("{\"type\":\"array\"}").item.kind);
        ModelPlan composite = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"allOf\":[{\"required\":[\"name\"]}]}");
        assertEquals(POJO, composite.kind);
        assertEquals(STRING, composite.properties.get("name").kind);
    }

    @Test
    void leavesWholeValueEqualityAndUnexpandedContainerScopesRaw() {
        String object = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"a\":{\"type\":\"string\"}}}";
        String constant = object.substring(0, object.length() - 1) + ",\"const\":{}}";
        ModelPlan equality = plan(constant);
        assertEquals(JOJO, equality.kind);
        assertTrue(equality.properties.isEmpty());
        ModelPlan unique = plan("{\"type\":\"array\",\"uniqueItems\":true,\"items\":" + object + "}");
        assertEquals(ANY, unique.item.kind);
        ModelPlan contains = plan("{\"type\":\"array\",\"contains\":{\"const\":{}},\"items\":" + object + "}");
        assertEquals(ANY, contains.item.kind);
        ModelPlan pattern = plan("{\"type\":\"object\",\"properties\":{\"nested\":" + object + "},"
                + "\"patternProperties\":{\"^nested$\":{\"const\":{}}}}");
        assertEquals(JOJO, pattern.kind);
        assertFalse(pattern.properties.containsKey("nested"));
    }

    @Test
    void conditionalAssertionsDoNotEraseUnconditionalShape() {
        String child = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}";
        String base = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"enabled\":{\"type\":\"boolean\"},\"name\":{\"type\":\"string\"},\"child\":" + child + "}";
        for (String assertion : Arrays.asList(
                "\"if\":{\"properties\":{\"enabled\":{\"const\":true}}},\"then\":{\"required\":[\"name\"]},\"else\":{\"not\":{\"required\":[\"name\"]}}",
                "\"not\":{\"required\":[\"name\",\"enabled\"]}",
                "\"dependentSchemas\":{\"enabled\":{\"required\":[\"name\"]}}",
                "\"$schema\":\"http://json-schema.org/draft-07/schema#\",\"dependencies\":{\"enabled\":{\"required\":[\"name\"]}}")) {
            ModelPlan model = plan(base + "," + assertion + "}");
            assertEquals(POJO, model.kind);
            assertEquals(BOOLEAN, model.properties.get("enabled").kind);
            assertEquals(STRING, model.properties.get("name").kind);
            assertEquals(POJO, model.properties.get("child").kind);
        }
    }

    @Test
    void conditionalObservationRetainsOnlyAffectedStructuredChildRaw() {
        String child = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}";
        String base = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"a\":"
                + child + ",\"b\":" + child + "}";
        ModelPlan model = plan(base + ",\"not\":{\"properties\":{\"a\":{\"const\":{}}},\"required\":[\"a\"]}}");
        assertEquals(JOJO, model.kind);
        assertEquals(STRING, model.properties.get("name").kind);
        assertFalse(model.properties.containsKey("a"));
        assertEquals(POJO, model.properties.get("b").kind);
        ModelPlan equality = plan(base + ",\"if\":{\"const\":{}},\"then\":false}");
        assertTrue(equality.properties.isEmpty());
        ModelPlan unevaluated = plan(base + ",\"unevaluatedProperties\":{\"type\":\"string\"}}");
        assertEquals(STRING, unevaluated.properties.get("name").kind);
        assertFalse(unevaluated.properties.containsKey("a"));
    }

    @Test
    void conditionalClosureDoesNotCloseTheModel() {
        ModelPlan model = plan("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"if\":{\"required\":[\"name\"]},\"then\":{\"additionalProperties\":false}}");
        // Present name necessarily selects an arm rejecting every member.
        // It cannot occur in a valid object; unrelated names remain open.
        assertEquals(JOJO, model.kind);
        assertFalse(model.properties.containsKey("name"));
        assertFalse(model.skipUnobserved);
    }

    @Test
    void resolvesAliasChainsAndSharesReferencedModels() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"left\":{\"$ref\":\"#/$defs/name\"},\"right\":{\"$ref\":\"#/$defs/alias\"},"
                + "\"nullable\":{\"$ref\":\"#/$defs/nullable\"}},\"$defs\":{"
                + "\"alias\":{\"$ref\":\"#/$defs/name\"},"
                + "\"name\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"id\":{\"type\":\"string\"}}},"
                + "\"nullable\":{\"type\":[\"string\",\"null\"]}}}");
        assertEquals(JOJO, model.kind);
        assertEquals(2, model.properties.size());
        ModelPlan left = model.properties.get("left");
        assertEquals(POJO, left.kind);
        assertSame(left, model.properties.get("right"));
        assertEquals(STRING, left.properties.get("id").kind);
    }

    @Test
    void bindsRecursiveObjectEdgesWithoutExpandingModels() {
        ModelPlan node = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"next\":{\"$ref\":\"#\"},\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}}}");
        assertEquals(POJO, node.kind);
        assertSame(node, node.properties.get("next"));
        assertSame(node, node.properties.get("children").item);
        ModelPlan rootList = plan("{\"type\":\"array\",\"items\":{\"type\":\"object\","
                + "\"additionalProperties\":false,\"properties\":{\"children\":{\"$ref\":\"#\"}}}}");
        assertEquals(LIST, rootList.kind);
        assertEquals(POJO, rootList.item.kind);
        assertSame(rootList, rootList.item.properties.get("children"));
    }

    @Test
    void bindsMutuallyRecursiveModelsAndCutsAnonymousArrayCycles() {
        ModelPlan first = plan("{\"$ref\":\"#/$defs/a\",\"$defs\":{"
                + "\"a\":{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"b\":{\"$ref\":\"#/$defs/b\"}}},"
                + "\"b\":{\"type\":\"object\",\"properties\":{\"a\":{\"$ref\":\"#/$defs/a\"}}}}}");
        assertEquals(POJO, first.kind);
        ModelPlan second = first.properties.get("b");
        assertEquals(POJO, second.kind);
        assertSame(first, second.properties.get("a"));
        ModelPlan array = plan("{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}");
        assertEquals(LIST, array.kind);
        assertEquals(ANY, array.item.kind);
    }

    @Test
    void mergesStaticReferenceSiblingsButKeepsDynamicReferencesConservative() {
        ModelPlan siblings = plan("{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"$defs\":{\"s\":{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}},"
                + "\"$ref\":\"#/$defs/s\",\"type\":\"object\",\"properties\":{\"other\":{\"type\":\"string\"}}}");
        assertEquals(POJO, siblings.kind);
        assertEquals(STRING, siblings.properties.get("name").kind);
        assertEquals(STRING, siblings.properties.get("other").kind);
        ModelPlan dynamic = plan("{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"$dynamicAnchor\":\"node\",\"type\":\"object\","
                + "\"properties\":{\"next\":{\"$dynamicRef\":\"#node\"}}}");
        assertEquals(JOJO, dynamic.kind);
        assertTrue(dynamic.properties.isEmpty());
    }

    @Test
    void infersTypesByIntersectionAndUnion() {
        assertEquals(STRING, plan("{\"allOf\":[{\"type\":[\"string\",\"null\"]},{\"type\":\"string\"}]}").kind);
        assertEquals(NUMBER, plan("{\"anyOf\":[{\"type\":\"integer\"},{\"type\":\"number\"}]}").kind);
        assertEquals(STRING, plan("{\"oneOf\":[{\"const\":\"a\"},{\"enum\":[\"b\",\"c\"]}]}").kind);
        assertEquals(ANY, plan("{\"anyOf\":[{\"type\":\"string\"},{\"minLength\":2}]}").kind);
        assertSame(ModelPlan.NULLABLE_STRING, plan("{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]}"));
        assertEquals(ANY, plan("{\"allOf\":[{\"type\":\"object\"},{\"type\":\"array\"}]}").kind);
        assertEquals(NUMBER, plan("{\"allOf\":[{\"type\":\"array\",\"items\":{\"type\":\"number\"}},"
                + "{\"items\":{\"type\":\"integer\"}}]}").item.kind);
    }

    @Test
    void mergesConjunctiveObjectPropertiesAndRetainsNestedUnconditionalTypes() {
        ModelPlan model = plan("{\"allOf\":[{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"type\":\"string\"},\"child\":{\"type\":\"object\","
                + "\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"integer\"}}}}},"
                + "{\"properties\":{\"name\":{\"minLength\":1},\"active\":{\"type\":\"boolean\"}}}]}");
        assertEquals(POJO, model.kind);
        assertEquals(STRING, model.properties.get("name").kind);
        assertEquals(BOOLEAN, model.properties.get("active").kind);
        ModelPlan child = model.properties.get("child");
        assertEquals(POJO, child.kind);
        assertEquals(NUMBER, child.properties.get("id").kind);
    }

    @Test
    void mergesClosedAlternativesWithoutSelectingABranch() {
        String left = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"name\":{\"type\":\"string\"}}}";
        String right = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"count\":{\"type\":\"integer\"}}}";
        for (String keyword : Arrays.asList("anyOf", "oneOf")) {
            ModelPlan model = plan("{\"" + keyword + "\":[" + left + "," + right + "]}");
            assertEquals(POJO, model.kind);
            assertEquals(STRING, model.properties.get("name").kind);
            assertEquals(NUMBER, model.properties.get("count").kind);
        }
        ModelPlan nullable = plan("{\"anyOf\":[" + left + ",{\"type\":\"object\"}]}");
        assertEquals(JOJO, nullable.kind);
        assertTrue(nullable.properties.isEmpty());
    }

    @Test
    void mergesOverlappingMembersButRetainsConflictingAndEqualityShapes() {
        ModelPlan different = plan("{\"oneOf\":[{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}},"
                + "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\"}}}]}");
        assertEquals(JOJO, different.kind);
        assertFalse(different.properties.containsKey("x"));
        ModelPlan nested = plan("{\"allOf\":[{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"object\","
                + "\"properties\":{\"a\":{\"type\":\"string\"}}}}},{\"properties\":{\"x\":{\"required\":[\"a\"]}}}]}");
        assertEquals(POJO, nested.kind);
        assertEquals(POJO, nested.properties.get("x").kind);
        assertEquals(STRING, nested.properties.get("x").properties.get("a").kind);
        ModelPlan equality = plan("{\"allOf\":[{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}}},"
                + "{\"const\":{}}]}");
        assertEquals(JOJO, equality.kind);
        assertTrue(equality.properties.isEmpty());
    }

    @Test
    void mergesStructuredAlternativesAtEveryDepth() {
        String a = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"name\":{\"const\":\"a\"},\"versions\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"enum\":[\"v1\"]}}}}";
        String b = a.replace("\"a\"", "\"b\"").replace("\"v1\"", "\"v2\"");
        for (String keyword : Arrays.asList("anyOf", "oneOf")) {
            ModelPlan list = plan("{\"type\":\"array\",\"items\":{\"" + keyword + "\":[" + a + "," + b + "]}}");
            assertEquals(LIST, list.kind);
            assertEquals(POJO, list.item.kind);
            assertEquals(STRING, list.item.properties.get("name").kind);
            ModelPlan versions = list.item.properties.get("versions");
            assertEquals(LIST, versions.kind);
            assertEquals(STRING, versions.item.kind);
        }
    }

    @Test
    void mergesConjunctiveArrayItemShapes() {
        ModelPlan list = plan("{\"allOf\":[{\"type\":\"array\",\"items\":{\"type\":\"object\","
                + "\"properties\":{\"a\":{\"type\":\"string\"}}}},{\"items\":{\"properties\":{\"b\":{\"type\":\"integer\"}}}}]}");
        assertEquals(LIST, list.kind);
        assertEquals(POJO, list.item.kind);
        assertEquals(STRING, list.item.properties.get("a").kind);
        assertEquals(NUMBER, list.item.properties.get("b").kind);
    }

    @Test
    void retainsDynamicStructuredMembersWhenAlternativeIsUnconstrained() {
        ModelPlan model = plan("{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"object\","
                + "\"properties\":{\"a\":{\"type\":\"string\"}}}}},{\"type\":\"object\"}]}");
        assertEquals(JOJO, model.kind);
        assertFalse(model.properties.containsKey("x"));
    }

    @Test
    void mergedChildCoverageRetainsPhysicalMembership() {
        ModelPlan model = plan("{\"type\":\"object\",\"properties\":{\"foo\":{\"type\":\"object\","
                + "\"properties\":{\"bar\":{\"type\":\"string\"}},\"unevaluatedProperties\":false},"
                + "\"name\":{\"type\":\"string\"}},\"anyOf\":[{\"properties\":{\"foo\":{"
                + "\"properties\":{\"faz\":{\"type\":\"string\"}}}}}]}");
        assertEquals(STRING, model.properties.get("name").kind);
        ModelPlan foo = model.properties.get("foo");
        assertEquals(JOJO, foo.kind);
        assertTrue(foo.properties.isEmpty());
    }

    @Test
    void retainsNamedObservationsAndExcludesImpossibleMembers() {
        ModelPlan meta = plan("{\"type\":\"object\",\"properties\":{\"additionalProperties\":false,"
                + "\"name\":{\"type\":\"string\"}}}");
        assertEquals(POJO, meta.kind);
        assertTrue(meta.skipUnobserved);
        assertTrue(meta.forbiddenMembers.contains("additionalProperties"));
        assertFalse(meta.properties.containsKey("additionalProperties"));

        ModelPlan dependency = plan("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},"
                + "\"mixed\":{\"type\":[\"string\",\"array\"]}},\"if\":{\"required\":[\"trigger\"]},"
                + "\"then\":{\"required\":[\"other\"]},\"dependentRequired\":{\"mixed\":[\"dep\"]}}");
        assertEquals(JOJO, dependency.kind);
        assertTrue(dependency.skipUnobserved);
        assertEquals(new java.util.HashSet<>(Arrays.asList("mixed", "trigger", "other", "dep")),
                dependency.dynamicMembers);
    }

    @Test
    void observingArbitraryNamesPreventsElisionAcrossApplicators() {
        String base = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},";
        for (String assertion : Arrays.asList("\"minProperties\":2", "\"maxProperties\":2",
                "\"propertyNames\":{\"minLength\":2}", "\"patternProperties\":{\"^x\":false}",
                "\"additionalProperties\":{\"type\":\"string\"}", "\"unevaluatedProperties\":false",
                "\"not\":{\"additionalProperties\":false}", "\"if\":{\"maxProperties\":1},\"then\":false",
                "\"anyOf\":[{\"additionalProperties\":false},{\"required\":[\"x\"]}]",
                "\"dependentSchemas\":{\"name\":{\"minProperties\":2}}")) {
            ModelPlan model = plan(base + assertion + "}");
            assertFalse(model.skipUnobserved, assertion);
        }
    }

    @Test
    void openPlatformAlternativesSharePojoWithoutBranchDispatch() {
        String left = "{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"a\"},"
                + "\"versions\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}}}";
        String right = left.replace("\"a\"", "\"b\"");
        ModelPlan model = plan("{\"anyOf\":[" + left + "," + right + "]}");
        assertEquals(POJO, model.kind);
        assertTrue(model.skipUnobserved);
        assertEquals(STRING, model.properties.get("name").kind);
        assertEquals(STRING, model.properties.get("versions").item.kind);
    }

    @Test
    void guardsASingleOptionalUnconstrainedMemberInAClosedPojo() {
        String base = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"name\":{\"type\":\"string\"},\"enabled\":{\"type\":\"boolean\"},"
                + "\"extra\":{\"description\":\"optional data\"}}";
        ModelPlan guarded = plan(base + ",\"if\":{\"properties\":{\"enabled\":{\"const\":false}}},"
                + "\"then\":{\"not\":{\"required\":[\"extra\"]}}}");
        assertEquals(POJO, guarded.kind);
        assertEquals(2, guarded.properties.size());
        assertEquals(java.util.Collections.singleton("extra"), guarded.replayMembers);
        assertFalse(guarded.skipUnobserved);

        ModelPlan required = plan(base + ",\"required\":[\"extra\"]}");
        assertEquals(JOJO, required.kind);
        assertTrue(required.replayMembers.isEmpty());

        ModelPlan union = plan(base.replace("{\"description\":\"optional data\"}", "{\"type\":[\"string\",\"array\"]}") + "}");
        assertEquals(JOJO, union.kind);
        assertTrue(union.replayMembers.isEmpty());

        ModelPlan nullable = plan(base.replace("{\"description\":\"optional data\"}", "{\"type\":[\"string\",\"null\"]}") + "}");
        assertEquals(JOJO, nullable.kind);
        assertTrue(nullable.replayMembers.isEmpty());

        ModelPlan sparse = plan(base.replace("\"enabled\":{\"type\":\"boolean\"},", "") + "}");
        assertEquals(JOJO, sparse.kind);
        assertTrue(sparse.replayMembers.isEmpty());

        ModelPlan coverage = plan(base + ",\"unevaluatedProperties\":false}");
        assertEquals(JOJO, coverage.kind);
        assertTrue(coverage.replayMembers.isEmpty());
    }

    @Test
    void homogeneousDictionaryValuesUseOrdinaryGenericMaps() {
        ModelPlan map = plan("{\"type\":\"object\",\"additionalProperties\":{"
                + "\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}");
        assertEquals(MAP, map.kind);
        assertEquals(POJO, map.item.kind);
        assertEquals(STRING, map.item.properties.get("id").kind);
        ModelPlan nullable = plan("{\"type\":[\"object\",\"null\"],\"additionalProperties\":"
                + "{\"type\":[\"string\",\"null\"]}}");
        assertEquals(MAP, nullable.kind);
        assertTrue(nullable.nullable);
        assertTrue(nullable.item.nullable);
        String pattern = "{\"type\":\"object\",\"patternProperties\":{\"^x\":{\"type\":\"string\"}}";
        assertEquals(MAP, plan(pattern + ",\"additionalProperties\":false}").kind);
        assertEquals(JOJO, plan(pattern + "}").kind);
        assertEquals(JOJO, plan("{\"type\":\"object\",\"additionalProperties\":"
                + "{\"type\":[\"string\",\"integer\"]}}").kind);
        assertEquals(JOJO, plan("{\"type\":\"object\",\"patternProperties\":"
                + "{\"^x\":{\"type\":\"string\"},\"^y\":true},\"additionalProperties\":false}").kind);
    }

    @Test
    void closedExtensionObjectsAndDictionariesUseOrdinaryShapes() {
        String extension = "\"$defs\":{\"ext\":{\"patternProperties\":{\"^x-\":true}}},"
                + "\"$ref\":\"#/$defs/ext\",\"unevaluatedProperties\":false";
        ModelPlan object = plan("{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}},"
                + extension + "}");
        assertEquals(POJO, object.kind);
        assertEquals(java.util.Collections.singleton("x-"), object.ignoredPrefixes);
        String base = "{\"type\":\"object\",\"patternProperties\":{\"^/\":{\"type\":\"object\","
                + "\"properties\":{\"id\":{\"type\":\"string\"}}}},";
        ModelPlan map = plan(base + extension + "}");
        assertEquals(MAP, map.kind);
        assertEquals(POJO, map.item.kind);
        assertEquals(java.util.Collections.singleton("x-"), map.ignoredPrefixes);
        // Any extra observer, overlapping pattern or explicit extension name
        // disables the elision proof.
        for (String observer : Arrays.asList("\"minProperties\":1", "\"required\":[\"x-a\"]",
                "\"propertyNames\":{\"minLength\":2}", "\"additionalProperties\":true",
                "\"not\":{\"required\":[\"x-a\"]}")) {
            ModelPlan guarded = plan(base + extension + "," + observer + "}");
            assertTrue(guarded.ignoredPrefixes.isEmpty(), observer);
        }
        assertTrue(plan((base + extension + "}").replace("^x-", "^/x")).ignoredPrefixes.isEmpty());
        assertTrue(plan("{\"type\":\"object\",\"properties\":{\"x-a\":{\"type\":\"string\"}},"
                + extension + "}").ignoredPrefixes.isEmpty());
        assertTrue(plan((base + extension + "}").replace("^x-", "^x.*")).ignoredPrefixes.isEmpty());
        assertTrue(plan((base + extension + "}").replace("\"unevaluatedProperties\":false",
                "\"unevaluatedProperties\":true")).ignoredPrefixes.isEmpty());
    }

    @Test
    void guardedHomogeneousDictionaryElidesOnlyUnobservableExtensions() {
        String pattern = "^[1-5](?:[0-9]{2}|XX)$";
        String base = "{\"type\":\"object\",\"properties\":{\"default\":{\"$ref\":\"#/$defs/entry\"}},"
                + "\"patternProperties\":{\"" + pattern + "\":{\"$ref\":\"#/$defs/entry\"}},"
                + "\"$ref\":\"#/$defs/ext\",\"unevaluatedProperties\":false,"
                + "\"$defs\":{\"ext\":{\"patternProperties\":{\"^x-\":true}},"
                + "\"entry\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}";
        String guard = ",\"if\":{\"patternProperties\":{\"" + pattern + "\":false}},"
                + "\"then\":{\"required\":[\"default\"]}";
        String schema = base + guard + ",\"minProperties\":1}";
        ModelPlan model = plan(schema);
        assertEquals(MAP, model.kind);
        assertEquals(POJO, model.item.kind);
        assertEquals(java.util.Collections.singleton("x-"), model.ignoredPrefixes);
        for (String rejected : Arrays.asList(base + ",\"minProperties\":1}",
                schema.replace("\"minProperties\":1", "\"minProperties\":2"),
                schema.replace("\"minProperties\":1", "\"maxProperties\":10"),
                schema.replace("^x-", "^2"),
                schema.replace(guard, guard.replace(pattern, "^x-")),
                schema.replace("\"default\":{\"$ref\":\"#/$defs/entry\"}", "\"default\":{\"type\":\"string\"}"),
                schema.replace("\"required\":[\"default\"]", "\"required\":[\"x-required\"]"),
                schema.replace("\"then\":", "\"else\":{},\"then\":"),
                schema.replace(":false}},\"then\"", ":false},\"required\":[\"default\"]},\"then\""))) {
            assertTrue(plan(rejected).ignoredPrefixes.isEmpty(), rejected);
        }

        assertTrue(ModelExtensions.disjoint("^[1-5](?:[0-9]{2}|XX)$", "x-"));
        assertFalse(ModelExtensions.disjoint("^[1-5](?:[0-9]{2}|XX)$", "2"));
        assertFalse(ModelExtensions.disjoint("^[1-5]|x-", "x-"));
        assertFalse(ModelExtensions.disjoint("^[1-5]?x-", "x-"));
        assertFalse(ModelExtensions.disjoint("^[1-5]{0,2}x-", "x-"));
        assertFalse(ModelExtensions.disjoint("^[^1-5]x-", "x-"));
        assertFalse(ModelExtensions.disjoint("^[1-5](?i)x-", "x-"));
    }

    @Test
    void exhaustiveConditionalArmsReuseOrdinaryObjectShapes() {
        String left = "{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"id\":{\"type\":\"string\"}}}";
        String right = "{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"count\":{\"type\":\"integer\"}}}";
        String conditional = "{\"if\":{\"required\":[\"id\"]},\"then\":" + left + ",\"else\":" + right + "}";
        ModelPlan list = plan("{\"type\":\"array\",\"items\":" + conditional + "}");
        assertEquals(POJO, list.item.kind);
        assertEquals(STRING, list.item.properties.get("id").kind);
        assertEquals(NUMBER, list.item.properties.get("count").kind);
        assertEquals(ANY, plan("{\"if\":{\"required\":[\"id\"]},\"then\":" + left + "}").kind);
        assertEquals(ANY, plan("{\"if\":true,\"then\":" + left + ",\"else\":{\"type\":\"string\"}}").kind);

        // The false arm cannot contain the exact required trigger. It may
        // still contain arbitrary values for any other name.
        ModelPlan open = plan(conditional.replace(right, "{\"type\":\"object\"}"));
        assertEquals(JOJO, open.kind);
        assertEquals(STRING, open.properties.get("id").kind);
        ModelPlan ambiguous = plan(conditional.replace(right, "{\"type\":\"object\"}")
                .replace("\"required\":[\"id\"]", "\"required\":[\"id\",\"other\"]"));
        assertEquals(JOJO, ambiguous.kind);
        assertFalse(ambiguous.properties.containsKey("id"));
    }

    @Test
    void presenceGuardProjectsStructuredTriggerOnly() {
        String schema = "{\"type\":\"object\",\"if\":{\"type\":\"object\",\"required\":[\"ref\"]},"
                + "\"then\":{\"properties\":{\"ref\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}},"
                + "\"extra\":{\"type\":\"string\"}}},\"else\":{\"properties\":{\"count\":{\"type\":\"integer\"}}}}";
        ModelPlan model = plan(schema);
        assertEquals(JOJO, model.kind);
        assertEquals(POJO, model.properties.get("ref").kind);
        assertEquals(STRING, model.properties.get("ref").properties.get("id").kind);
        assertFalse(model.properties.containsKey("extra"));
        assertFalse(model.properties.containsKey("count"));
        ModelPlan ambiguous = plan(schema.replace("\"required\":[\"ref\"]", "\"required\":[\"ref\",\"other\"]"));
        assertFalse(ambiguous.properties.containsKey("ref"));
    }

    @Test
    void homogeneousNamedAndPatternMembersShareTypedMap() {
        String ref = "{\"$ref\":\"#/$defs/item\"}";
        String base = "{\"type\":\"object\",\"$defs\":{\"item\":{\"type\":\"object\","
                + "\"properties\":{\"id\":{\"type\":\"string\"}}}},\"properties\":{\"default\":" + ref
                + "},\"patternProperties\":{\"^a\":" + ref + ",\"^b\":" + ref + "},";
        ModelPlan closed = plan(base + "\"additionalProperties\":false}");
        assertEquals(MAP, closed.kind);
        assertEquals(POJO, closed.item.kind);
        assertEquals(STRING, closed.item.properties.get("id").kind);
        assertEquals(MAP, plan(base + "\"additionalProperties\":" + ref + "}").kind);
        assertEquals(JOJO, plan(base + "\"additionalProperties\":true}").kind);
        assertEquals(JOJO, plan((base + "\"additionalProperties\":false}")
                .replace("\"^b\":" + ref, "\"^b\":{\"type\":\"integer\"}")).kind);
    }

    @Test
    void nameOnlyPatternsComposeWithNamedDictionaryShapes() {
        String dictionary = "{\"type\":\"object\",\"additionalProperties\":"
                + "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}";
        ModelPlan model = plan("{\"type\":\"object\",\"properties\":{\"first\":" + dictionary
                + ",\"second\":" + dictionary + "},\"patternProperties\":{"
                + "\"^(first|second)$\":{\"propertyNames\":{\"minLength\":2}}}}");
        for (String name : Arrays.asList("first", "second")) {
            ModelPlan member = model.properties.get(name);
            assertEquals(MAP, member.kind);
            assertEquals(POJO, member.item.kind);
            assertEquals(STRING, member.item.properties.get("id").kind);
        }
        assertEquals(MAP, plan("{\"allOf\":[" + dictionary
                + ",{\"propertyNames\":{\"minLength\":2}}]}").kind);
        assertNull(ModelExtensions.literalMatch("^first.*$", "first"));
        assertEquals(Boolean.FALSE, ModelExtensions.literalMatch("^(first|second)$", "third"));
    }

}
