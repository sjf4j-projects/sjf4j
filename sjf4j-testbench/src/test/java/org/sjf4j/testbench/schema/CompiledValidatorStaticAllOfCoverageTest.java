package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Success-path static coverage is projected without runtime evaluated-location state. */
class CompiledValidatorStaticAllOfCoverageTest {
    private static final String PROPERTIES = """
            {"properties":{"foo":{"type":"string"}},
             "allOf":[{"properties":{"bar":{"type":"string"}}}],
             "unevaluatedProperties":false}
            """;
    private static final String PATTERNS = """
            {"properties":{"foo":{"type":"string"}},
             "allOf":[{"patternProperties":{"^bar":{"type":"string"}}}],
             "unevaluatedProperties":false}
            """;
    private static final String ALL_PROPERTIES = """
            {"properties":{"foo":{"type":"string"}},
             "allOf":[{"additionalProperties":true}],
             "unevaluatedProperties":false}
            """;
    private static final String PREFIX = """
            {"prefixItems":[{"type":"string"}],
             "allOf":[{"prefixItems":[true,{"type":"number"}]}],
             "unevaluatedItems":false}
            """;
    private static final String ALL_ITEMS = """
            {"allOf":[{"prefixItems":[{"type":"string"}],"items":true}],
             "unevaluatedItems":false}
            """;

    private static final String SCHEMA_PROPERTIES = """
            {"allOf":[{"properties":{"foo":{"type":"string"}},
                       "additionalProperties":{"type":"number"}}],
             "unevaluatedProperties":false}
            """;
    private static final String SCHEMA_ITEMS = """
            {"allOf":[{"prefixItems":[{"type":"string"}],"items":{"type":"number"}}],
             "unevaluatedItems":false}
            """;
    private static final String REJECT_EXTRA = """
            {"allOf":[{"properties":{"foo":true},"additionalProperties":false}],
             "unevaluatedProperties":false}
            """;
    private static final String NO_COVERAGE = """
            {"properties":{"foo":true},
             "allOf":[{"required":["foo"]},{"minProperties":1}],
             "unevaluatedProperties":false}
            """;
    private static final String FALSE_BRANCH = """
            {"allOf":[false,{"additionalProperties":true}],"unevaluatedProperties":false}
            """;
    private static final String LEGACY_PREFIX = """
            {"$schema":"https://json-schema.org/draft/2019-09/schema",
             "items":[{"type":"string"}],
             "allOf":[{"items":[true,{"type":"number"}]}],
             "unevaluatedItems":false}
            """;
    private static final String LEGACY_ALL = """
            {"$schema":"https://json-schema.org/draft/2019-09/schema",
             "allOf":[{"items":[{"type":"string"}],"additionalItems":true}],
             "unevaluatedItems":false}
            """;
    private static final String IGNORED_ADDITIONAL = """
            {"$schema":"https://json-schema.org/draft/2019-09/schema",
             "allOf":[{"additionalItems":{"type":"number"}}],
             "unevaluatedItems":{"type":"string"}}
            """;

    private static final String RECURSIVE_PROPERTIES = """
            {"properties":{"root":true},
             "$defs":{"shared":{"properties":{"a":{"type":"integer"}}}},
             "$ref":"#/$defs/shared",
             "allOf":[{"allOf":[{"$ref":"#/$defs/shared"},
                                {"properties":{"child":{"properties":{"hidden":true}}}},
                                {"patternProperties":{"^x":{"type":"string"}}}]}],
             "unevaluatedProperties":false}
            """;
    private static final String RECURSIVE_PREFIX = """
            {"prefixItems":[{"type":"string"}],
             "$defs":{"second":{"prefixItems":[true,{"type":"integer"}]}},
             "$ref":"#/$defs/second",
             "allOf":[{"allOf":[{"$ref":"#/$defs/second"},
                                {"prefixItems":[true,true,{"type":"boolean"}]}]}],
             "unevaluatedItems":false}
            """;
    private static final String REFERENCED_ALL = """
            {"$id":"https://example.test/coverage/root.json",
             "$defs":{"target":{"$id":"target.json","additionalProperties":{"type":"integer"}}},
             "$ref":"target.json","unevaluatedProperties":false}
            """;
    private static final String REFERENCED_NONE = """
            {"$defs":{"target":true},"$ref":"#/$defs/target","unevaluatedProperties":false}
            """;

