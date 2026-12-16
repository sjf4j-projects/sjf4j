package org.sjf4j.testbench.schema.official;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class OfficialCaseReportTest {
    @TempDir
    Path output;

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void reportsSelectedCasesByRecordedCompilationModeAndSeparatesErrors() throws Exception {
        var direct = new OfficialCaseRunner.Spec("type.json", 0, "OfficialTypeG000", 3, false);
        var fallback = new OfficialCaseRunner.Spec("type.json", 1, "OfficialTypeG001", 4, true);
        var blocked = new OfficialCaseRunner.Spec("type.json", 2, "OfficialTypeG002", 2, true);
        var missing = new OfficialCaseRunner.Spec("type.json", 3, "OfficialTypeG003", 1, false);
        // A filtered run selects only two of the four fallback cases.
        var report = new OfficialCaseReport("draft2020-12", List.of(direct, fallback, blocked, missing), 8,
                Map.of(direct.key(), 3, fallback.key(), 2, blocked.key(), 2, missing.key(), 1));

        record(report, direct, 0, "PASS", "DIRECT");
        record(report, direct, 1, "FAIL", "DIRECT");
        record(report, direct, 2, "PASS", "DIRECT");
        record(report, fallback, 1, "PASS", "FALLBACK");
        record(report, fallback, 3, "EXEC_ERROR", "FALLBACK");
        record(report, blocked, 0, "COMPILE_ERROR", "COMPILE_ERROR");
        record(report, blocked, 1, "COMPILE_ERROR", "COMPILE_ERROR");

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream captured = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(captured);
            try {
                report.write(output, "test-revision");
            } finally {
                System.setOut(original);
            }
        }
        var summary = OfficialFixtures.readObject(output.resolve("summary.json"));
        assertEquals(8, summary.getInt("expectedTests"));
        assertEquals(7, summary.getInt("recordedTests"));
        assertEquals(3, summary.getInt("passed"));
        assertEquals(1, summary.getInt("failed"));
        assertEquals(2, summary.getInt("compileErrors"));
        assertEquals(1, summary.getInt("executionErrors"));
        assertEquals(1, summary.getInt("unaccounted"));
        assertEquals(1, summary.getInt("directGroups"));
        assertEquals(1, summary.getInt("fallbackGroups"));
        assertEquals(1, summary.getInt("blockedGroups"));
        assertEquals(3, summary.getInt("directTests"));
        assertEquals(2, summary.getInt("fallbackTests"));
        assertEquals(2, summary.getInt("blockedTests"));
        var category = summary.getJsonObject("categories").getJsonObject("BASIC");
        assertEquals(2, category.getInt("fallbackTests"));
        String log = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(log.isBlank(), "Report persistence should not print per-draft summaries");
        assertEquals(1, report.fallbackGroups());
        assertEquals(3, report.passed());
        assertEquals(1, report.failed());
        assertEquals(3, report.errors());
        assertEquals(1, report.expectedTests() - report.recordedTests());
    }

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void optionalResultsAreReportedSeparatelyWithoutAffectingRequiredCounts() {
        var required = new OfficialCaseRunner.Spec("type.json", 0, "OfficialTypeG000", 1, false);
        var optional = new OfficialCaseRunner.Spec(
                "optional/type.json", 0, "OfficialOptionalTypeG000", 1, false, true);
        var report = new OfficialCaseReport("draft2020-12", List.of(required, optional), 2,
                Map.of(required.key(), 1, optional.key(), 1));
        record(report, required, 0, "PASS", "DIRECT");
        record(report, optional, 0, "FAIL", "FALLBACK");

        assertEquals(1, report.expectedFiles(true));
        assertEquals(1, report.expectedFiles(false));
        assertEquals(1, report.expectedGroups(true));
        assertEquals(1, report.expectedGroups(false));
        assertEquals(1, report.passed(true));
        assertEquals(0, report.failed(true));
        assertEquals(1, report.failed(false));
        assertEquals(1, report.fallbackGroups(false));
        assertEquals(0, report.fallbackGroups(true));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream captured = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(captured);
            try {
                report.printOptionalFailures();
            } finally {
                System.setOut(original);
            }
        }
        assertTrue(buffer.toString(StandardCharsets.UTF_8).contains("[OPTIONAL] optional/type.json"));
    }

    @Test
    void streamingModeIsNotReportedAsDirectOrFallback() throws Exception {
        var streaming = new OfficialCaseRunner.Spec("type.json", 0, "OfficialTypeG000", 2, false);
        var report = new OfficialCaseReport("draft2020-12 / streaming (SIMPLE)", List.of(streaming),
                2, Map.of(streaming.key(), 2));

        record(report, streaming, 0, "PASS", "STREAMING");
        record(report, streaming, 1, "PASS", "STREAMING");
        report.write(output, "test-revision");

        var summary = OfficialFixtures.readObject(output.resolve("summary.json"));
        assertEquals(2, summary.getInt("passed"));
        assertEquals(1, summary.getInt("streamingGroups"));
        assertEquals(2, summary.getInt("streamingTests"));
        assertEquals(0, summary.getInt("directTests"));
        assertEquals(0, summary.getInt("fallbackTests"));
        assertEquals(0, summary.getInt("unaccounted"));
        assertEquals(0, ((List<?>) OfficialFixtures.readNode(output.resolve("gaps.json"))).size());
    }

    private static void record(OfficialCaseReport report, OfficialCaseRunner.Spec spec, int test,
                               String status, String mode) {
        Boolean actual = switch (status) {
            case "PASS" -> Boolean.TRUE;
            case "FAIL" -> Boolean.FALSE;
            default -> null;
        };
        report.record(spec, "group", test, "case", true, actual, status, mode, null, null);
    }
}
