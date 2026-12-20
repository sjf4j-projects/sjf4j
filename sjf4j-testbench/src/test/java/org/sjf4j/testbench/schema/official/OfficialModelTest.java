package org.sjf4j.testbench.schema.official;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.compiler.codegen.OfficialModelCompiler;
import org.sjf4j.schema.SchemaDialect;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Full official validation suite through dynamic model generation and typed validation. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public final class OfficialModelTest {
    private final List<OfficialSuiteSummary.Row> rows = new ArrayList<>();
    private final List<Stats> summaries = new ArrayList<>();

    @Test
    void testDraft7() throws Exception {
        run(SchemaDialect.DRAFT_07);
    }

    @Test
    void testDraft2019_09() throws Exception {
        run(SchemaDialect.DRAFT_2019_09);
    }

    @Test
    void testDraft2020_12() throws Exception {
        run(SchemaDialect.DRAFT_2020_12);
    }

    private void run(SchemaDialect dialect) throws Exception {
        Path root = Path.of(System.getProperty("sjf4j.schema.officialTestRoot",
                "build/official-json-schema-tests/suite"));
        Path directory = root.resolve("validation/tests");
        assertTrue(Files.isDirectory(directory), "Download the official suite first: " + directory);
        assertTrue(Files.isRegularFile(directory.resolve(OfficialTestPolicy.FORMAT_VOCABULARY)),
                "Missing format assertion vocabulary fixture");
        List<Path> files;
        try (Stream<Path> entries = Files.walk(directory)) {
            files = entries.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        Stats required = new Stats(dialect, "REQUIRED");
        Stats optional = new Stats(dialect, "OPTIONAL");
        List<Map<String, Object>> details = new ArrayList<>();
        for (Path path : files) {
            String file = directory.relativize(path).toString().replace('\\', '/');
            Stats stats = OfficialTestPolicy.isRequired(file) ? required : optional;
            JsonArray groups = OfficialFixtures.readObject(path).getJsonArray("tests");
            List<OfficialModelCompiler.Spec> specs = new ArrayList<>();
            Map<String, JsonObject> selected = new LinkedHashMap<>();
            for (int i = 0; i < groups.size(); i++) {
                JsonObject group = groups.getJsonObject(i);
                if (!OfficialCompatibility.matches(group.getString("compatibility"), dialect)) continue;
                String key = file + "#" + i;
                Object external = group.getNode("externalSchemas");
                specs.add(new OfficialModelCompiler.Spec(key, OfficialFixtures.json(group.getNode("schema")),
                        external == null ? "" : OfficialFixtures.json(external), dialect));
                selected.put(key, group);
            }
            if (specs.isEmpty()) continue;
            stats.files++;
            stats.groups += specs.size();
            Map<String, OfficialModelCompiler.Outcome> outcomes = OfficialModelCompiler.compile(specs);
            for (OfficialModelCompiler.Spec spec : specs) {
                JsonObject group = selected.get(spec.key());
                OfficialModelCompiler.Outcome outcome = outcomes.get(spec.key());
                int models = outcome.modelClasses();
                stats.modelClasses += models;
                if (models != 0 && outcome.error() == null) stats.modelGroups++;
                boolean strict = OfficialTestPolicy.formatAssertion(group.getJsonArray("tags"));
                JsonArray tests = group.getJsonArray("tests");
                assertTrue(tests.size() > 0, "empty group " + spec.key());
                stats.cases += tests.size();
                for (int j = 0; j < tests.size(); j++) {
                    JsonObject test = tests.getJsonObject(j);
                    boolean expected = test.getBoolean("valid");
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("suite", stats.suite);
                    detail.put("group", spec.key());
                    detail.put("groupDescription", group.getString("description", ""));
                    detail.put("test", j);
                    detail.put("description", test.getString("description", ""));
                    detail.put("expected", expected);
                    detail.put("modelClasses", models);
                    String status;
                    if (outcome.error() != null) {
                        status = "COMPILE_ERROR";
                        detail.put("error", outcome.error());
                        stats.errors++;
                    } else {
                        try {
                            Object data = test.get("data"); // JSON null is a real case.
                            OfficialModelCompiler.Result result = outcome.validate(data, OfficialFixtures.json(data), strict);
                            detail.put("raw", result.raw());
                            detail.put("actual", result.actual());
                            detail.put("replayed", result.replayed());
                            detail.put("plannedReplay", result.plannedReplay());
                            if (result.replayed()) {
                                stats.replayGroups.add(spec.key());
                                stats.replayCases++;
                                if (result.plannedReplay()) stats.plannedReplayCases++;
                                if (expected) {
                                    stats.validReplayCases++;
                                    if (result.plannedReplay()) stats.plannedValidReplayCases++;
                                }
                            } else if (models != 0) {
                                stats.modelGroupCasesWithoutReplay++;
                            }
                            if (result.raw() != result.actual()) stats.rawMismatches++;
                            if (expected == result.actual() && expected == result.raw()) {
                                status = "PASS";
                                stats.passed++;
                            } else {
                                status = "FAIL";
                                stats.failed++;
                            }
                        } catch (RuntimeException | LinkageError | StackOverflowError e) {
                            status = "EXEC_ERROR";
                            stats.errors++;
                            detail.put("error", e.toString());
                        }
                    }
                    detail.put("status", status);
                    details.add(detail);
                    if (!"PASS".equals(status) && (stats == required || (detail.containsKey("raw") && !java.util.Objects.equals(detail.get("raw"), detail.get("actual"))))) {
                        System.out.printf("[%s] %s %s%n", dialect, spec.key(), detail);
                    }
                }
            }
        }

        assertEquals(required.cases + optional.cases, details.size(), "Unaccounted model cases");
        Path report = Path.of(System.getProperty("sjf4j.schema.officialModelReportRoot",
                "build/reports/officialModel")).resolve(dialect.name());
        Files.createDirectories(report);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("revision", Files.readString(root.resolve("OFFICIAL_TEST_SUITE_REV")).trim());
        summary.put("dialect", dialect.name());
        summary.put("required", required.asMap());
        summary.put("optional", optional.asMap());
        ObjectMapper mapper = new ObjectMapper();
        mapper.writerWithDefaultPrettyPrinter().writeValue(report.resolve("summary.json").toFile(), summary);
        mapper.writerWithDefaultPrettyPrinter().writeValue(report.resolve("details.json").toFile(), details);
        for (Stats stats : new Stats[]{required, optional}) {
            rows.add(OfficialSuiteSummary.row(dialect.name(), stats.suite, stats.files, stats.groups,
                    stats.cases, stats.replayGroups.size(), stats.passed, stats.failed, stats.errors));
            summaries.add(stats);
        }
        assertTrue(required.cases > 0, "No required model cases for " + dialect);
        assertEquals(required.cases, required.passed + required.failed + required.errors);
        assertEquals(required.cases, required.passed, dialect + ": required model validation failed; " + report);
        // Optional assertion failures may match the Runtime baseline, but
        // projection must not introduce any new semantic or execution errors.
        assertEquals(0, required.rawMismatches + optional.rawMismatches, dialect + ": model/raw disagreement; " + report);
        assertEquals(0, optional.errors, dialect + ": optional model execution error; " + report);
        assertEquals(0, required.unexpectedValidReplayCases() + optional.unexpectedValidReplayCases(),
                dialect + ": unexpected valid document replay; " + report);
        assertTrue(required.modelGroups > 0, dialect + ": no specialized model was exercised; " + report);
    }

    @AfterAll
    void summary() {
        OfficialSuiteSummary.print("Model Compiled (Fallback = groups with full document replay)", rows);
        System.out.println("Model projection coverage (model groups = groups emitting at least one POJO/JOJO class)");
        for (Stats stats : summaries) {
            System.out.printf("%s %s: %s%n", stats.dialect, stats.suite, stats.asMap());
        }
    }

    private static final class Stats {
        final SchemaDialect dialect;
        final String suite;
        final Set<String> replayGroups = new LinkedHashSet<>();
        int files, groups, cases, passed, failed, errors, modelGroups, modelClasses;
        int replayCases, validReplayCases, plannedReplayCases, plannedValidReplayCases;
        int modelGroupCasesWithoutReplay, rawMismatches;

        Stats(SchemaDialect dialect, String suite) {
            this.dialect = dialect;
            this.suite = suite;
        }

        int unexpectedValidReplayCases() { return validReplayCases - plannedValidReplayCases; }

        Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("files", files);
            result.put("groups", groups);
            result.put("cases", cases);
            result.put("passed", passed);
            result.put("failed", failed);
            result.put("errors", errors);
            result.put("modelGroups", modelGroups);
            result.put("modelClasses", modelClasses);
            result.put("replayGroups", replayGroups.size());
            result.put("replayCases", replayCases);
            result.put("validReplayCases", validReplayCases);
            result.put("plannedReplayCases", plannedReplayCases);
            result.put("plannedValidReplayCases", plannedValidReplayCases);
            result.put("unexpectedValidReplayCases", unexpectedValidReplayCases());
            result.put("modelGroupCasesWithoutReplay", modelGroupCasesWithoutReplay);
            result.put("rawMismatches", rawMismatches);
            return result;
        }
    }
}
