package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOptionalWriteTest {

    @Test
    void navigatorWritesAndMaterializesDeclaredWrapperLayers() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @PutByPath("$.name") String put(Optional<Child> root, String value);
                    @PutIfParentPresentByPath("$.name") String conditional(Optional<Child> root, String value);
                    @EnsurePutByPath("$.name") String ensureRoot(Optional<Child> root, String value);
                    @EnsurePutByPath("$.nested.name") String nested(Root root, String value);
                    @EnsurePutByPath("$.items[0].name") String indexed(Root root, String value);
                    @EnsurePutByPath("$.items[+].name") String append(Root root, String value);
                    @EnsurePutByPath("$.byName.first.name") String map(Root root, String value);
                    @EnsurePutByPath("$.array[0].name") String array(Root root, String value);
                    @EnsurePutByPath("$.readonly.name") String readonly(Root root, String value);
                    @PutByPath("$.present.name") String present(Root root, String value);
                    @EnsurePutIfAbsentByPath("$.age") OptionalInt age(Root root, OptionalInt value);
                    @EnsurePutIfAbsentByPath("$.total") OptionalLong total(Root root, OptionalLong value);
                    @EnsurePutIfAbsentByPath("$.ratio") OptionalDouble ratio(Root root, OptionalDouble value);
                    @EnsurePutIfAbsentByPath("$.label") Optional<String> label(Root root, Optional<String> value);
                    @EnsurePutIfAbsentByPath("$.items[0]") Optional<Child> item(Root root, Optional<Child> value);
                    class Child { public String name; }
                    class Root {
                        public Optional<Optional<Child>> nested = Optional.of(Optional.empty());
                        public Optional<List<Optional<Child>>> items = Optional.empty();
                        public Optional<Map<String,Optional<Child>>> byName = null;
                        @SuppressWarnings("unchecked")
                        public final Optional<Optional<Child>[]> array =
                                Optional.of((Optional<Child>[]) new Optional<?>[1]);
                        public final Optional<Child> readonly = Optional.empty();
                        public final Optional<Child> present = Optional.of(new Child());
                        public OptionalInt age = OptionalInt.empty();
                        public OptionalLong total = OptionalLong.empty();
                        public OptionalDouble ratio = OptionalDouble.empty();
                        public Optional<String> label = Optional.empty();
                    }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains("Optional.of(Optional.of("), generated);
        assertFalse(generated.contains("JsonPath.parse"), generated);
        assertFalse(generated.contains("NodeWalker."), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> pathsType = loader.loadClass("fixture.Paths_Impl");
            Class<?> rootType = loader.loadClass("fixture.Paths$Root");
            Class<?> childType = loader.loadClass("fixture.Paths$Child");
            Object paths = pathsType.getConstructor().newInstance();
            Object root = rootType.getConstructor().newInstance();
            Object child = childType.getConstructor().newInstance();

            assertNull(pathsType.getMethod("put", Optional.class, String.class)
                    .invoke(paths, Optional.of(child), "first"));
            assertEquals("first", childType.getField("name").get(child));
            assertEquals("first", pathsType.getMethod("put", Optional.class, String.class)
                    .invoke(paths, Optional.of(child), "second"));
            assertNull(pathsType.getMethod("conditional", Optional.class, String.class)
                    .invoke(paths, Optional.empty(), "ignored"));
            assertInstanceOf(NodeException.class, assertThrows(InvocationTargetException.class,
                    () -> pathsType.getMethod("put", Optional.class, String.class)
                            .invoke(paths, Optional.empty(), "invalid")).getCause());
            assertInstanceOf(NodeException.class, assertThrows(InvocationTargetException.class,
                    () -> pathsType.getMethod("ensureRoot", Optional.class, String.class)
                            .invoke(paths, Optional.empty(), "invalid")).getCause());

            pathsType.getMethod("nested", rootType, String.class).invoke(paths, root, "nested");
            Optional<?> outer = (Optional<?>) rootType.getField("nested").get(root);
            Object nested = ((Optional<?>) outer.orElseThrow()).orElseThrow();
            assertEquals("nested", childType.getField("name").get(nested));
            pathsType.getMethod("nested", rootType, String.class).invoke(paths, root, "updated");
            assertSame(outer, rootType.getField("nested").get(root));
            assertEquals("updated", childType.getField("name").get(nested));

            pathsType.getMethod("indexed", rootType, String.class).invoke(paths, root, "index");
            pathsType.getMethod("append", rootType, String.class).invoke(paths, root, "append");
            List<?> items = (List<?>) ((Optional<?>) rootType.getField("items").get(root)).orElseThrow();
            assertEquals(2, items.size());
            assertEquals("index", childType.getField("name").get(((Optional<?>) items.get(0)).orElseThrow()));
            assertEquals("append", childType.getField("name").get(((Optional<?>) items.get(1)).orElseThrow()));
            pathsType.getMethod("map", rootType, String.class).invoke(paths, root, "map");
            Map<?,?> byName = (Map<?,?>) ((Optional<?>) rootType.getField("byName").get(root)).orElseThrow();
            assertEquals("map", childType.getField("name").get(((Optional<?>) byName.get("first")).orElseThrow()));
            pathsType.getMethod("array", rootType, String.class).invoke(paths, root, "array");
            Object[] array = (Object[]) ((Optional<?>) rootType.getField("array").get(root)).orElseThrow();
            assertEquals("array", childType.getField("name").get(((Optional<?>) array[0]).orElseThrow()));
            pathsType.getMethod("present", rootType, String.class).invoke(paths, root, "present");
            assertEquals("present", childType.getField("name").get(
                    ((Optional<?>) rootType.getField("present").get(root)).orElseThrow()));
            assertInstanceOf(NodeException.class, assertThrows(InvocationTargetException.class,
                    () -> pathsType.getMethod("readonly", rootType, String.class)
                            .invoke(paths, root, "invalid")).getCause());

            assertAbsentWrite(pathsType, paths, rootType, root, "age", OptionalInt.class, OptionalInt.of(0), OptionalInt.of(1));
            assertAbsentWrite(pathsType, paths, rootType, root, "total", OptionalLong.class, OptionalLong.of(0), OptionalLong.of(1));
            assertAbsentWrite(pathsType, paths, rootType, root, "ratio", OptionalDouble.class, OptionalDouble.of(0), OptionalDouble.of(1));
            assertAbsentWrite(pathsType, paths, rootType, root, "label", Optional.class, Optional.of(""), Optional.of("new"));
            @SuppressWarnings("unchecked") List<Object> mutable = (List<Object>) items;
            mutable.set(0, Optional.empty());
            assertNull(pathsType.getMethod("item", rootType, Optional.class).invoke(paths, root, Optional.of(child)));
            assertEquals(Optional.of(child), items.get(0));
        }
    }

    private static void assertAbsentWrite(Class<?> pathsType, Object paths, Class<?> rootType,
                                          Object root, String name, Class<?> wrapper, Object first, Object next)
            throws Exception {
        assertNull(pathsType.getMethod(name, rootType, wrapper).invoke(paths, root, first));
        assertEquals(first, rootType.getField(name).get(root));
        assertEquals(first, pathsType.getMethod(name, rootType, wrapper).invoke(paths, root, next));
        assertEquals(first, rootType.getField(name).get(root));
    }

    @Test
    void mappingWritesAndEnsureUseTheSameWrapperProjection() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @EnsureMapping(target="$.nested.name", source="name")
                    Target ensure(Source source);
                    @Mapping(target="$.present.name", source="name")
                    Target strict(Source source);
                    @MappingIfParentPresent(target="$.missing.name", source="name")
                    Target conditional(Source source);
                    class Source { public String name = "mapped"; }
                    class Child { public String name; }
                    class Target {
                        public Optional<Optional<Child>> nested = Optional.of(Optional.empty());
                        public final Optional<Child> present = Optional.of(new Child());
                        public final Optional<Child> missing = Optional.empty();
                    }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Mapper_Impl");
            Class<?> sourceType = loader.loadClass("fixture.Mapper$Source");
            Class<?> targetType = loader.loadClass("fixture.Mapper$Target");
            Class<?> childType = loader.loadClass("fixture.Mapper$Child");
            Object mapper = impl.getConstructor().newInstance();
            Object source = sourceType.getConstructor().newInstance();
            Object ensured = impl.getMethod("ensure", sourceType).invoke(mapper, source);
            Object child = ((Optional<?>) ((Optional<?>) targetType.getField("nested").get(ensured))
                    .orElseThrow()).orElseThrow();
            assertEquals("mapped", childType.getField("name").get(child));
            Object strict = impl.getMethod("strict", sourceType).invoke(mapper, source);
            assertEquals("mapped", childType.getField("name").get(
                    ((Optional<?>) targetType.getField("present").get(strict)).orElseThrow()));
            Object conditional = impl.getMethod("conditional", sourceType).invoke(mapper, source);
            assertEquals(Optional.empty(), targetType.getField("missing").get(conditional));
        }
    }

    @Test
    void ensureUsesConcreteWritableRepresentationAcrossOperations() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @EnsurePutByPath("$.child.name") String ensure(Root root, String value);
                    class Child { public String name; }
                    class Root {
                        private Optional<Child> child = Optional.empty();
                        public Optional<? extends Child> getChild() { return child; }
                        public void setChild(Optional<Child> child) { this.child = child; }
                    }
                }
                """,
                "fixture/Mapper.java", """
                package fixture;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @EnsureMapping(target="$.child.name", source="name")
                    Paths.Root ensure(Source source);
                    class Source { public String name = "mapped"; }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> pathsType = loader.loadClass("fixture.Paths_Impl");
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Class<?> rootType = loader.loadClass("fixture.Paths$Root");
            Class<?> childType = loader.loadClass("fixture.Paths$Child");
            Class<?> sourceType = loader.loadClass("fixture.Mapper$Source");
            Object root = rootType.getConstructor().newInstance();
            Object paths = pathsType.getConstructor().newInstance();
            pathsType.getMethod("ensure", rootType, String.class).invoke(paths, root, "navigated");
            Object child = ((Optional<?>) rootType.getMethod("getChild").invoke(root)).orElseThrow();
            assertEquals("navigated", childType.getField("name").get(child));
            Object mapper = mapperType.getConstructor().newInstance();
            Object mapped = mapperType.getMethod("ensure", sourceType)
                    .invoke(mapper, sourceType.getConstructor().newInstance());
            Object mappedChild = ((Optional<?>) rootType.getMethod("getChild").invoke(mapped)).orElseThrow();
            assertEquals("mapped", childType.getField("name").get(mappedChild));
        }
    }

    @Test
    void mapperRejectsInaccessibleEnsureCreatorBeforeEmission() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @EnsureMapping(target="$.child.name", source="name")
                    Target ensure(Source source);
                    class Source { public String name; }
                    class Child {
                        private Child() {}
                        public String name;
                    }
                    class Target { public Optional<Child> child = Optional.empty(); }
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("must have an accessible no-arg constructor"),
                result.diagnostics());
    }

    @Test
    void rejectsUnresolvedEnsureContent() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @EnsurePutByPath("$.child.name") String ensure(Root root, String value);
                    class Child { public String name; }
                    class Root { public Optional<? extends Child> child = Optional.empty(); }
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Cannot create ensure intermediate Optional content"), result.diagnostics());
    }
}
