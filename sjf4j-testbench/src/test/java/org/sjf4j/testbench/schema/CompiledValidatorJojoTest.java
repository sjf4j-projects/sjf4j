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
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

public class CompiledValidatorJojoTest {
    static final String SCHEMA = "{\"type\":\"object\",\"properties\":{"
            + "\"name\":{\"type\":\"string\",\"minLength\":2},"
            + "\"when\":{\"type\":\"integer\",\"minimum\":1000},"
            + "\"extra\":{\"type\":\"string\"}},\"additionalProperties\":false}";
    static final String REQUIRED = "{\"required\":[\"name\",\"extra\"]}";

    public static final class Model extends JsonObject {
        private String name = "ok";
        public String getName() { return name; }
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = Instant.ofEpochMilli(2000);
    }

    public static class Open extends JsonObject {
        public String name = "ok";
    }

    public static final class Sub extends Open {
        public int count = 1;
    }

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(SCHEMA) boolean valid(Model value);
        @ValidJsonSchema(SCHEMA) boolean dynamic(Object value);
        @ValidJsonSchema(SCHEMA) void require(Model value);
        @ValidJsonSchema(SCHEMA) boolean optional(Optional<Model> value);
        @ValidJsonSchema(REQUIRED) boolean required(Model value);
        @ValidJsonSchema("{\"properties\":{\"count\":{\"type\":\"string\"}}}") boolean open(Open value);
    }

    @Test
    void declaredAndDynamicPropertiesMatchRuntime() {
        Checks v = CompiledInstances.create(Checks.class);
        SchemaPlan plan = JsonSchema.fromJson(SCHEMA).formulate();
        Model model = new Model();
        assertTrue(v.valid(model));
        assertFalse(v.required(model));
        assertTrue(v.optional(Optional.of(model)));
        assertFalse(v.optional(Optional.empty()));
        model.put("extra", "yes");
        assertTrue(v.required(model));
        assertEquals(plan.isValid(model), v.valid(model));
        model.put("extra", null);
        assertFalse(v.valid(model));
        assertTrue(v.required(model));
        model.remove("extra");
        model.when = Instant.ofEpochMilli(1);
        assertFalse(v.valid(model));
        assertEquals(v.dynamic(model), v.valid(model));
        model.when = Instant.ofEpochMilli(2000);
        model.name = null;
        assertTrue(v.valid(model));
        assertEquals(plan.isValid(model), v.dynamic(model));
        assertDoesNotThrow(() -> v.require(model));
        model.name = "x";
        ValidationException ex = assertThrows(ValidationException.class, () -> v.require(model));
        assertEquals("/name", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
        model.name = "ok";
        model.put("other", 1);
        assertFalse(v.valid(model));
        assertEquals(plan.isValid(model), v.valid(model));
        assertFalse(v.valid(null));
        assertTrue(v.open(new Open()));
        assertFalse(v.open(new Sub()));
    }
}
