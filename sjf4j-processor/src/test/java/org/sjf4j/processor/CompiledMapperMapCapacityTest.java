package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies presizing of generated Map conversions without changing mapping semantics. */
class CompiledMapperMapCapacityTest {

    @Test
    void generatedInterfaceMapIsSizedAndConcreteMapKeepsItsConstructor() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Item.java",
                "package fixture; public record Item(int quantity, String name) {}");
        sources.put("fixture/ItemDto.java",
                "package fixture; public record ItemDto(int quantity, String name) {}");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "import java.util.Map; import java.util.List; import java.util.LinkedHashMap; "
                + "@CompiledMapper public interface Mapper { "
                + "ItemDto item(Item source); "
                + "Map<String,ItemDto> map(Map<String,Item> source); "
                + "LinkedHashMap<String,ItemDto> concrete(LinkedHashMap<String,Item> source); "
                + "@MappingOptions(objects=ObjectPolicy.PUT) "
                + "void updateMap(Map<String,ItemDto> target, Map<String,Item> source); "
                + "@MappingOptions(arrays=ArrayPolicy.ADD) "
                + "void updateList(List<ItemDto> target, List<Item> source); }");

        NavigatorTestCompiler.Result compilation =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compilation.success, compilation.diagnostics());

        String generated = compilation.generatedSource("fixture/Mapper_Impl.java");
        // The generated expression can be reformatted, but this overflow
        // guard is unique to sized Map construction.
        assertTrue(generated.contains("1073741824L"), generated);
        assertTrue(generated.contains(".size() * 4L + 2L) / 3L"), generated);
        assertFalse(generated.contains("java.lang.Math.max(16"), generated);
        assertFalse(generated.contains("ShapePlan"), generated);
        // Exact load-factor thresholds (12, 24, 48) must not force an extra
        // power-of-two bucket-array allocation.
        // Concrete-map semantics are exercised below; constructor spelling
        // is not part of the generated API contract.

        try (URLClassLoader loader = compilation.classLoader(getClass().getClassLoader())) {
            Class<?> item = loader.loadClass("fixture.Item");
            Class<?> itemDto = loader.loadClass("fixture.ItemDto");
            Class<?> mapperClass = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = mapperClass.getConstructor().newInstance();
            Constructor<?> itemConstructor = item.getConstructor(int.class, String.class);
            Constructor<?> dtoConstructor = itemDto.getConstructor(int.class, String.class);
            Method mapMethod = mapperClass.getMethod("map", Map.class);
            Method concreteMethod = mapperClass.getMethod("concrete", LinkedHashMap.class);

            LinkedHashMap<String, Object> source = new LinkedHashMap<>();
            LinkedHashMap<String, Object> expected = new LinkedHashMap<>();
            for (int i = 0; i < 257; i++) {
                String key = "key-" + i;
                source.put(key, itemConstructor.newInstance(i, key));
                expected.put(key, dtoConstructor.newInstance(i, key));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> mapped = (Map<String, Object>) mapMethod.invoke(mapper, source);
            assertEquals(expected, mapped);
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(mapped.keySet()));
            assertNotSame(source, mapped);
            assertNotSame(source.get("key-0"), mapped.get("key-0"));

            for (int count : new int[] {1, 12, 24, 48, 97}) {
                LinkedHashMap<String, Object> prefix = new LinkedHashMap<>();
                LinkedHashMap<String, Object> prefixExpected = new LinkedHashMap<>();
                int i = 0;
                for (String key : source.keySet()) {
                    if (i++ == count) break;
                    prefix.put(key, source.get(key));
                    prefixExpected.put(key, expected.get(key));
                }
                assertEquals(prefixExpected, mapMethod.invoke(mapper, prefix),
                        "map count " + count);
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> concrete = (Map<String, Object>) concreteMethod.invoke(mapper, source);
            assertEquals(expected, concrete);
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(concrete.keySet()));

            @SuppressWarnings("unchecked")
            Map<String, Object> empty = (Map<String, Object>) mapMethod.invoke(mapper,
                    new LinkedHashMap<String, Object>());
            assertEquals(0, empty.size());
            assertNull(mapMethod.invoke(mapper, new Object[] {null}));
            assertNull(concreteMethod.invoke(mapper, new Object[] {null}));

            Map<String, Object> updated = new LinkedHashMap<>();
            Object old = dtoConstructor.newInstance(-1, "old");
            updated.put("old", old);
            mapperClass.getMethod("updateMap", Map.class, Map.class).invoke(mapper, updated, source);
            assertSame(old, updated.remove("old"));
            assertEquals(expected, updated);

            List<Object> updatedList = new ArrayList<>();
            updatedList.add(old);
            mapperClass.getMethod("updateList", List.class, List.class).invoke(mapper, updatedList,
                    new ArrayList<>(source.values()));
            assertSame(old, updatedList.remove(0));
            assertEquals(new ArrayList<>(expected.values()), updatedList);
        }
    }
}
