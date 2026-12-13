package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledRootAnnotationExclusivityProcessorTest {

    private static final String[] ROOT_ANNOTATIONS = {
            "org.sjf4j.annotation.path.CompiledNavigator",
            "org.sjf4j.annotation.mapping.CompiledMapper",
            "org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper",
            "org.sjf4j.annotation.binding.CompiledBinder",
            "org.sjf4j.annotation.schema.CompiledValidator"
    };

    @Test
    void rejectsEveryPairAndMultipleRootAnnotationsOnceWithoutGeneratingImplementations() throws Exception {
        Map<String, String> sources = new java.util.LinkedHashMap<>();
        List<String> conflictingTypes = new ArrayList<>();
        int index = 0;
        for (int i = 0; i < ROOT_ANNOTATIONS.length; i++) {
            for (int j = i + 1; j < ROOT_ANNOTATIONS.length; j++) {
                String name = "Conflict" + index++;
                sources.put("fixture/" + name + ".java",
                        "package fixture; "
                                + "@" + ROOT_ANNOTATIONS[i] + " "
                                + "@" + ROOT_ANNOTATIONS[j] + " "
                                + "interface " + name + " {}");
                conflictingTypes.add(name);
            }
        }

        sources.put("fixture/ConflictAll.java",
                "package fixture; "
                        + "@" + ROOT_ANNOTATIONS[0] + " "
                        + "@" + ROOT_ANNOTATIONS[1] + " "
                        + "@" + ROOT_ANNOTATIONS[2] + " "
                        + "@" + ROOT_ANNOTATIONS[3] + " "
                        + "@" + ROOT_ANNOTATIONS[4] + " "
                        + "interface ConflictAll {}");
        conflictingTypes.add("ConflictAll");

        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                sources, CodegenProcessor.class);

        assertFalse(result.success);
        String diagnostics = result.diagnostics();
        assertEquals(conflictingTypes.size(),
                occurrences(diagnostics, "An interface cannot declare multiple Compiled root annotations"),
                diagnostics);
        for (String type : conflictingTypes) {
            assertFalse(Files.exists(result.generated.resolve("fixture/" + type + "_Impl.java")),
                    "Invalid root combination must not generate " + type + "_Impl.java");
        }
    }

    @Test
    void acceptsAnInterfaceWithExactlyOneCompiledRootAnnotation() throws Exception {
        String validator = "package fixture; "
                + "@org.sjf4j.annotation.schema.CompiledValidator(fallback=false) "
                + "interface Validator { "
                + "@org.sjf4j.annotation.schema.ValidJsonSchema(\"{\\\"type\\\":\\\"string\\\"}\") "
                + "boolean isValid(String value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Validator.java", validator), CodegenProcessor.class);

        assertTrue(result.success, result.diagnostics());
        assertTrue(Files.exists(result.generated.resolve("fixture/Validator_Impl.java")));
    }

    private static int occurrences(String text, String part) {
        int result = 0;
        for (int i = 0; (i = text.indexOf(part, i)) >= 0; i += part.length()) result++;
        return result;
    }
}