    @CompiledValidator(fallback = false)
    public interface Direct {
        @ValidJsonSchema(PROPERTIES) boolean properties(Object node);
        @ValidJsonSchema(PATTERNS) boolean patterns(Object node);
        @ValidJsonSchema(ALL_PROPERTIES) boolean allProperties(Object node);
        @ValidJsonSchema(PREFIX) boolean prefix(Object node);
        @ValidJsonSchema(ALL_ITEMS) boolean allItems(Object node);
        @ValidJsonSchema(SCHEMA_PROPERTIES) boolean schemaProperties(Object node);
        @ValidJsonSchema(SCHEMA_ITEMS) boolean schemaItems(Object node);
        @ValidJsonSchema(REJECT_EXTRA) boolean rejectExtra(Object node);
        @ValidJsonSchema(NO_COVERAGE) boolean noCoverage(Object node);
        @ValidJsonSchema(FALSE_BRANCH) boolean falseBranch(Object node);
        @ValidJsonSchema(LEGACY_PREFIX) boolean legacyPrefix(Object node);
        @ValidJsonSchema(LEGACY_ALL) boolean legacyAll(Object node);
        @ValidJsonSchema(IGNORED_ADDITIONAL) boolean ignoredAdditional(Object node);
        @ValidJsonSchema(RECURSIVE_PROPERTIES) boolean recursiveProperties(Object node);
        @ValidJsonSchema(RECURSIVE_PREFIX) boolean recursivePrefix(Object node);
        @ValidJsonSchema(REFERENCED_ALL) boolean referencedAll(Object node);
        @ValidJsonSchema(REFERENCED_NONE) boolean referencedNone(Object node);
    }

