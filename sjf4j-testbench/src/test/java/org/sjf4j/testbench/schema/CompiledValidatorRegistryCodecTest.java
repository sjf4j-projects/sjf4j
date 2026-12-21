package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.ValidationResult;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueRegistry;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Compiled validators own codec selections independently of Runtime registration. */
class CompiledValidatorRegistryCodecTest {
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"minLength\":3}}}";

    public static final class Tag {
        public final String value;
        public Tag(String value) { this.value = value; }
    }

    public interface Codecs {
        @NodeValue(format = "plain", defaultCodec = true)
        ValueCodec<Tag, String> PLAIN = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, tag -> tag.value, Tag::new);

        @NodeValue(format = "prefixed")
        ValueCodec<Tag, String> PREFIXED = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, tag -> "X" + tag.value, Tag::new);
    }

    public static final class Bean {
        @NodeProperty(valueFormat = "prefixed")
        public Tag tag;

        public Bean(Tag tag) { this.tag = tag; }
    }

    @CompiledValidator(fallback = false)
    public interface Validator extends Codecs {
        @ValidJsonSchema(SCHEMA)
        boolean valid(Bean value);

        @ValidJsonSchema("{\"type\":\"string\",\"minLength\":3}")
        boolean root(Tag value);

        @ValidJsonSchema("{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":3}}")
        boolean items(List<Tag> values);
    }

    @CompiledValidator
    public interface OtherValidator {
        ValueCodec<Tag, String> TAG = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, tag -> "Y" + tag.value, Tag::new);

        @ValidJsonSchema("{\"type\":\"string\",\"minLength\":3}")
        boolean root(Tag value);
    }

    @CompiledValidator(fallback = true)
    public interface Fallback extends Codecs {
        @ValidJsonSchema(SCHEMA)
        ValidationResult validate(Bean value);

        @ValidJsonSchema("{\"type\":\"string\",\"minLength\":3}")
        ValidationResult validateRoot(Tag value);
    }

    @Test
    void directAndRuntimeValidatorsAgreeOnNamedCodecAndNull() {
        Validator compiled = CompiledInstances.create(Validator.class);
        OtherValidator other = CompiledInstances.create(OtherValidator.class);
        assertNull(ValueRegistry.resolve(Tag.class));
        assertTrue(compiled.valid(new Bean(new Tag("ab"))));
        assertFalse(compiled.root(new Tag("ab")));
        assertTrue(other.root(new Tag("ab")));
        assertTrue(compiled.items(List.of(new Tag("abc"))));
        assertFalse(compiled.items(List.of(new Tag("ab"))));
        assertFalse(compiled.root(null));
        assertFalse(compiled.valid(new Bean(null)));
        assertNull(ValueRegistry.resolve(Tag.class));

        // Register separately only for this Runtime parity check.
        ValueCodec<Tag, String> runtimeDefault = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, tag -> "runtime:" + tag.value, Tag::new);
        ValueRegistry.register(runtimeDefault, "runtime", true);
        ValueRegistry.register(Codecs.PREFIXED, "prefixed", false);
        SchemaPlan runtime = JsonSchema.fromJson(SCHEMA).formulate();

        for (Bean instance : new Bean[]{
                new Bean(new Tag("abc")),
                new Bean(new Tag("a")),
                new Bean(new Tag("")),
                new Bean(null)}) {
            assertEquals(runtime.isValid(instance), compiled.valid(instance));
        }
        assertTrue(compiled.valid(new Bean(new Tag("abc"))));
        assertFalse(compiled.valid(new Bean(new Tag("a"))));
        assertFalse(compiled.valid(new Bean(null)));
        Fallback fallback = CompiledInstances.create(Fallback.class);
        assertEquals(runtime.isValid(new Bean(new Tag("ab"))), fallback.validate(new Bean(new Tag("ab"))).isValid());

        assertTrue(fallback.validateRoot(new Tag("ab")).isValid());
        assertFalse(compiled.root(new Tag("ab")));
        assertTrue(other.root(new Tag("ab")));
    }

    public static final class MapValue {
        final Map<?, ?> raw;
        MapValue(Map<?, ?> raw) { this.raw = raw; }
    }

    public static final class ListValue {
        final List<?> raw;
        ListValue(List<?> raw) { this.raw = raw; }
    }

    @CompiledValidator
    public interface AtomicValidator {
        ValueCodec<MapValue, Map> VALUE = new ValueCodec.SimpleValueCodec<MapValue, Map>(
                MapValue.class, Map.class, value -> value.raw, MapValue::new);

        ValueCodec<ListValue, List> LIST = new ValueCodec.SimpleValueCodec<>(
                ListValue.class, List.class, value -> value.raw, ListValue::new);

        @ValidJsonSchema("{\"type\":\"object\"}")
        boolean object(MapValue value);

        @ValidJsonSchema("{\"required\":[\"name\"]}")
        boolean required(MapValue value);

        @ValidJsonSchema("{\"type\":\"null\"}")
        boolean isNull(MapValue value);

        @ValidJsonSchema("{\"type\":\"array\"}")
        boolean array(ListValue value);

        @ValidJsonSchema("{\"minItems\":2}")
        boolean minItems(ListValue value);

        @ValidJsonSchema("{\"type\":\"null\"}")
        boolean isListNull(ListValue value);
    }

    @Test
    void declaredContainerCodecRemainsAtomicWithoutRuntimeRegistration() {
        AtomicValidator compiled = CompiledInstances.create(AtomicValidator.class);
        MapValue value = new MapValue(Map.of("name", "Alice"));
        assertFalse(compiled.object(value));
        assertTrue(compiled.required(value));
        assertFalse(compiled.isNull(value));
        assertTrue(compiled.isNull(null));
        ListValue list = new ListValue(List.of("Alice"));
        assertFalse(compiled.array(list));
        assertTrue(compiled.minItems(list));
        assertFalse(compiled.isListNull(list));
        assertTrue(compiled.isListNull(null));
        assertNull(ValueRegistry.resolve(ListValue.class));
        assertNull(ValueRegistry.resolve(MapValue.class));
    }
}
