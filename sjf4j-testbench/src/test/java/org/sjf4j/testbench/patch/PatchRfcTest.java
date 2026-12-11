package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.Patches;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public final class PatchRfcTest {
    private static final ObjectMapper FIXTURES = new ObjectMapper();
    private static final String MERGE_FILE = "appendix-a.json";
    private static final List<String> FILES = List.of("tests.json", "spec_tests.json", MERGE_FILE);

    @Test
    void rfcSuite() throws IOException {
        runStandalone(new String[0]);
    }

    private static void runPatchCase(String file, int index, JsonNode row) {
        assertTrue(row.has("doc") && row.has("patch"), "Incomplete fixture");
        boolean duplicateOp = ("tests.json".equals(file) && index == 85)
                || ("spec_tests.json".equals(file) && index == 13);
        boolean rootTest = "tests.json".equals(file) && index == 56;
        if (row.path("disabled").asBoolean(false)) {
            assertTrue(duplicateOp || rootTest || ("tests.json".equals(file) && index == 10),
                    "Unreviewed upstream-disabled fixture");
        }

        Object source = Sjf4j.global().fromJson(row.get("doc").toString());
        String patchJson = row.get("patch").textValue();
        if (duplicateOp) {
            // Duplicate op members must fail during parsing, not during execution
            // (the last op could otherwise fail for an unrelated reason).
            assertThrows(org.sjf4j.exception.PatchException.class,
                    () -> JsonPatch.fromJson(patchJson), row.get("error").asText());
        } else if (row.has("error")) {
            Object original = FIXTURES.convertValue(row.get("doc"), Object.class);
            assertThrows(NodeException.class, () -> JsonPatch.fromJson(patchJson).copyApply(source),
                    row.get("error").asText());
            assertTrue(Nodes.equals(original, source), "Copy apply changed the source on failure");
            assertThrows(NodeException.class, () -> JsonPatch.fromJson(patchJson).apply(source),
                    row.get("error").asText());
        } else {
            assertTrue(row.has("expected") || rootTest, "Missing expected result");
            JsonNode expectedNode = rootTest && !row.has("expected") ? row.get("doc") : row.get("expected");
            Object expected = FIXTURES.convertValue(expectedNode, Object.class);
            JsonPatch patch = JsonPatch.fromJson(patchJson);
            Object original = FIXTURES.convertValue(row.get("doc"), Object.class);
            Object copied = patch.copyApply(source);
            assertTrue(Nodes.equals(expected, copied),
                    () -> "Copy apply expected " + expectedNode + ", actual " + Nodes.inspect(copied));
            assertTrue(Nodes.equals(original, source), "Copy apply changed the source");
            Object actual = patch.apply(source);
            assertTrue(Nodes.equals(expected, actual),
                    () -> "Expected " + expectedNode + ", actual " + Nodes.inspect(actual));
        }
    }

    private static void runMergeCase(JsonNode row) {
        Object source = Sjf4j.global().fromJson(row.get("doc").toString());
        Object patch = Sjf4j.global().fromJson(row.get("patch").textValue());
        Object expected = FIXTURES.convertValue(row.get("expected"), Object.class);
        Object actual = Patches.mergePatch(source, patch);
        assertTrue(Nodes.equals(expected, actual),
                () -> "Expected " + row.get("expected") + ", actual " + Nodes.inspect(actual));
    }

    private static JsonNode readCases(String file) throws IOException {
        try (InputStream input = PatchRfcTest.class.getResourceAsStream(file)) {
            assertNotNull(input, "Missing fixture: " + file);
            String json = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            ArrayNode cases = FIXTURES.createArrayNode();
            // Keep the original patch JSON text, including duplicate member names.
            // Other fixture fields can be decoded normally.
            try (JsonParser parser = FIXTURES.getFactory().createParser(json)) {
                assertEquals(JsonToken.START_ARRAY, parser.nextToken(), file);
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    assertEquals(JsonToken.START_OBJECT, parser.currentToken(), file);
                    ObjectNode row = cases.addObject();
                    while (parser.nextToken() != JsonToken.END_OBJECT) {
                        assertEquals(JsonToken.FIELD_NAME, parser.currentToken(), file);
                        String name = parser.currentName();
                        assertNotNull(parser.nextToken(), file);
                        if ("patch".equals(name)) {
                            int start = Math.toIntExact(parser.currentTokenLocation().getCharOffset());
                            parser.skipChildren();
                            parser.finishToken();
                            int end = Math.toIntExact(parser.currentLocation().getCharOffset());
                            row.put(name, json.substring(start, end));
                        } else {
                            row.set(name, FIXTURES.readTree(parser));
                        }
                    }
                }
                assertNull(parser.nextToken(), file);
            }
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
                    else runPatchCase(file, i, row);
                    p++;
                    if (index != null) System.out.println("  PASS " + name);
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
