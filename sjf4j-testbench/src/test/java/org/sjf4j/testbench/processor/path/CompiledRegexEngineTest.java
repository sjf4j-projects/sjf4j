package org.sjf4j.testbench.processor.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompiledRegexEngineTest {
    record Item(String name, String pattern) {}
    record Root(List<Item> items) {}

    static final class CountingEngine implements RegexEngine {
        final AtomicInteger compilations = new AtomicInteger();

        @Override
        public Regex create(String expression, int flags) {
            compilations.incrementAndGet();
            if ("reject".equals(expression)) throw new RegexRejectedException("rejected");
            if ("invalid".equals(expression)) throw new RegexCompileException("invalid");
            if ("bug".equals(expression)) throw new IllegalArgumentException("engine bug");
            // "*Alice" is intentionally valid in this custom engine, but not in JDK.
            return RegexEngine.JDK_ENGINE.create("*Alice".equals(expression) ? "Alice" : expression, flags);
        }
    }

    @CompiledNavigator(fallback = true)
    interface Custom {
        CountingEngine CUSTOM = new CountingEngine();

        @FindByPath("$.items[?(@.name =~ /*Alice/i)].name")
        List<String> operator(Root root);

        @FindByPath("$.items[?match(@.name, '*Alice')].name")
        List<String> match(Root root);

        @FindByPath("$.items[?search(@.name, '*Alice')].name")
        List<String> search(Root root);

        @FindByPath("$.items[?search(@.name, @.pattern)].name")
        List<String> dynamic(Root root);

        @FindByPath("$.items[?match(@.name, 'invalid')].name")
        List<String> invalid(Root root);

        @FindByPath("$.items[?@.name.match('*Alice')].name")
        List<String> fallback(Root root);
    }

    @CompiledNavigator
    interface Default {
        @FindByPath("$[?match(@.name, '[')].name")
        List<Object> invalid(JsonArray root);

        @FindByPath("$[?match(@.name, 'Alice')].name")
        List<Object> match(JsonArray root);

        @FindByPath("$[?search(@.name, @.pattern)].name")
        List<Object> dynamic(JsonArray root);

        @FindByPath("$[?(@.name =~ /Alice/)].name")
        List<Object> operator(JsonArray root);
    }

    @Test
    void customEngineIsSharedByCompiledPredicatesAndFallback() {
        Custom paths = CompiledInstances.create(Custom.class);
        int initialized = Custom.CUSTOM.compilations.get();
        assertEquals(5, initialized);
        Root root = new Root(Arrays.asList(
                new Item("Alice", "*Alice"),
                new Item("alice", "invalid"),
                new Item("xAlice", null),
                new Item("Bob", null),
                new Item(null, "reject")));
        for (int i = 0; i < 2; i++) {
            assertEquals(List.of("Alice", "alice", "xAlice"), paths.operator(root));
            assertEquals(List.of("Alice"), paths.match(root));
            assertEquals(List.of("Alice", "xAlice"), paths.search(root));
            assertTrue(paths.invalid(root).isEmpty());
            assertEquals(List.of("Alice"), paths.fallback(root));
        }
        assertEquals(initialized, Custom.CUSTOM.compilations.get());
        assertEquals(List.of("Alice"), paths.dynamic(root));
        assertEquals(initialized + 2, Custom.CUSTOM.compilations.get());
        assertThrows(RegexRejectedException.class, () -> paths.dynamic(
                new Root(List.of(new Item("Alice", "reject")))));
        assertThrows(IllegalArgumentException.class, () -> paths.dynamic(
                new Root(List.of(new Item("Alice", "bug")))));
    }

    @Test
    void defaultGuardRejectsDynamicPatterns() {
        Default paths = CompiledInstances.create(Default.class);
        JsonArray input = JsonArray.of(JsonObject.of("name", "a", "pattern", "(a+)+"));
        assertThrows(RegexRejectedException.class, () -> paths.dynamic(input));
    }

    @Test
    void defaultEnginePreservesRuntimeSemanticsForDynamicNodes() {
        Default paths = CompiledInstances.create(Default.class);
        JsonArray input = JsonArray.of(
                JsonObject.of("name", "Alice", "pattern", "A.*"),
                JsonObject.of("name", "Bob", "pattern", "["),
                JsonObject.of("name", 123, "pattern", ".*"),
                JsonObject.of("name", "Cara", "pattern", 123),
                JsonObject.of("name", "Dylan", "pattern", null),
                JsonObject.of("name", "missing"),
                JsonObject.of("pattern", ".*"),
                JsonObject.of("name", JsonArray.of("Alice"), "pattern", ".*"));
        assertTrue(paths.invalid(input).isEmpty());
        assertEquals(List.of("Alice"), paths.match(input));
        assertEquals(List.of("Alice"), paths.dynamic(input));
        assertEquals(JsonPath.parse("$[?(@.name =~ /Alice/)].name").find(input, Object.class),
                paths.operator(input));
    }
}
