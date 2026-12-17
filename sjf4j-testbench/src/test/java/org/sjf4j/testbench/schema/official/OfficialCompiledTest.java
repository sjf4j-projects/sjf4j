package org.sjf4j.testbench.schema.official;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonType;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * SJF4J-required and diagnostic optional official Draft-07, 2019-09, and 2020-12 instances,
 * bound to schemas at annotation-processing time rather than a runtime-only plan.
 *
 * <p>Compilation failures are reported per group and do not prevent other
 * groups from compiling. No invalid instances (including JSON null) are skipped.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public final class OfficialCompiledTest {

    /**
     * Identify explicit fallbacks by file and group description so inserting an
     * upstream group cannot transfer a fallback to a different schema. Add an
     * entry only after confirming a specific direct compilation limitation.
     * The runner probes every fallback for stale entries.
     */
    private static Set<String> fallbackDescriptions(String draft) {
        Set<String> groups = new LinkedHashSet<>();
        if ("draft7".equals(draft)) return groups;
        fallback(groups, "not.json", "collect annotations inside a 'not', even if collection is disabled");
        fallback(groups, "ref.json", "ref creates new scope when adjacent to keywords");
        fallback(groups, "unevaluatedItems.json", "unevaluatedItems with nested items");
        fallback(groups, "unevaluatedProperties.json",
                "unevaluatedProperties with nested unevaluatedProperties",
                "unevaluatedProperties with anyOf",
                "unevaluatedProperties with oneOf",
                "unevaluatedProperties with if/then/else",
                "unevaluatedProperties with if/then/else, then not defined",
                "unevaluatedProperties with if/then/else, else not defined",
                "unevaluatedProperties with dependentSchemas",
                "unevaluatedProperties can't see inside cousins",
                "unevaluatedProperties can't see inside cousins (reverse order)",
                "nested unevaluatedProperties, outer false, inner true, properties outside",
                "nested unevaluatedProperties, outer false, inner true, properties inside",
                "nested unevaluatedProperties, outer true, inner false, properties outside",
                "nested unevaluatedProperties, outer true, inner false, properties inside",
                "cousin unevaluatedProperties, true and false, true with properties",
                "cousin unevaluatedProperties, true and false, false with properties",
                "property is evaluated in an uncle schema to unevaluatedProperties",
                "in-place applicator siblings, allOf has unevaluated",
                "in-place applicator siblings, anyOf has unevaluated",
                "unevaluatedProperties + single cyclic ref",
                "unevaluatedProperties + ref inside allOf / oneOf",
                "dynamic evaluation inside nested refs",
                "unevaluatedProperties can see annotations from if without then and else",
                "dependentSchemas with unevaluatedProperties",
                "unevaluatedProperties alongside unevaluatedItems");
        if ("draft2019-09".equals(draft)) {
            fallback(groups, "unevaluatedItems.json",
                    "unevaluatedItems with nested unevaluatedItems",
                    "unevaluatedItems with anyOf",
                    "unevaluatedItems with oneOf",
                    "unevaluatedItems with if/then/else",
                    "unevaluatedItems with $recursiveRef",
                    "unevaluatedItems can't see inside cousins",
                    "item is evaluated in an uncle schema to unevaluatedItems",
                    "unevaluatedItems can see annotations from if without then and else");
            fallback(groups, "unevaluatedProperties.json",
                    "unevaluatedProperties with $recursiveRef");
            fallback(groups, "vocabulary.json",
                    "schema that uses custom metaschema with no validation vocabulary (recursive anchor)",
                    "ignore unrecognized optional vocabulary");
            return groups;
        }
        if ("draft2020-12".equals(draft)) {
            // Adjacent $ref and $dynamicRef assertions require runtime evaluation.
            fallback(groups, "dynamicRef.json",
                    "strict-tree schema, guards against misspelled properties (2020)",
                    "$dynamicRef alongside $ref (2020)");
            fallback(groups, "unevaluatedItems.json",
                    "unevaluatedItems with nested unevaluatedItems (prefixItems)",
                    "unevaluatedItems with anyOf (prefixItems)",
                    "unevaluatedItems with oneOf (prefixItems)",
                    "unevaluatedItems with if/then/else (prefixItems)",
                    "unevaluatedItems with $dynamicRef (2020-12)",
                    "unevaluatedItems can't see inside cousins (prefixItems)",
                    "item is evaluated in an uncle schema to unevaluatedItems (prefixItems)",
                    "unevaluatedItems depends on adjacent contains",
                    "unevaluatedItems depends on multiple nested contains",
                    "unevaluatedItems and contains interact to control item dependency relationship",
                    "unevaluatedItems with minContains = 0",
                    "unevaluatedItems can see annotations from if without then and else (prefixItems)");
            fallback(groups, "unevaluatedProperties.json",
                    "unevaluatedProperties with $dynamicRef (2020)");
            fallback(groups, "vocabulary.json",
                    "schema that uses custom metaschema with no validation vocabulary",
                    "ignore unrecognized optional vocabulary (dynamic anchor)");
            // Custom metaschema vocabulary interpretation is currently runtime-only.
            fallback(groups, OfficialTestPolicy.FORMAT_VOCABULARY,
                    "schema that uses custom metaschema with format-assertion: false",
                    "schema that uses custom metaschema with format-assertion: true");
            return groups;
        }
        throw new IllegalArgumentException("Unsupported official draft: " + draft);
    }

    private static final String TEST_ROOT = "sjf4j.schema.officialTestRoot";
    private static final String GENERATED_ROOT = "sjf4j.schema.officialGeneratedRoot";
    private static final List<String> ALL_DRAFTS = List.of(
            "draft7", "draft2019-09", "draft2020-12");

    private String draft;
    private boolean streaming;
    private final List<OfficialCompiledTest> runs = new ArrayList<>();
    private boolean initialized;

    private List<String> selectedDrafts() {
        String selected = mainDialect == null ? "all" : mainDialect;
        if ("all".equals(selected)) return ALL_DRAFTS;
        if (!ALL_DRAFTS.contains(selected)) {
            throw new IllegalArgumentException("Invalid official compiled draft: " + selected);
        }
        return List.of(selected);
    }

    private static void fallback(Set<String> groups, String file, String... descriptions) {
        for (String description : descriptions) {
            String key = file + ": " + description;
            if (!groups.add(key)) {
                throw new IllegalArgumentException("Duplicate fallback group: " + key);
            }
        }
    }

    private OfficialCaseRunner runner;
    private OfficialCaseReport report;
    private int expectedTests;
    private Path reportDir;
    private String revision;
    private String selection;

    // Standalone Main arguments; the JUnit/Gradle entrypoint always runs every draft and case.
    private String mainDialect;
    private String mainFile;
    private int mainGroup = -1;
    private int mainCase = -1;

    /**
     * Standalone runner invoked by OfficialCompiledMain (run that class as an Application).
     *
     * <p>Arguments: [dialect [file.json [groupIndex [testIndex]]]].
     * Dialect defaults to "all"; available dialects: all, draft7,
     * draft2019-09, draft2020-12. No system properties select tests.
     * Requires an existing local suite and generated bindings (Gradle's
     * downloadOfficialSchemaTests + generateOfficialCompiledCases once).
     */
    static void runStandalone(String[] args) throws Exception {
        runStandalone(args, false);
    }

    static void runStandalone(String[] args, boolean streaming) throws Exception {
        if (args.length > 4) {
            throw new IllegalArgumentException(
                    "Usage: " + (streaming ? "OfficialStreamingMain" : "OfficialCompiledMain")
                            + " [dialect [file.json [groupIndex [testIndex]]]]");
        }
        OfficialCompiledTest instance = new OfficialCompiledTest();
        instance.mainDialect = args.length > 0 ? args[0] : "all";
        instance.selectedDrafts(); // Validate before reading any test resources.
        if (args.length > 1) {
            instance.mainFile = args[1];
            if (!instance.mainFile.endsWith(".json") || instance.mainFile.contains("\\")
                    || instance.mainFile.startsWith("/") || instance.mainFile.contains("../")) {
                throw new IllegalArgumentException("Expected an official file ending in .json: "
                        + instance.mainFile);
            }
        }
        if (args.length > 2) instance.mainGroup = Integer.parseInt(args[2]);
        if (args.length > 3) instance.mainCase = Integer.parseInt(args[3]);
        if ((args.length > 2 && instance.mainGroup < 0)
                || (args.length > 3 && instance.mainCase < 0)) {
            throw new IllegalArgumentException("Group and test indexes must be nonnegative");
        }
        if (instance.mainGroup >= 0 && instance.mainFile == null) {
            throw new IllegalArgumentException("Specify file.json before groupIndex");
        }
        if (instance.mainCase >= 0 && instance.mainGroup < 0) {
            throw new IllegalArgumentException("Specify groupIndex before testIndex");
        }

        int[] counts = new int[2]; // executed, failed
        try {
            try (Stream<DynamicNode> nodes = instance.officialDrafts(streaming)) {
                nodes.forEach(node -> executeMainNode(node, counts, ""));
            }
        } finally {
            instance.writeReport();
        }
        System.out.printf("%s: %d executed, %d failed%n",
                streaming ? "OfficialStreamingMain" : "OfficialCompiledMain", counts[0], counts[1]);
        if (counts[1] > 0) {
            throw new AssertionError(counts[1] + " official compiled case(s) failed");
        }
    }

    private static void executeMainNode(DynamicNode node, int[] counts, String prefix) {
        String label = prefix.isEmpty() ? node.getDisplayName()
                : prefix + " / " + node.getDisplayName();
        if (node instanceof DynamicTest) {
            counts[0]++;
            try {
                ((DynamicTest) node).getExecutable().execute();
            } catch (Throwable e) {
                counts[1]++;
                System.err.println("FAIL " + label + ": " + e);
                e.printStackTrace(System.err);
            }
        } else if (node instanceof DynamicContainer) {
            try (Stream<? extends DynamicNode> children = ((DynamicContainer) node).getChildren()) {
                children.forEach(child -> executeMainNode(child, counts, label));
            }
        }
    }

    private static Path localBuildPath(String suffix) {
        Path module = Paths.get("build").resolve(suffix);
        if (Files.exists(module)) return module;
        Path repository = Paths.get("sjf4j-testbench", "build").resolve(suffix);
        return Files.exists(repository) ? repository : module;
    }

    @TestFactory
    Stream<DynamicNode> officialDrafts() throws Exception {
        return officialDrafts(false);
    }

    Stream<DynamicNode> officialDrafts(boolean streaming) throws Exception {
        List<DynamicNode> drafts = new ArrayList<>();
        for (String selected : selectedDrafts()) {
            OfficialCompiledTest test = new OfficialCompiledTest();
            test.draft = selected;
            test.streaming = streaming;
            test.mainDialect = mainDialect;
            test.mainFile = mainFile;
            test.mainGroup = mainGroup;
            test.mainCase = mainCase;
            runs.add(test);
            drafts.add(DynamicContainer.dynamicContainer(selected, test.officialDraft()));
        }
        initialized = true;
        return drafts.stream();
    }

    private Stream<DynamicNode> officialDraft() throws Exception {
        Path suiteRoot = Paths.get(System.getProperty(TEST_ROOT,
                localBuildPath("official-json-schema-tests/suite").toString()));
        Path generated = Paths.get(System.getProperty(GENERATED_ROOT,
                localBuildPath("generated/officialCompiled").toString())).resolve(draft);
        Path officialDir = suiteRoot.resolve("validation/tests");
        if (!Files.isDirectory(officialDir)) {
            throw new IllegalStateException("Official suite missing: " + officialDir);
        }

        selection = streaming ? draft + " / streaming (SIMPLE)" : draft;
        List<Path> jsonFiles;
        try (Stream<Path> entries = Files.walk(officialDir)) {
            jsonFiles = new ArrayList<>(entries
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> officialDir.relativize(p).toString()))
                    .toList());
        }
        Path vocabularyFile = officialDir.resolve(OfficialTestPolicy.FORMAT_VOCABULARY);
        if (!jsonFiles.contains(vocabularyFile)) {
            throw new IllegalStateException("Missing supported vocabulary fixture: " + vocabularyFile);
        }
        // Independent accounting of the upstream compatible groups: never accept
        // a stale or truncated generated manifest when the official suite changes.
        org.sjf4j.schema.SchemaDialect dialect = "draft7".equals(draft)
                ? org.sjf4j.schema.SchemaDialect.DRAFT_07
                : "draft2019-09".equals(draft)
                    ? org.sjf4j.schema.SchemaDialect.DRAFT_2019_09
                    : org.sjf4j.schema.SchemaDialect.DRAFT_2020_12;
        Set<String> expectedKeys = new LinkedHashSet<>();
        Set<String> expectedFiles = new LinkedHashSet<>();
        Set<String> missingFallbacks = streaming ? new LinkedHashSet<>() : fallbackDescriptions(draft);
        Set<String> fallbacks = new LinkedHashSet<>(missingFallbacks);
        // These groups were added after b0180fcd and may be absent in pinned suites.
        if (!streaming && !"draft7".equals(draft)) {
            fallback(fallbacks, "unevaluatedProperties.json",
                    "unevaluatedProperties with $ref and if/then, then not taken");
            fallback(fallbacks, "vocabulary.json", "draft2019-09".equals(draft)
                    ? "$schema after $defs still applies to $defs (recursive anchor)"
                    : "$schema after $defs still applies to $defs");
        }
        Map<String, String> matchedFallbacks = new LinkedHashMap<>();
        int expectedAssertions = 0;
        for (Path file : jsonFiles) {
            String fileName = officialDir.relativize(file).toString().replace('\\', '/');
            JsonArray groups = OfficialFixtures.readObject(file).getJsonArray("tests");
            for (int i = 0; i < groups.size(); i++) {
                JsonObject group = groups.getJsonObject(i);
                if (!OfficialCompatibility.matches(group.getString("compatibility"), dialect)) continue;
                OfficialTestPolicy.formatAssertion(group.getJsonArray("tags"));
                String key = fileName + "#" + i;
                String descriptionKey = fileName + ": " + group.getString("description");
                if (fallbacks.contains(descriptionKey)) {
                    if (matchedFallbacks.putIfAbsent(descriptionKey, key) != null) {
                        throw new IllegalStateException(draft + ": ambiguous explicit fallback group: " + descriptionKey);
                    }
                }
                expectedKeys.add(key);
                expectedFiles.add(fileName);
                expectedAssertions += group.getJsonArray("tests").size();
            }
        }
        missingFallbacks.removeAll(matchedFallbacks.keySet());
        if (!missingFallbacks.isEmpty()) {
            throw new IllegalStateException(draft + ": unknown explicit fallback groups: " + missingFallbacks);
        }
        List<OfficialCaseRunner.Spec> allSpecs = OfficialCaseRunner.readIndex(generated,
                new LinkedHashSet<>(matchedFallbacks.values()));
        Set<String> indexedKeys = new LinkedHashSet<>();
        for (OfficialCaseRunner.Spec spec : allSpecs) indexedKeys.add(spec.key());
        assertEquals(expectedKeys, indexedKeys,
                "Official compiled manifest must include exactly every compatible SJF4J-required group");
        List<OfficialCaseRunner.Spec> specs = new ArrayList<>();
        Map<String, List<OfficialCaseRunner.Spec>> byFile = new LinkedHashMap<>();
        for (OfficialCaseRunner.Spec spec : allSpecs) {
            if ((mainFile != null && !mainFile.equals(spec.file))
                    || (mainGroup >= 0 && mainGroup != spec.group)) continue;
            specs.add(spec);
            byFile.computeIfAbsent(spec.file, unused -> new ArrayList<>()).add(spec);
        }
        jsonFiles.removeIf(p -> !byFile.containsKey(officialDir.relativize(p).toString().replace('\\', '/')));
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("No official cases matched: draft="
                    + draft + ", file=" + mainFile + ", group=" + mainGroup);
        }
        assertEquals(jsonFiles.size(), byFile.size(), "Selected official file coverage mismatch");

        Properties totals = new Properties();
        try (java.io.Reader reader = Files.newBufferedReader(
                generated.resolve("counts.properties"), StandardCharsets.UTF_8)) {
            totals.load(reader);
        }
        assertEquals(expectedFiles.size(), Integer.parseInt(totals.getProperty("files")));
        assertEquals(allSpecs.size(), Integer.parseInt(totals.getProperty("groups")));
        assertEquals(expectedAssertions, Integer.parseInt(totals.getProperty("tests")));

        List<DynamicNode> fileNodes = new ArrayList<>();
        Map<String, Integer> selectedCounts = new LinkedHashMap<>();
        int assertions = 0;
        for (Path file : jsonFiles) {
            String fileName = officialDir.relativize(file).toString().replace('\\', '/');
            JsonArray groups = OfficialFixtures.readObject(file).getJsonArray("tests");
            List<OfficialCaseRunner.Spec> fileSpecs = byFile.get(fileName);
            if (mainGroup < 0) {
                assertEquals(fileSpecs.size(), expectedKeys.stream()
                        .filter(key -> key.startsWith(fileName + "#")).count(),
                        fileName + ": compatible group coverage mismatch");
            }
            List<DynamicNode> groupNodes = new ArrayList<>();
            for (OfficialCaseRunner.Spec spec : fileSpecs) {
                int i = spec.group;
                assertTrue(i < groups.size(), spec.key() + ": group not present");
                JsonObject group = groups.getJsonObject(i);
                Object officialSchema = group.getNode("schema");
                String stem = fileName.substring(0, fileName.length() - ".json".length());
                Path schemaResource = generated.resolve("resources/official").resolve(draft)
                        .resolve(stem).resolve(String.format(java.util.Locale.ROOT,
                                "%03d.json", i));
                Object generatedSchema = OfficialFixtures.readNode(schemaResource);
                if (!"draft2020-12".equals(draft)
                        && JsonType.of(officialSchema) == JsonType.OBJECT
                        && !Nodes.toJsonObject(officialSchema).containsKey("$schema")
                        && JsonType.of(generatedSchema) == JsonType.OBJECT) {
                    JsonObject original = Nodes.toJsonObject(officialSchema);
                    JsonObject compiled = Nodes.toJsonObject(generatedSchema);
                    String dialectUri = "draft7".equals(draft)
                            ? "http://json-schema.org/draft-07/schema#"
                            : "https://json-schema.org/draft/2019-09/schema";
                    assertEquals(dialectUri, compiled.getString("$schema"), spec.key());
                    assertEquals(original.size() + 1, compiled.size(), spec.key());
                    for (String key : original.keySet()) {
                        assertTrue(compiled.containsKey(key)
                                        && Nodes.equals(original.getNode(key), compiled.getNode(key)),
                                spec.key() + ": generated schema changed keyword " + key
                                        + ": original=" + original.getNode(key)
                                        + ", generated=" + compiled.getNode(key));
                    }
                } else {
                    assertTrue(Nodes.equals(officialSchema, generatedSchema),
                            fileName + " #" + i + ": generated schema differs from upstream");
                }

                boolean strictFormat = OfficialTestPolicy.formatAssertion(group.getJsonArray("tags"));
                String groupDescription = group.getString("description", "");
                JsonArray examples = group.getJsonArray("tests");
                assertEquals(examples.size(), spec.tests, spec.key() + ": test count changed");
                if (mainCase >= examples.size()) {
                    throw new IllegalArgumentException(spec.key()
                            + ": test index does not exist: " + mainCase);
                }
                int selected = mainCase >= 0 ? 1 : examples.size();
                assertions += selected;
                selectedCounts.put(spec.key(), selected);
                List<DynamicNode> tests = new ArrayList<>();
                for (int j = 0; j < examples.size(); j++) {
                    if (mainCase >= 0 && j != mainCase) continue;
                    JsonObject example = examples.getJsonObject(j);
                    Object data = example.get("data"); // Never skip JSON null.
                    boolean expected = example.getBoolean("valid");
                    String description = example.getString("description", "");
                    final int testIndex = j;
                    String label = "test" + String.format(java.util.Locale.ROOT, "%03d", j)
                            + " - " + description;
                    tests.add(DynamicTest.dynamicTest(label, () -> {
                        String compilationError = runner.compilationError(spec);
                        String mode = runner.compilationMode(spec);
                        String directError = runner.directCompilationError(spec);
                        // A known fallback is never allowed to regress to an
                        // uninformative root-level failure. The processor must
                        // identify the keyword/combination or runtime-only mode.
                        if (directError != null && spec.fallback && !spec.optional) {
                            assertTrue(!directError.contains("unsupported schema construct or Java value projection")
                                            && !directError.contains("no complete direct predicate is available")
                                            && !directError.contains("unsupported schema construct requires runtime evaluation"),
                                    spec.key() + ": missing specific fallback reason: " + directError);
                        }
                        if (compilationError != null) {
                            report.record(spec, groupDescription, testIndex, description, expected,
                                    null, "COMPILE_ERROR", mode, directError, compilationError);
                            if (OfficialTestPolicy.isRequired(spec.file)) {
                                fail(spec.key() + ": " + compilationError);
                            }
                            return;
                        }
                        final boolean actual;
                        try {
                            actual = runner.validate(spec, data, strictFormat);
                        } catch (Throwable e) {
                            report.record(spec, groupDescription, testIndex, description, expected,
                                    null, "EXEC_ERROR", mode, directError, e.toString());
                            if (OfficialTestPolicy.isRequired(spec.file)) throw e;
                            return;
                        }
                        report.record(spec, groupDescription, testIndex, description,
                                expected, actual, expected == actual ? "PASS" : "FAIL",
                                mode, directError, null);
                        if (OfficialTestPolicy.isRequired(spec.file)) {
                            assertEquals(expected, actual, spec.key() + " / " + description);
                        }
                    }));
                }
                groupNodes.add(DynamicContainer.dynamicContainer(
                        "group" + String.format(java.util.Locale.ROOT, "%03d", i)
                                + " - " + groupDescription,
                        tests.stream()));
            }
            fileNodes.add(DynamicContainer.dynamicContainer(fileName, groupNodes.stream()));
        }

        expectedTests = assertions;
        int indexedAssertions = 0;
        for (OfficialCaseRunner.Spec spec : allSpecs) indexedAssertions += spec.tests;
        assertEquals(indexedAssertions, Integer.parseInt(totals.getProperty("tests")),
                "Generated manifest assertion count differs from official files");
        revision = Files.readString(suiteRoot.resolve("OFFICIAL_TEST_SUITE_REV"),
                StandardCharsets.UTF_8).trim();
        Path moduleBuild = generated.getParent().getParent().getParent();
        Path reportBase = moduleBuild.resolve(streaming ? "reports/officialStreaming" : "reports/officialCompiled");
        reportBase = reportBase.resolve(draft);
        reportDir = reportBase.resolve(draft);
        report = new OfficialCaseReport(selection, specs, assertions, selectedCounts);
        runner = new OfficialCaseRunner(generated, streaming);
        runner.compileAll(specs, !streaming);
        return fileNodes.stream();
    }

    @AfterAll
    void writeReport() throws Exception {
        List<OfficialSuiteSummary.Row> rows = new ArrayList<>();
        try {
            if (!initialized) return;
            for (OfficialCompiledTest run : runs) {
                run.writeSingleReport();
                OfficialCaseReport result = run.report;
                for (boolean required : new boolean[]{true, false}) {
                    int expected = result.expectedTests(required);
                    int recorded = result.recordedTests(required);
                    rows.add(OfficialSuiteSummary.row(draftLabel(run.draft),
                            required ? "REQUIRED" : "OPTIONAL",
                            result.expectedFiles(required), result.expectedGroups(required), expected,
                             result.fallbackGroups(required),
                            result.passed(required), result.failed(required),
                            result.errors(required) + expected - recorded));
                }
                result.printOptionalFailures();
            }
            OfficialSuiteSummary.print(!runs.isEmpty() && runs.get(0).streaming
                    ? "Compiled Streaming" : "Compiled", rows);
        } finally {
            for (OfficialCompiledTest run : runs) {
                if (run.runner != null) run.runner.close();
            }
        }
    }

    private static String draftLabel(String draft) {
        switch (draft) {
            case "draft7": return "DRAFT_07";
            case "draft2019-09": return "DRAFT_2019_09";
            case "draft2020-12": return "DRAFT_2020_12";
            default: throw new IllegalArgumentException("Unknown draft: " + draft);
        }
    }

    private void writeSingleReport() throws Exception {
        if (report == null) return;
        report.write(reportDir, revision);
        assertEquals(expectedTests, report.recordedTests(),
                draft + ": official compiled test executions were not all accounted for");
    }
}
