package org.sjf4j.testbench.schema.official;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class OfficialCompiledGeneratorTest {
    @TempDir
    Path directory;

    @Test
    void generatesExactSchemasAndExternalResourcesForAllDrafts() throws Exception {
        Path suite = directory.resolve("suite");
        Path input = Files.createDirectories(suite.resolve("validation/tests"));
        Files.writeString(input.resolve("numbers.json"), """
                {"tests":[
                  {"schema":{"maximum":1.00000000000000001,
                             "minimum":-9223372036854775808123456789},
                   "externalSchemas":{"https://example.test/numbers":{"multipleOf":0.00000000000000000001}},
                   "tests":[{"data":1,"valid":true}]},
                  {"compatibility":"=2020","schema":false,"tests":[{"data":null,"valid":false}]}
                ]}
                """);
        Path optional = Files.createDirectories(input.resolve("optional"));
        Files.writeString(optional.resolve("format-assertion.json"),
                """
                {"tests":[{"schema":true,"tests":[{"data":null,"valid":true}]}]}
                """);
        Files.writeString(optional.resolve("diagnostic.json"),
                """
                {"tests":[{"schema":{"const":["ok"]},"tests":[{"data":["ok"],"valid":true}]}]}
                """);

        Path output = directory.resolve("generated");
        OfficialCompiledGenerator.generate(suite, output);
        for (String draft : new String[]{"draft7", "draft2019-09", "draft2020-12"}) {
            Path generated = output.resolve(draft);
            Path resources = generated.resolve("resources/official").resolve(draft);
            Map<?, ?> schema = (Map<?, ?>) OfficialFixtures.readNode(resources.resolve("numbers/000.json"));
            assertEquals(new BigDecimal("1.00000000000000001"), schema.get("maximum"));
            assertEquals(new BigInteger("-9223372036854775808123456789"), schema.get("minimum"));
            Map<?, ?> external = (Map<?, ?>) OfficialFixtures.readNode(
                    resources.resolve("external/numbers/000.json"));
            Map<?, ?> externalSchema = (Map<?, ?>) external.get("https://example.test/numbers");
            assertEquals(new BigDecimal("0.00000000000000000001"), externalSchema.get("multipleOf"));
            boolean latest = "draft2020-12".equals(draft);
            assertEquals(!latest, schema.containsKey("$schema"));
            assertEquals(schema.get("$schema"), externalSchema.get("$schema"));
            assertEquals(latest, Files.exists(resources.resolve("numbers/001.json")));
            if (latest) assertEquals(Boolean.FALSE, OfficialFixtures.readNode(resources.resolve("numbers/001.json")));
            assertEquals(Boolean.TRUE, OfficialFixtures.readNode(resources.resolve("optional/format-assertion/000.json")));
            assertTrue(Files.exists(resources.resolve("optional/diagnostic/000.json")));
            assertEquals("files=3\ngroups=" + (latest ? 4 : 3) + "\ntests=" + (latest ? 4 : 3) + "\n",
                    Files.readString(generated.resolve("counts.properties")));
            String manifest = Files.readString(generated.resolve("index.tsv"));
            assertTrue(manifest.contains("numbers.json\t0\tOfficialNumbersG000\t1\tREQUIRED\n"));
            assertTrue(manifest.contains("optional/diagnostic.json\t0\tOfficialOptionalDiagnosticG000\t1\tOPTIONAL\n"));
            Path java = generated.resolve("java/org/sjf4j/testbench/schema/official/generated");
            String strict = Files.readString(java.resolve("OfficialNumbersG000.java"));
            String fallback = Files.readString(java.resolve("OfficialNumbersG000Fallback.java"));
            assertTrue(strict.contains("@CompiledValidator(fallback = false)"));
            assertTrue(fallback.contains("@CompiledValidator(fallback = true)"));
            assertTrue(strict.contains("externalSchemasRef = \"classpath:/official/" + draft
                    + "/external/numbers/000.json\""));
            assertTrue(strict.contains("extends DynamicValidator"));
            assertTrue(strict.contains("boolean isValid("));
            assertFalse(strict.contains("void requireValid("));
            String streaming = Files.readString(java.resolve("OfficialNumbersG000Streaming.java"));
            assertTrue(streaming.contains("@CompiledValidator(backend = Backend.SIMPLE, fallback = false)"));
            String streamingFallback = Files.readString(java.resolve("OfficialNumbersG000StreamingFallback.java"));
            assertTrue(streamingFallback.contains("@CompiledValidator(backend = Backend.SIMPLE, fallback = true)"));
            assertTrue(streaming.contains("isValid(@Input String input, boolean strictFormat)"));
            assertFalse(streaming.contains("requireValid("));
            assertTrue(streaming.contains("externalSchemasRef = \"classpath:/official/" + draft
                    + "/external/numbers/000.json\""));
            List<OfficialCaseRunner.Spec> specs = OfficialCaseRunner.readIndex(generated, Collections.emptySet());
            try (OfficialCaseRunner runner = new OfficialCaseRunner(generated)) {
                runner.compileAll(specs, true);
                for (OfficialCaseRunner.Spec spec : specs) {
                    assertNull(runner.compilationError(spec), spec.key());
                    assertEquals("DIRECT", runner.compilationMode(spec));
                    if ("numbers.json".equals(spec.file) && spec.group == 0) {
                        assertTrue(runner.validate(spec, 1, false));
                        assertFalse(runner.validate(spec, 2, false));
                    }
                    if ("optional/diagnostic.json".equals(spec.file)) {
                        assertTrue(spec.optional);
                        assertTrue(runner.validate(spec, List.of("ok"), false));
                    }
                }
            }
            try (OfficialCaseRunner runner = new OfficialCaseRunner(generated, true)) {
                runner.compileAll(specs, false);
                for (OfficialCaseRunner.Spec spec : specs) {
                    assertNull(runner.compilationError(spec), spec.key());
                    if ("optional/diagnostic.json".equals(spec.file)) {
                        assertEquals("FALLBACK", runner.compilationMode(spec));
                        assertTrue(runner.directCompilationError(spec).contains("requires materialization"));
                        assertTrue(runner.validate(spec, List.of("ok"), false));
                        assertFalse(runner.validate(spec, List.of("other"), false));
                        continue;
                    }
                    assertEquals("STREAMING", runner.compilationMode(spec));
                    assertNull(runner.directCompilationError(spec));
                    if ("numbers.json".equals(spec.file) && spec.group == 0) {
                        assertTrue(runner.validate(spec, new BigDecimal("1.00000000000000001"), false));
                        assertFalse(runner.validate(spec, new BigDecimal("1.00000000000000002"), false));
                    }
                    if ("optional/diagnostic.json".equals(spec.file)) {
                        assertTrue(spec.optional);
                        assertTrue(runner.validate(spec, "ok", false));
                    }
                }
            }
        }
    }
}
