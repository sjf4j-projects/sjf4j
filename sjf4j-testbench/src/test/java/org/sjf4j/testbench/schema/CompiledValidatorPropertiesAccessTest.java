package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.ValidationException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorPropertiesAccessTest {
    static final String PROPERTIES = "{\"properties\":{\"when\":{\"type\":\"integer\",\"minimum\":1000},"
            + "\"name\":{\"type\":\"string\"},\"ignored\":true}}";

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(PROPERTIES) boolean dynamic(Object value);
        @ValidJsonSchema(PROPERTIES) boolean typedMap(Map<String, Object> value);
        @ValidJsonSchema(PROPERTIES) boolean typedObject(JsonObject value);
        @ValidJsonSchema(PROPERTIES) boolean typedPojo(Bean value);
        @ValidJsonSchema(PROPERTIES) void require(Object value);
    }

    public static final class Bean {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = Instant.ofEpochMilli(2000);
        public String name = "ok";
        private int reads;

        public String getIgnored() { reads++; return "ignored"; }
    }

    @Test
    void dynamicPojoRetainsDeclaredCodecAndSkipsTrivialProperties() {
        Checks checks = CompiledInstances.create(Checks.class);
        SchemaPlan plan = JsonSchema.fromJson(PROPERTIES).formulate();
        Bean bean = new Bean();
        assertTrue(checks.dynamic(bean));
        assertTrue(checks.typedPojo(bean));
        assertTrue(checks.dynamic(Optional.of(bean)));
        assertEquals(0, bean.reads);
        assertEquals(plan.isValid(bean), checks.dynamic(bean));
        bean.when = Instant.ofEpochMilli(500);
        assertFalse(checks.dynamic(bean));
        assertFalse(checks.typedPojo(bean));
        bean.when = null;
        assertTrue(checks.dynamic(bean));
        assertTrue(checks.typedPojo(bean));
        bean.when = Instant.ofEpochMilli(2000);
        bean.name = null;
        assertTrue(checks.dynamic(bean));
        assertTrue(checks.typedPojo(bean));
        assertDoesNotThrow(() -> checks.require(bean));
        ValidationException ex = assertThrows(ValidationException.class,
                () -> checks.require(java.util.Collections.singletonMap("name", null)));
        assertEquals("/name", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
    }

    @Test
    void missingAndPresentNullAreDifferentForOptionalProperties() {
        Checks checks = CompiledInstances.create(Checks.class);
        Map<String, Object> map = new LinkedHashMap<>();
        JsonObject object = new JsonObject();
        assertTrue(checks.dynamic(map));
        assertTrue(checks.typedMap(map));
        assertTrue(checks.typedObject(object));
        map.put("name", null);
        object.put("name", null);
        assertFalse(checks.dynamic(map));
        assertFalse(checks.typedMap(map));
        assertFalse(checks.typedObject(object));
        map.put("name", Optional.of("ok"));
        object.put("name", Optional.of("ok"));
        assertTrue(checks.dynamic(map));
        assertTrue(checks.typedMap(map));
        assertTrue(checks.typedObject(object));
    }
}
