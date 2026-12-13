package org.sjf4j.processor.schema;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.ProcessorContext;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.schema.SchemaDialect;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SchemaResourceResolverTest {

    @Test
    void reusesOnlyEquivalentBindings(@TempDir Path directory) throws Exception {
        Path root = directory.resolve("root.json");
        Files.writeString(root, "{\"$ref\":\"https://example.test/value\",\"$defs\":{\"other\":false}}");
        String uri = root.toUri().toString();
        String stringMapping = "{\"https://example.test/value\":{\"type\":\"string\"}}";
        String numberMapping = "{\"https://example.test/value\":{\"type\":\"number\"}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.ValidJsonSchema; "
                + "public interface Check { "
                + binding(uri, stringMapping) + "boolean first(Object value); "
                + binding(uri, stringMapping) + "void second(String value); "
                + binding(uri, numberMapping) + "boolean different(Object value); "
                + binding(uri + "#/$defs/other", stringMapping) + "boolean fragment(Object value); "
                + "@ValidJsonSchema(\"true\") boolean inline(Object value); }";
        JavaFileObject input = new SimpleJavaFileObject(URI.create("string:///fixture/Check.java"),
                JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return source;
            }
        };
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        Map<String, SchemaResourceResolver.Snapshot> observed = new HashMap<>();
        AbstractProcessor processor = new AbstractProcessor() {
            @Override public Set<String> getSupportedAnnotationTypes() {
                return Collections.singleton("*");
            }

            @Override public SourceVersion getSupportedSourceVersion() {
                return SourceVersion.latestSupported();
            }

            @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
                if (round.processingOver()) return false;
                TypeElement owner = processingEnv.getElementUtils().getTypeElement("fixture.Check");
                SchemaResourceResolver resolver = new SchemaResourceResolver(
                        new ProcessorContext(processingEnv).forInterface(owner), RegexEngine.DEFAULT,
                        SchemaDialect.DRAFT_2020_12);
                for (Element method : owner.getEnclosedElements()) {
                    ValidJsonSchema annotation = method.getAnnotation(ValidJsonSchema.class);
                    if (annotation == null) continue;
                    String name = method.getSimpleName().toString();
                    SchemaResourceResolver.Snapshot snapshot = resolver.resolve(
                            annotation, "fixture.Check", "fixture.Check/" + name, method);
                    observed.put(name, snapshot);
                    if (name.equals("inline")) {
                        assertSame(snapshot, resolver.resolve(annotation, "fixture.Check", "fixture.Check/inline", method));
                        assertNotSame(snapshot, resolver.resolve(annotation, "fixture.Check", "fixture.Check/other", method));
                    }
                }
                return false;
            }
        };
        try (javax.tools.StandardJavaFileManager manager = compiler.getStandardFileManager(null, null, null)) {
            JavaCompiler.CompilationTask task = compiler.getTask(null, manager, null,
                    java.util.Arrays.asList("-proc:only", "-classpath", System.getProperty("java.class.path")),
                    null, Collections.singletonList(input));
            task.setProcessors(Collections.singletonList(processor));
            assertTrue(task.call());
        }
        assertEquals(5, observed.size());
        SchemaResourceResolver.Snapshot shared = observed.get("first");
        assertSame(shared, observed.get("second"));
        assertNotSame(shared, observed.get("different"));
        assertNotSame(shared, observed.get("fragment"));
        assertTrue(shared.selectedPlan.isValid("ok"));
        assertFalse(shared.selectedPlan.isValid(1));
        assertTrue(observed.get("different").selectedPlan.isValid(1));
        assertFalse(observed.get("fragment").selectedPlan.isValid("ok"));
    }

    private static String binding(String ref, String external) {
        return "@ValidJsonSchema(ref=" + JavaWriter.stringLiteral(ref)
                + ", externalSchemas=" + JavaWriter.stringLiteral(external) + ") ";
    }
}