    @Test
    void staticPropertyAndPatternCoverageMatchesRuntime() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan props = JsonSchema.fromJson(PROPERTIES).formulate();
        SchemaPlan patterns = JsonSchema.fromJson(PATTERNS).formulate();
        SchemaPlan all = JsonSchema.fromJson(ALL_PROPERTIES).formulate();
        for (Object node : Arrays.asList(null, true, 42, List.of("not an object"),
                Map.of(), Map.of("foo", "ok"), Map.of("bar", "ok"),
                Map.of("bar", 3), Map.of("foobar", "ok"),
                Map.of("foo", "ok", "bar", "ok"),
                Map.of("foo", "ok", "bar1", "ok"),
                Map.of("foo", "ok", "bar1", 4),
                Map.of("foo", "ok", "extra", true),
                Map.of("foo", 3, "bar", "ok"))) {
            assertEquals(props.isValid(node), direct.properties(node), String.valueOf(node));
            assertEquals(patterns.isValid(node), direct.patterns(node), String.valueOf(node));
            assertEquals(all.isValid(node), direct.allProperties(node), String.valueOf(node));
        }
    }

    @Test
    void staticIndexCoverageMatchesRuntime() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan prefix = JsonSchema.fromJson(PREFIX).formulate();
        SchemaPlan allItems = JsonSchema.fromJson(ALL_ITEMS).formulate();
        for (Object node : Arrays.asList(null, 1, Map.of(), List.of(), List.of("foo"),
                List.of(2), List.of("foo", 2), List.of("foo", 2.5),
                List.of("foo", "bad"), List.of("foo", 2, "extra"),
                List.of("foo", 2, 3), List.of("foo", 2, 3, 4),
                List.of("bad", 1))) {
            assertEquals(prefix.isValid(node), direct.prefix(node), String.valueOf(node));
            assertEquals(allItems.isValid(node), direct.allItems(node), String.valueOf(node));
        }
    }

    @Test
    void fullCoverageDoesNotEraseBranchAssertions() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan properties = JsonSchema.fromJson(SCHEMA_PROPERTIES).formulate();
        SchemaPlan items = JsonSchema.fromJson(SCHEMA_ITEMS).formulate();
        SchemaPlan reject = JsonSchema.fromJson(REJECT_EXTRA).formulate();
        SchemaPlan none = JsonSchema.fromJson(NO_COVERAGE).formulate();
        for (Object node : Arrays.asList(null, 1, List.of(), Map.of(),
                Map.of("foo", "ok"), Map.of("foo", "ok", "extra", 1),
                Map.of("foo", "ok", "extra", "bad"), Map.of("foo", 1),
                Map.of("extra", 1))) {
            assertEquals(properties.isValid(node), direct.schemaProperties(node), String.valueOf(node));
            assertEquals(reject.isValid(node), direct.rejectExtra(node), String.valueOf(node));
            assertEquals(none.isValid(node), direct.noCoverage(node), String.valueOf(node));
            assertEquals(false, direct.falseBranch(node), String.valueOf(node));
        }
        for (Object node : Arrays.asList(null, 1, Map.of(), List.of(),
                List.of("ok"), List.of("ok", 1, 2), List.of("ok", "bad"), List.of(1))) {
            assertEquals(items.isValid(node), direct.schemaItems(node), String.valueOf(node));
        }
        assertEquals(true, direct.schemaProperties(Map.of("foo", "ok", "extra", 1)));
        assertEquals(false, direct.schemaProperties(Map.of("foo", "ok", "extra", "bad")));
        assertEquals(true, direct.schemaItems(List.of("ok", 1)));
        assertEquals(false, direct.schemaItems(List.of("ok", "bad")));
        assertEquals(false, direct.rejectExtra(Map.of("extra", 1)));
        assertEquals(false, direct.noCoverage(Map.of("foo", true, "extra", true)));
    }

    @Test
    void legacyTupleCoverageUsesNormalizedEvaluator() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan prefix = JsonSchema.fromJson(LEGACY_PREFIX).formulate();
        SchemaPlan all = JsonSchema.fromJson(LEGACY_ALL).formulate();
        SchemaPlan ignored = JsonSchema.fromJson(IGNORED_ADDITIONAL).formulate();
        for (Object node : Arrays.asList(null, 1, Map.of(), List.of(),
                List.of("ok"), List.of("ok", 1), List.of("ok", 1, 2),
                List.of("ok", "ok"), List.of(1))) {
            assertEquals(prefix.isValid(node), direct.legacyPrefix(node), String.valueOf(node));
            assertEquals(all.isValid(node), direct.legacyAll(node), String.valueOf(node));
            assertEquals(ignored.isValid(node), direct.ignoredAdditional(node), String.valueOf(node));
        }
        assertEquals(true, direct.legacyPrefix(List.of("ok", 1)));
        assertEquals(false, direct.legacyPrefix(List.of("ok", 1, 2)));
        assertEquals(true, direct.legacyAll(List.of("ok", 1, 2)));
        assertEquals(true, direct.ignoredAdditional(List.of("ok", "ok")));
        assertEquals(false, direct.ignoredAdditional(List.of(1)));
    }

    @Test
    void sameInstanceCoverageUnionsNestedAllOfAndSharedReferences() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan properties = JsonSchema.fromJson(RECURSIVE_PROPERTIES).formulate();
        SchemaPlan prefix = JsonSchema.fromJson(RECURSIVE_PREFIX).formulate();
        Map<String, Object> accepted = Map.of("root", true, "a", 1,
                "child", Map.of("hidden", true), "x1", "ok");
        for (Object node : Arrays.asList(null, true, List.of(), Map.of(), accepted,
                Map.of("a", "bad"), Map.of("hidden", true), Map.of("x1", 1),
                Map.of("a", 1, "unknown", true))) {
            assertEquals(properties.isValid(node), direct.recursiveProperties(node), String.valueOf(node));
        }
        assertEquals(true, direct.recursiveProperties(accepted));
        // A child instance's property coverage cannot escape to the parent.
        assertEquals(false, direct.recursiveProperties(Map.of("hidden", true)));
        for (Object node : Arrays.asList(null, true, Map.of(), List.of(), List.of("ok"),
                List.of("ok", 1), List.of("ok", 1, true), List.of("ok", 1, true, 4),
                List.of("ok", "bad", true), List.of("ok", 1, 3), List.of(1, 2, true))) {
            assertEquals(prefix.isValid(node), direct.recursivePrefix(node), String.valueOf(node));
        }
        assertEquals(true, direct.recursivePrefix(List.of("ok", 1, true)));
        assertEquals(false, direct.recursivePrefix(List.of("ok", 1, true, 4)));
    }

    @Test
    void referencedFullAndEmptyCoveragePreserveAssertions() {
        Direct direct = CompiledInstances.create(Direct.class);
        SchemaPlan all = JsonSchema.fromJson(REFERENCED_ALL).formulate();
        SchemaPlan none = JsonSchema.fromJson(REFERENCED_NONE).formulate();
        for (Object node : Arrays.asList(null, true, List.of(), Map.of(),
                Map.of("a", 1), Map.of("a", "bad"))) {
            assertEquals(all.isValid(node), direct.referencedAll(node), String.valueOf(node));
            assertEquals(none.isValid(node), direct.referencedNone(node), String.valueOf(node));
        }
        assertEquals(true, direct.referencedAll(Map.of("a", 1)));
        assertEquals(false, direct.referencedAll(Map.of("a", "bad")));
        assertEquals(false, direct.referencedNone(Map.of("a", 1)));
    }
}
