package org.sjf4j.testbench.path.comparison.compiled;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.path.*;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CompiledPathAccessTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @CompiledNavigator
    interface Paths {
        @GetByPath("$.data[0].name") Object get(Object root);
        @PutByPath("$.data[0].name") Object put(Object root, Object value);
        @PutIfParentPresentByPath("$.data[0].name") Object conditional(Object root, Object value);
        @EnsurePutByPath("$.data[0].name") Object ensure(Object root, Object value);
        @EnsurePutByPath("$.data[+].name") Object append(Object root, Object value);
        @EnsurePutIfAbsentByPath("$.data[0].name") Object absent(Object root, Object value);
        @EnsurePutByPath("$.child.name") Object pojo(Object root, Object value);
        @EnsurePutByPath("$.data.name") Object typedExternal(Map<String,JsonNode> root, Object value);
        @EnsurePutByPath("$.groups[0][0].name") Object generic(Object root, Object value);
        @PutIfParentPresentByPath("$.data[0]") Object conditionalIndex(Object root, Object value);
        @PutIfParentPresentByPath("$.data[+]") void conditionalAppend(Object root, Object value);
    }

    private final Paths paths = CompiledInstances.create(Paths.class);
    private final JsonPath path = JsonPath.parse("$.data[0].name");

    @Test
    void registeredExternalReadsAndConditionalWritesRespectShape() throws Exception {
        for (String json : List.of("{}", "{\"data\":null}", "{\"data\":{}}", "{\"data\":5}")) {
            JsonNode root = MAPPER.readTree(json);
            assertEquals(path.getNode(root), paths.get(root));
            assertEquals(path.putIfParentPresent(root, "ignored"), paths.conditional(root, "ignored"));
            assertThrows(NodeException.class, () -> paths.put(root, "invalid"));
        }
        for (String json : List.of("{\"data\":[7]}", "{\"data\":[null]}")) {
            JsonNode wrongParent = MAPPER.readTree(json);
            assertThrows(NodeException.class, () -> paths.conditional(wrongParent, "invalid"));
            assertThrows(NodeException.class, () -> path.putIfParentPresent(wrongParent, "invalid"));
        }
    }

    @Test
    void dynamicEnsureCreatesMissingNativeContainersButPreservesNativeNull() throws Exception {
        for (String json : List.of("{}", "{\"data\":[]}")) {
            ObjectNode runtime = (ObjectNode) MAPPER.readTree(json);
            ObjectNode compiled = runtime.deepCopy();
            path.ensurePut(runtime, TextNode.valueOf("first"));
            paths.ensure(compiled, TextNode.valueOf("first"));
            assertEquals(runtime, compiled);
            assertEquals(path.getNode(runtime), paths.get(compiled));
            ((ObjectNode) compiled.withArray("data").get(0)).putNull("name");
            assertSame(NullNode.instance, paths.absent(compiled, TextNode.valueOf("second")));
            assertSame(NullNode.instance, path.ensurePutIfAbsent(compiled, TextNode.valueOf("ignored")));
            assertTrue(compiled.path("data").path(0).path("name").isNull());
        }
        for (String json : List.of("{\"data\":null}", "{\"data\":[null]}")) {
            ObjectNode root = (ObjectNode) MAPPER.readTree(json);
            assertThrows(NodeException.class, () -> paths.ensure(root, TextNode.valueOf("invalid")));
            assertThrows(NodeException.class, () -> path.ensurePut(root, TextNode.valueOf("invalid")));
            assertEquals(MAPPER.readTree(json), root);
        }
        ObjectNode compiled = MAPPER.createObjectNode();
        paths.append(compiled, TextNode.valueOf("appended"));
        assertEquals("appended", compiled.path("data").path(0).path("name").asText());
    }

    @Test
    void typedExternalSlotsUseRegisteredFactory() {
        Map<String,JsonNode> root = new LinkedHashMap<>();
        root.put("data", NullNode.instance);
        assertThrows(NodeException.class, () -> paths.typedExternal(root, TextNode.valueOf("invalid")));
        assertSame(NullNode.instance, root.remove("data"));
        paths.typedExternal(root, TextNode.valueOf("value"));
        assertEquals("value", root.get("data").path("name").asText());
    }

    public static class Parent {
        public Child child;
    }
    public static class Child {
        public Object name;
    }

    @Test
    void dynamicEnsureUsesPojoWriteMetadataAndDoesNotReplaceExistingChild() {
        Parent root = new Parent();
        paths.pojo(root, "first");
        assertNotNull(root.child);
        Child child = root.child;
        paths.pojo(root, "second");
        assertSame(child, root.child);
        assertEquals("second", child.name);
    }

    public static class GenericParent {
        private int reads;
        private final List<List<Child>> groups = new ArrayList<>();
        public List<List<Child>> getGroups() {
            reads++;
            return groups;
        }
    }

    public static class TypedGroups extends LinkedHashMap<String,List<List<Child>>> {}

    public static class OptionalGroups {
        private int reads;
        private Optional<List<List<Child>>> groups = Optional.empty();
        public Optional<List<List<Child>>> getGroups() {
            reads++;
            return groups;
        }
        public void setGroups(Optional<List<List<Child>>> groups) {
            this.groups = groups;
        }
    }

    @Test
    void nativeTypesPreserveGenericChildrenWithoutReadingGetterTwice() {
        GenericParent root = new GenericParent();
        root.groups.add(new ArrayList<>());
        paths.generic(root, "first");
        assertEquals(1, root.reads);
        assertEquals("first", root.groups.get(0).get(0).name);
        paths.generic(root, "second");
        assertEquals(2, root.reads);
        assertEquals("second", root.groups.get(0).get(0).name);

        TypedGroups map = new TypedGroups();
        map.put("groups", new ArrayList<>(List.of(new ArrayList<Child>())));
        paths.generic(map, "first");
        assertEquals("first", map.get("groups").get(0).get(0).name);

        GenericParent empty = new GenericParent();
        paths.generic(empty, "created");
        assertEquals(1, empty.reads);
        assertEquals("created", empty.groups.get(0).get(0).name);

        TypedGroups emptyMap = new TypedGroups();
        paths.generic(emptyMap, "created");
        assertEquals("created", emptyMap.get("groups").get(0).get(0).name);
    }

    @Test
    void dynamicEnsurePreservesOptionalGenericTypesOnCreationAndExistingPaths() {
        OptionalGroups root = new OptionalGroups();
        paths.generic(root, "created");
        assertEquals(1, root.reads);
        Child child = root.groups.orElseThrow().get(0).get(0);
        assertEquals("created", child.name);
        paths.generic(root, "updated");
        assertEquals(2, root.reads);
        assertSame(child, root.groups.orElseThrow().get(0).get(0));
        assertEquals("updated", child.name);
        root.groups.orElseThrow().get(0).clear();
        paths.generic(root, "recreated");
        assertEquals(3, root.reads);
        assertEquals("recreated", root.groups.orElseThrow().get(0).get(0).name);
    }

    @Test
    void dynamicFinalWritesSkipOnlyNullParents() {
        Map<String,Object> root = new LinkedHashMap<>();
        root.put("data", Optional.of(Optional.empty()));
        assertNull(paths.conditionalIndex(root, "ignored"));
        paths.conditionalAppend(root, "ignored");
        root.put("data", List.of(Optional.empty()));
        assertNull(paths.conditional(root, "ignored"));
        assertThrows(NodeException.class, () -> paths.put(root, "invalid"));

        ObjectNode external = MAPPER.createObjectNode();
        external.putNull("data");
        assertThrows(NodeException.class, () -> paths.conditionalIndex(external, TextNode.valueOf("ignored")));
        assertThrows(NodeException.class, () -> paths.conditionalAppend(external, TextNode.valueOf("ignored")));
        assertTrue(external.path("data").isNull());
        external.put("data", 1);
        assertThrows(NodeException.class, () -> paths.conditionalIndex(external, TextNode.valueOf("invalid")));
        assertThrows(NodeException.class, () -> paths.conditionalAppend(external, TextNode.valueOf("invalid")));
    }

    @Test
    void dynamicNativeNullAndWrongShapeAreNotReplaced() {
        Map<String,Object> root = new LinkedHashMap<>();
        root.put("data", NullNode.instance);
        assertThrows(NodeException.class, () -> paths.ensure(root, "first"));
        assertSame(NullNode.instance, root.get("data"));
        root.put("data", Optional.empty());
        paths.ensure(root, "first");
        assertEquals("first", path.getNode(root));
        root.put("data", Set.of("wrong"));
        assertThrows(NodeException.class, () -> paths.ensure(root, "invalid"));
        assertEquals(Set.of("wrong"), root.get("data"));
        root.put("data", Optional.of(Optional.of(new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("name","old")))))));
        assertEquals("old", paths.get(root));
        assertEquals("old", paths.put(root, "new"));
        assertEquals("new", path.getNode(root));
    }
}
