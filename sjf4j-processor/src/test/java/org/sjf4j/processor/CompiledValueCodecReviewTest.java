package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.value.ValueRegistry;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Contracts shared by runtime and compiled ValueCodec resolution. */
class CompiledValueCodecReviewTest {

    @Test
    void rejectsUnknownDiscoveredCodecFormatAtCompileTime() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Bean.java",
                "package fixture; import org.sjf4j.annotation.node.NodeProperty; "
                + "import java.time.Instant; public class Bean { "
                + "@NodeProperty(valueFormat=\"misspelled\") "
                + "public Instant when; }",
                "fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; "
                + "import java.io.IOException; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                + "@Read Bean read(String json) throws IOException; }"
        ), CodegenProcessor.class);

        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Unknown @NodeProperty valueFormat 'misspelled'"),
                result.diagnostics());
    }

    @Test
    void codecRegisteredForParentAlsoCompilesForSubclassWrites() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Parent.java",
                "package fixture; public class Parent { "
                + " public String text; public Parent(String text) { this.text=text; } }");
        sources.put("fixture/Child.java",
                "package fixture; public class Child extends Parent { "
                + " public Child(String text) { super(text); } }");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "@org.sjf4j.annotation.node.NodeRegistry public interface Codecs { "
                + "@NodeValue public static final ValueCodec<Parent,String> CODEC = "
                + "new ValueCodec.SimpleValueCodec<>(Parent.class, String.class, "
                + "x -> x.text, Parent::new); }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; "
                + "import java.io.IOException; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                + "@Write String write(Child value) throws IOException; }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String source = compiled.generatedSource("fixture/Binder_Impl.java");
        assertTrue(source.contains("requireRegisteredValueInfo"), source);
        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.Codecs")
                    .getField("CODEC").get(null), "", false);
            Class<?> child = loader.loadClass("fixture.Child");
            Class<?> binder = loader.loadClass("fixture.Binder_Impl");
            Object object = child.getConstructor(String.class).newInstance("inherited");
            assertEquals("\"inherited\"", binder.getMethod("write", child)
                    .invoke(binder.getConstructor().newInstance(), object));
        }
    }

    @Test
    void externalTreeTakesPrecedenceOverAnAnnotatedCodecDeclaration() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Codecs.java",
                "package fixture; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "import com.google.gson.JsonElement; import com.google.gson.JsonNull; "
                + "@org.sjf4j.annotation.node.NodeRegistry public interface Codecs { "
                + "@NodeValue public static final ValueCodec<JsonElement,String> CODEC = "
                + "new ValueCodec.SimpleValueCodec<>(JsonElement.class, "
                + "String.class, Object::toString, value -> JsonNull.INSTANCE); }",
                "fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; "
                + "import java.io.IOException; "
                + "import com.google.gson.JsonElement; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                + "@Write String write(JsonElement value) "
                + "throws IOException; }"
        ), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        assertFalse(source.contains("requireRegisteredValueInfo"), source);
    }

    @Test
    void singleShapeNullRespectsDefaultInCompiledBinder() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tag.java",
                "package fixture; public final class Tag { "
                + "public final String origin; public Tag(String origin) { this.origin = origin; } }");
        sources.put("fixture/TagCodec.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "public final class TagCodec implements ValueCodec<Tag,Long> { "
                + "private final String label; public TagCodec(String label) { this.label = label; } "
                + "public Long valueToRaw(Tag value) { return 1L; } "
                + "public Tag rawToValue(Long raw) { "
                + "return new Tag(label + (raw == null ? \"-null\" : \"-number\")); } "
                + "public Class<Tag> valueClazz() { return Tag.class; } "
                + "public Class<Long> rawClazz() { return Long.class; } }");
        sources.put("fixture/FirstCodecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "@org.sjf4j.annotation.node.NodeRegistry public interface FirstCodecs { "
                + "@NodeValue(format=\"first\") public static final ValueCodec<Tag,Long> FIRST = "
                + "new TagCodec(\"first\"); }");
        sources.put("fixture/DefaultCodecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "@org.sjf4j.annotation.node.NodeRegistry public interface DefaultCodecs { "
                + "@NodeValue(format=\"second\",defaultCodec=true) "
                + "public static final ValueCodec<Tag,Long> SECOND = new TagCodec(\"default\"); }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; "
                + "@CompiledBinder(backend=Backend.SIMPLE, registries={FirstCodecs.class,DefaultCodecs.class}) public interface Binder { "
                + "@Read Tag read(String json) throws java.io.IOException; }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Binder_Impl.java");
        assertFalse(generated.contains("Null.rawToValue(null)"), generated);
        assertTrue(generated.contains(".multiples"), generated);

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.FirstCodecs")
                    .getField("FIRST").get(null), "first", false);
            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.DefaultCodecs")
                    .getField("SECOND").get(null), "second", true);
            Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
            Object binder = binderType.getConstructor().newInstance();
            Object nullValue = binderType.getMethod("read", String.class).invoke(binder, "null");
            Object numberValue = binderType.getMethod("read", String.class).invoke(binder, "7");
            assertEquals("default-null", nullValue.getClass().getField("origin").get(nullValue));
            assertEquals("default-number", numberValue.getClass().getField("origin").get(numberValue));
        }
    }
}
