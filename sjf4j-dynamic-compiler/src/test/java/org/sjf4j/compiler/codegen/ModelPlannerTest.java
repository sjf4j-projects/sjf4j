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
    void onlyRequiredNonNullableMembersBecomePojoFields() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"id\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\"},\"name\":{\"type\":\"string\"},"
                + "\"nullable\":{\"type\":[\"string\",\"null\"]}}}");
        assertEquals(JOJO, model.kind);
        assertEquals(Arrays.asList("id"), new ArrayList<>(model.properties.keySet()));
        assertEquals(STRING, model.properties.get("id").kind);
    }

    @Test
    void requiredNullableMembersRemainDynamicToPreservePresence() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"value\"],\"properties\":{"
                + "\"value\":{\"type\":[\"string\",\"null\"]}}}");
        assertEquals(JOJO, model.kind);
        assertTrue(model.properties.isEmpty());
    }

    @Test
    void allOfUnionsRequiredNamesWhileAlternativesRequireEveryBranch() {
        ModelPlan allOf = plan("{\"type\":\"object\",\"allOf\":["
                + "{\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"string\"}}},"
                + "{\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}]}");
        assertEquals(Arrays.asList("id", "name"), new ArrayList<>(allOf.properties.keySet()));

        ModelPlan anyOf = plan("{\"anyOf\":["
                + "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"string\"}}},"
                + "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}]}");
        assertTrue(anyOf.properties.isEmpty());
    }

    @Test
    void nestedObjectsChooseRepresentationIndependently() {
        ModelPlan model = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"child\"],\"properties\":{"
                + "\"child\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"id\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\"},\"label\":{\"type\":\"string\"}}}}}");
        assertEquals(POJO, model.kind);
        ModelPlan child = model.properties.get("child");
        assertEquals(JOJO, child.kind);
        assertEquals(STRING, child.properties.get("id").kind);
    }

    @Test
    void openObjectsAndNullableRootsRetainDynamicShape() {
        ModelPlan open = plan("{\"type\":[\"object\",\"null\"],\"properties\":{"
                + "\"name\":{\"type\":\"string\"}}}");
        assertEquals(JOJO, open.kind);
        assertTrue(open.nullable);
        assertTrue(open.properties.isEmpty());

        ModelPlan closed = plan("{\"type\":[\"object\",\"null\"],\"additionalProperties\":false,"
                + "\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"string\"}}}");
        assertEquals(POJO, closed.kind);
        assertTrue(closed.nullable);
        assertEquals(STRING, closed.properties.get("id").kind);
    }

    @Test
    void nullableScalarsAndListsRetainTheirJsonShapes() {
        assertSame(ModelPlan.NULLABLE_STRING, plan("{\"type\":[\"string\",\"null\"]}"));
        assertSame(ModelPlan.NULLABLE_BOOLEAN, plan("{\"type\":[\"boolean\",\"null\"]}"));
        assertSame(ModelPlan.NULLABLE_NUMBER, plan("{\"type\":[\"integer\",\"null\"]}"));
        ModelPlan list = plan("{\"type\":[\"array\",\"null\"],\"items\":{\"type\":[\"number\",\"null\"]}}");
        assertEquals(LIST, list.kind);
        assertTrue(list.nullable);
        assertSame(ModelPlan.NULLABLE_NUMBER, list.item);
    }

    @Test
    void recursiveRequiredObjectsReuseTheirModelNodes() {
        ModelPlan model = plan("{\"$ref\":\"#/$defs/node\",\"$defs\":{"
                + "\"node\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"id\",\"next\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\"},\"next\":{\"$ref\":\"#/$defs/node\"}}}}}");
        assertEquals(JOJO, model.kind);
        assertEquals(STRING, model.properties.get("id").kind);
        assertFalse(model.properties.containsKey("next"));
    }

    @Test
    void uncertainShapesRemainDynamicOrRaw() {
        assertEquals(ANY, plan("true").kind);
        assertEquals(ANY, plan("false").kind);
        assertEquals(ANY, plan("{\"type\":[\"string\",\"integer\"]}").kind);
        ModelPlan tuple = plan("{\"type\":\"array\",\"prefixItems\":[{\"type\":\"string\"}],"
                + "\"items\":{\"type\":\"integer\"}}");
        assertEquals(LIST, tuple.kind);
        assertEquals(ANY, tuple.item.kind);
        ModelPlan equality = plan("{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"a\":{\"type\":\"string\"}},\"const\":{}}");
        assertEquals(JOJO, equality.kind);
        assertTrue(equality.properties.isEmpty());
    }
}
