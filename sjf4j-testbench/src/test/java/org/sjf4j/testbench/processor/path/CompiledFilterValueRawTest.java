package org.sjf4j.testbench.processor.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.path.JsonPath;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class CompiledFilterValueRawTest {
    public static final class Item {
        public final String name;
        @NodeProperty(valueFormat = "epochMillis")
        public final Instant time;
        @NodeProperty(valuePattern = "yyyyMMdd")
        public final LocalDate day;
        public final Object extra;
        public final Encoded encoded;
        public int reads;
        public Item(String name, Instant time, LocalDate day, Object extra, Encoded encoded) {
            this.name = name;
            this.time = time;
            this.day = day;
            this.extra = extra;
            this.encoded = encoded;
        }
        @NodeProperty(valueFormat = "epochMillis")
        public Instant getCheck() { reads++; return time; }
    }

    @NodeValue
    public static final class Encoded {
        final List<String> raw;
        Encoded(List<String> raw) { this.raw = raw; }
        @ValueToRaw public List<String> encode() { return raw; }
        @RawToValue public static Encoded decode(List<String> raw) { return new Encoded(raw); }
    }

    public record Root(List<Item> items) {}

    @CompiledNavigator
    interface Paths {
        @FindByPath("$.items[?(@.time > 1000)].name") List<String> epoch(Root root);
        @FindByPath("$.items[?(match(@.day, '20261210'))].name") List<String> pattern(Root root);
        @FindByPath("$.items[?(@.extra.time > 1000)].name") List<String> dynamic(Root root);
        @FindByPath("$.items[?(@.extra[0].time > 1000)].name") List<String> indexed(Root root);
        @FindByPath("$.items[?(@.check)].name") List<String> present(Root root);
        @FindByPath("$.items[?(length(@.encoded) == null)].name") List<String> atomic(Root root);
        @FindByPath("$.items[?(@.encoded[0])].name") List<String> atomicChild(Root root);
        @FindByPath("$.items[?(@.time == null)].name") List<String> nil(Root root);
        @FindByPath("$.items[?(@.encoded == $.items[0].encoded)].name") List<String> atomicEquals(Root root);
        @FindByPath("$.items[?(@.encoded == ['x'])].name") List<String> atomicNotArray(Root root);
        @FindByPath("$.items[?(@.extra.time == null)].name") List<String> missingNotNull(Root root);
    }

    @Test
    void runtimeAndCompiledUseTheSelectedPropertyEncoding() {
        Item child = new Item("child", Instant.ofEpochMilli(2000), LocalDate.of(2026, 12, 10),
                null, new Encoded(List.of("x")));
        Item a = new Item("a", Instant.ofEpochMilli(2000), LocalDate.of(2026, 12, 10),
                Map.of("time", 2000L), new Encoded(List.of("x")));
        Item b = new Item("b", null, LocalDate.of(2026, 12, 11),
                List.of(child), new Encoded(List.of("y")));
        Root root = new Root(List.of(a, b));
        Paths paths = CompiledInstances.create(Paths.class);
        check(root, "$.items[?(@.time > 1000)].name", paths.epoch(root), List.of("a"));
        check(root, "$.items[?(match(@.day, '20261210'))].name", paths.pattern(root), List.of("a"));
        check(root, "$.items[?(@.extra.time > 1000)].name", paths.dynamic(root), List.of("a"));
        check(root, "$.items[?(@.extra[0].time > 1000)].name", paths.indexed(root), List.of("b"));
        check(root, "$.items[?(@.check)].name", paths.present(root), List.of("a", "b"));
        assertEquals(2, a.reads);
        assertEquals(2, b.reads);
        check(root, "$.items[?(length(@.encoded) == null)].name", paths.atomic(root), List.of("a", "b"));
        check(root, "$.items[?(@.encoded[0])].name", paths.atomicChild(root), List.of());
        check(root, "$.items[?(@.time == null)].name", paths.nil(root), List.of("b"));
        check(root, "$.items[?(@.encoded == $.items[0].encoded)].name", paths.atomicEquals(root), List.of("a"));
        check(root, "$.items[?(@.encoded == ['x'])].name", paths.atomicNotArray(root), List.of());
        check(root, "$.items[?(@.extra.time == null)].name", paths.missingNotNull(root), List.of());
        assertSame(a.time, JsonPath.parse("$.items[0].time").getNode(root));
        assertEquals(8, JsonPath.parse("$.items[0].day.length()").eval(root, Integer.class));
    }

    private static void check(Root root, String path, List<String> compiled, List<String> expected) {
        assertEquals(expected, compiled);
        assertEquals(expected, JsonPath.parse(path).find(root, String.class));
    }
}
