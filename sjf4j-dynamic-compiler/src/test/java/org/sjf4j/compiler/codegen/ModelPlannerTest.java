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
    void openOrPatternPropertiesUseJojo() {
        String prefix = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}";
        for (String suffix : Arrays.asList("}", ",\"additionalProperties\":true}",
                ",\"additionalProperties\":{\"type\":\"integer\"}}",
                ",\"additionalProperties\":false,\"patternProperties\":{\"^x\":{\"type\":\"boolean\"}}}")) {
            ModelPlan model = plan(prefix + suffix);
            assertEquals(JOJO, model.kind);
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
        assertEquals(ANY, plan("{\"$defs\":{\"s\":{\"type\":\"string\"}},\"$ref\":\"#/$defs/s\"}").kind);
        ModelPlan tuple = plan("{\"type\":\"array\",\"prefixItems\":[{\"type\":\"string\"}],"
                + "\"items\":{\"type\":\"integer\"}}");
        assertEquals(LIST, tuple.kind);
        assertEquals(ANY, tuple.item.kind);
        assertEquals(ANY, plan("{\"type\":\"array\"}").item.kind);
        ModelPlan composite = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"allOf\":[{\"required\":[\"name\"]}]}");
        assertEquals(JOJO, composite.kind);
        assertTrue(composite.properties.isEmpty());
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
        assertEquals(ANY, pattern.properties.get("nested").kind);
    }
}
