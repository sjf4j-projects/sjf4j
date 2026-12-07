package org.sjf4j.testbench.processor.mapper;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.mapping.CompiledMapper;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.CompiledInstances;
import org.sjf4j.exception.BindingException;

import java.util.List;
import java.util.Optional;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class MapperOneOfTest {

    @Test
    public void dispatchesRootPojoSourceByDiscriminator() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        Animal cat = mapper.animal(new AnimalSource("cat", "Milo", 9, null));
        Animal dog = mapper.animal(new AnimalSource("dog", "Rex", null, Boolean.TRUE));
        Animal catWithLocalConverters = mapper.animalWithLocalSubtypeConverters(new AnimalSource("cat", "LocalCat", 5, null));
        Animal dogWithLocalConverters = mapper.animalWithLocalSubtypeConverters(new AnimalSource("dog", "LocalDog", null, Boolean.FALSE));

        assertInstanceOf(Cat.class, cat);
        assertEquals(new Cat("Milo", 9), cat);
        assertInstanceOf(Dog.class, dog);
        assertEquals(new Dog("Rex", true), dog);
        assertEquals(new Cat("LocalCat", 5), catWithLocalConverters);
        assertEquals(new Dog("LocalDog", false), dogWithLocalConverters);
        assertNull(mapper.animal(null));
    }

    @Test
    public void dispatchesMapAndJsonObjectSources() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        Animal fromMap = mapper.animalMap(Map.of("type", "cat", "name", "MapCat", "lives", 7));
        Animal fromJson = mapper.animalJson(JsonObject.of("type", "dog", "name", "JsonDog", "goodDog", Boolean.TRUE));

        assertEquals(new Cat("MapCat", 7), fromMap);
        assertEquals(new Dog("JsonDog", true), fromJson);
    }

    @Test
    public void dispatchesContainerElementsAndNestedProperties() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        List<Animal> animals = mapper.animals(List.of(
                Map.of("type", "cat", "name", "A", "lives", 8),
                Map.of("type", "dog", "name", "B", "goodDog", Boolean.FALSE)));

        assertEquals(List.of(new Cat("A", 8), new Dog("B", false)), animals);

        ZooSource source = new ZooSource();
        source.animals = List.of(
                Map.of("type", "cat", "name", "NestedCat", "lives", 6),
                Map.of("type", "dog", "name", "NestedDog", "goodDog", Boolean.TRUE));

        Zoo zoo = mapper.zoo(source);
        assertEquals(List.of(new Cat("NestedCat", 6), new Dog("NestedDog", true)), zoo.animals);
    }

    @Test
    public void appliesOnNoMatchPolicies() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        assertNull(mapper.nullableAnimal(Map.of("type", "bird", "name", "Sky")));
        BindingException ex = assertThrows(BindingException.class,
                () -> mapper.animalMap(Map.of("type", "bird", "name", "Sky")));
