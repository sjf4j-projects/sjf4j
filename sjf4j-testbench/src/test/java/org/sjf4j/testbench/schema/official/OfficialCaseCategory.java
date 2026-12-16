package org.sjf4j.testbench.schema.official;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Coarse categories for official Validation Suite files.
 * Future upstream files are included as OTHER without requiring code changes.
 */
final class OfficialCaseCategory {
    enum Category {
        BASIC, SCALAR, OBJECT, ARRAY, APPLICATOR, REFERENCE, OTHER
    }

    private static final Map<String, Category> FILES = new LinkedHashMap<>();

    static {
        register(Category.BASIC, "boolean_schema", "type", "enum", "const",
                "default", "content", "format", "vocabulary", "defs");
        register(Category.SCALAR, "minLength", "maxLength", "pattern",
                "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf");
        register(Category.OBJECT, "properties", "required", "minProperties", "maxProperties",
                "additionalProperties", "dependentRequired", "dependentSchemas",
                "patternProperties", "propertyNames");
        register(Category.ARRAY, "items", "prefixItems", "minItems", "maxItems",
                "uniqueItems", "contains", "minContains", "maxContains", "unevaluatedItems");
        register(Category.APPLICATOR, "allOf", "anyOf", "oneOf", "not",
                "if-then-else", "unevaluatedProperties");
        register(Category.REFERENCE, "ref", "refRemote", "anchor",
                "dynamicRef", "infinite-loop-detection");
    }

    private OfficialCaseCategory() {}

    private static void register(Category category, String... stems) {
        for (String stem : stems) {
            String file = stem + ".json";
            if (FILES.putIfAbsent(file, category) != null) {
                throw new IllegalStateException("Duplicate official file classification: " + file);
            }
        }
    }

    static Category category(String file) {
        int separator = file.lastIndexOf('/');
        String name = separator < 0 ? file : file.substring(separator + 1);
        return FILES.getOrDefault(name, Category.OTHER);
    }

}
