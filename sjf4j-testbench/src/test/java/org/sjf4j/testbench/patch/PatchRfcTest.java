package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.Patches;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

public final class PatchRfcTest {
    private static final ObjectMapper FIXTURES = new ObjectMapper();
    private static final String MERGE_FILE = "appendix-a.json";
    private static final List<String> FILES = List.of("tests.json", "spec_tests.json", MERGE_FILE);

    @Test
    void rfcSuite() throws IOException {
        runStandalone(new String[0]);
    }

    private static void runPatchCase(JsonNode row) {
        assumeFalse(row.path("disabled").asBoolean(false), "Disabled by upstream");
        assertTrue(row.has("doc") && row.has("patch"), "Incomplete fixture");

        Object source = Sjf4j.global().fromJson(row.get("doc").toString());
        String patchJson = row.get("patch").toString();
        if (row.has("error")) {
            Object original = FIXTURES.convertValue(row.get("doc"), Object.class);
            assertThrows(NodeException.class, () -> JsonPatch.fromJson(patchJson).copyApply(source),
                    row.get("error").asText());
            assertTrue(Nodes.equals(original, source), "Copy apply changed the source on failure");
            assertThrows(NodeException.class, () -> JsonPatch.fromJson(patchJson).apply(source),
                    row.get("error").asText());
        } else {
            assertTrue(row.has("expected"), "Missing expected result");
            Object expected = FIXTURES.convertValue(row.get("expected"), Object.class);
            JsonPatch patch = JsonPatch.fromJson(patchJson);
            Object original = FIXTURES.convertValue(row.get("doc"), Object.class);
            Object copied = patch.copyApply(source);
            assertTrue(Nodes.equals(expected, copied),
                    () -> "Copy apply expected " + row.get("expected") + ", actual " + Nodes.inspect(copied));
            assertTrue(Nodes.equals(original, source), "Copy apply changed the source");
            Object actual = patch.apply(source);
            assertTrue(Nodes.equals(expected, actual),
                    () -> "Expected " + row.get("expected") + ", actual " + Nodes.inspect(actual));
        }
    }

    private static void runMergeCase(JsonNode row) {
        Object source = Sjf4j.global().fromJson(row.get("doc").toString());
        Object patch = Sjf4j.global().fromJson(row.get("patch").toString());
        Object expected = FIXTURES.convertValue(row.get("expected"), Object.class);
        Object actual = Patches.mergePatch(source, patch);
        assertTrue(Nodes.equals(expected, actual),
                () -> "Expected " + row.get("expected") + ", actual " + Nodes.inspect(actual));
    }

    private static JsonNode readCases(String file) throws IOException {
        try (InputStream input = PatchRfcTest.class.getResourceAsStream(file)) {
            assertNotNull(input, "Missing fixture: " + file);
            JsonNode cases = FIXTURES.readTree(input);
            assertTrue(cases.isArray(), "Expected array of cases: " + file);
            return cases;
        }
    }

    /** Runs exactly the same test cases as JUnit, with optional file and case filters. */
    static void runStandalone(String[] args) throws IOException {
        if (args.length > 2 || (args.length > 0 && !FILES.contains(args[0]))) {
            throw new IllegalArgumentException(
                    "Usage: PatchRfcMain [tests.json|spec_tests.json|appendix-a.json [caseIndex]]");
        }
        List<String> files = args.length == 0 ? FILES : List.of(args[0]);
        Integer index = args.length == 2 ? Integer.valueOf(args[1]) : null;
        int passed = 0, skipped = 0, failed = 0, errors = 0;
        System.out.println("Patch RFC suite (RFC 6902: apply + copyApply; RFC 7396: mergePatch)");
        for (String file : files) {
            JsonNode cases = readCases((MERGE_FILE.equals(file) ? "rfc7396/" : "rfc6902/") + file);
            if (index != null && (index < 0 || index >= cases.size())) {
                throw new IllegalArgumentException("Case index out of range in " + file + ": " + index);
            }
            int p = 0, s = 0, f = 0, e = 0;
            for (int i = 0; i < cases.size(); i++) {
                if (index != null && index != i) continue;
                JsonNode row = cases.get(i);
                String name = file + "#" + i + " " + row.path("comment").asText("");
                try {
                    if (MERGE_FILE.equals(file)) runMergeCase(row);
                    else runPatchCase(row);
                    p++;
                    if (index != null) System.out.println("  PASS " + name);
                } catch (TestAbortedException aborted) {
                    s++;
                    System.out.println("  SKIP " + name + ": " + aborted.getMessage());
                } catch (AssertionError failure) {
                    f++;
                    System.out.println("  FAIL " + name);
                    failure.printStackTrace(System.out);
                } catch (Exception error) {
                    e++;
                    System.out.println("  ERROR " + name);
                    error.printStackTrace(System.out);
                }
            }
            System.out.printf("%s [%d/%d] Failed: %d Errors: %d Skipped: %d%n",
                    file, p, p + s + f + e, f, e, s);
            passed += p;
            skipped += s;
            failed += f;
            errors += e;
        }
        System.out.printf("Patch RFC TOTAL [%d/%d] Failed: %d Errors: %d Skipped: %d%n",
                passed, passed + skipped + failed + errors, failed, errors, skipped);
        if (failed != 0 || errors != 0) {
            throw new IllegalStateException("Patch RFC regression failed");
        }
    }
}