//        assertEquals("Cannot resolve @OneOf target 'org.sjf4j.testbench.processor.mapper.MapperOneOfTest.Animal' from discriminator key 'type' value 'bird'", ex.getMessage());
    }

    @Test
    public void dispatchesByShapeWithoutDiscriminator() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        ShapeAnimal fromMap = mapper.shapeMap(Map.<String, Object>of("name", "MapCat"));
        ShapeAnimal fromJson = mapper.shapeJson(JsonObject.of("name", "JsonCat"));
        ShapeAnimal fromString = mapper.shapeString("ShapeText");

        assertEquals(new ShapeCat("MapCat"), fromMap);
        assertEquals(new ShapeCat("JsonCat"), fromJson);
        assertEquals(new ShapeText("ShapeText"), fromString);
        assertNull(mapper.shapeMap(null));
    }

    @Test
    public void appliesShapeOnNoMatchPolicies() {
        OneOfMapper mapper = CompiledInstances.create(OneOfMapper.class);

        assertNull(mapper.nullableShape(Boolean.TRUE));
        BindingException ex = assertThrows(BindingException.class, () -> mapper.shapeFail(Boolean.TRUE));
//        assertEquals("Cannot resolve @OneOf target 'org.sjf4j.testbench.processor.mapper.MapperOneOfTest.ShapeAnimal' from runtime JsonType 'BOOLEAN'", ex.getMessage());
    }

    @Test
    public void composesOptionalContainerAndOneOfDispatch() {
        OptionalOneOfMapper mapper = CompiledInstances.create(OptionalOneOfMapper.class);
        Map<String,Object> cat = Map.of("type", "cat", "name", "Ada", "lives", 8);
        Map<String,Object> dog = Map.of("type", "dog", "name", "Rex", "goodDog", true);
        Optional<List<Optional<Map<String,Object>>>> input = Optional.of(List.of(
                Optional.of(cat), Optional.empty(), Optional.of(dog)));
        assertEquals(Sjf4j.global().convert(input, new TypeReference<Optional<List<Optional<Animal>>>>() {}),
                mapper.animals(input));
        assertEquals(Optional.empty(), mapper.animals(Optional.empty()));
        assertEquals(Optional.empty(), mapper.nullable(Optional.of(Map.of("type", "unknown"))));
        assertThrows(BindingException.class, () -> mapper.required(Optional.of(Map.of("type", "unknown"))));
        Optional<Animal> catValue = Optional.of(new Cat("Ada", 8));
        assertSame(catValue, mapper.reuse(catValue));
        Optional<List<Animal>> animals = Optional.of(List.of(catValue.get(), new Dog("Rex", true)));
        assertSame(animals, mapper.reuseContainer(animals));
        List<Animal> list = animals.get();
        assertSame(list, mapper.reuseList(list));
    }

    @CompiledMapper
    interface OptionalOneOfMapper {
        Optional<List<Optional<Animal>>> animals(Optional<List<Optional<Map<String,Object>>>> source);
        Optional<NullableAnimal> nullable(Optional<Map<String,Object>> source);
        Optional<Animal> required(Optional<Map<String,Object>> source);
        Optional<Animal> reuse(Optional<Animal> source);
        Optional<List<Animal>> reuseContainer(Optional<List<Animal>> source);
        List<Animal> reuseList(List<Animal> source);
    }

    @CompiledMapper
    interface OneOfMapper {
        Animal animal(AnimalSource source);

        Animal animalWithLocalSubtypeConverters(AnimalSource source);

        Cat cat(AnimalSource source);

        Dog dog(AnimalSource source);

        Animal animalMap(Map<String, Object> source);

        Animal animalJson(JsonObject source);

        ShapeAnimal shapeMap(Map<String, Object> source);

        ShapeAnimal shapeJson(JsonObject source);

        ShapeAnimal shapeString(String source);

        ShapeAnimal shapeFail(Boolean source);

        List<Animal> animals(List<Map<String, Object>> source);

        Zoo zoo(ZooSource source);

        NullableAnimal nullableAnimal(Map<String, Object> source);

        NullableShapeAnimal nullableShape(Boolean source);
    }

    public record AnimalSource(String type, String name, Integer lives, Boolean goodDog) {}

    public static final class ZooSource {
        public List<Map<String, Object>> animals;
    }

    public static final class Zoo {
        public List<Animal> animals;
    }

    @OneOf(discriminatorKey = "type", cases = {
            @OneOfCase(type = Cat.class, when = "cat"),
            @OneOfCase(type = Dog.class, when = "dog")
    })
    interface Animal {}

    public record Cat(String name, int lives) implements Animal {}

    public record Dog(String name, boolean goodDog) implements Animal {}

    @OneOf(discriminatorKey = "type", onNoMatch = OneOf.OnNoMatch.RETURN_NULL, cases = {
            @OneOfCase(type = NullableCat.class, when = "cat"),
            @OneOfCase(type = NullableDog.class, when = "dog")
    })
    interface NullableAnimal {}

    public record NullableCat(String name, int lives) implements NullableAnimal {}

    public record NullableDog(String name, boolean goodDog) implements NullableAnimal {}

    @OneOf(cases = {
            @OneOfCase(type = ShapeCat.class),
            @OneOfCase(type = ShapeText.class)
    })
    interface ShapeAnimal {}

    public record ShapeCat(String name) implements ShapeAnimal {}

    @NodeValue
    public record ShapeText(String value) implements ShapeAnimal {
        @RawToValue
        public static ShapeText of(String value) {
            return new ShapeText(value);
        }

        @ValueToRaw
        public String raw() {
            return value;
        }
    }

    @OneOf(onNoMatch = OneOf.OnNoMatch.RETURN_NULL, cases = {
            @OneOfCase(type = NullableShapeCat.class),
            @OneOfCase(type = NullableShapeText.class)
    })
    interface NullableShapeAnimal {}

    public record NullableShapeCat(String name) implements NullableShapeAnimal {}

    @NodeValue
    public record NullableShapeText(String value) implements NullableShapeAnimal {
        @RawToValue
        public static NullableShapeText of(String value) {
            return new NullableShapeText(value);
        }

        @ValueToRaw
        public String raw() {
            return value;
        }
    }
}
