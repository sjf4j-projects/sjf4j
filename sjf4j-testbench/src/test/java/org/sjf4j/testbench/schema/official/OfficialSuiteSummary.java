package org.sjf4j.testbench.schema.official;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Compact, consistent summary for the official JSON Schema suites. */
final class OfficialSuiteSummary {
    private OfficialSuiteSummary() {}

    static Row row(String draft, String suite, int files, int groups, int cases, Integer fallback,
                   int passed, int failed, int errors) {
        return new Row(draft, suite, files, groups, cases, fallback, passed, failed, errors);
    }

    static void print(String title, List<Row> rows) {
        if (rows.isEmpty()) return;
        List<Row> all = new ArrayList<>(rows);
        int files = 0, groups = 0, cases = 0, fallback = 0;
        int passed = 0, failed = 0, errors = 0;
        boolean hasFallback = false;
        for (Row row : rows) {
            files += row.files;
            groups += row.groups;
            cases += row.cases;
            if (row.fallback != null) {
                hasFallback = true;
                fallback += row.fallback;
            }
            passed += row.passed;
            failed += row.failed;
            errors += row.errors;
        }
        all.sort(Comparator.comparingInt(row -> draftOrder(row.draft)));
        all.add(new Row("TOTAL", "", files, groups, cases,
                hasFallback ? fallback : null, passed, failed, errors));

        System.out.println("==========================================================");
        System.out.println(" JSON Schema " + title);
        System.out.println("==========================================================");
        System.out.printf("%-13s %-9s %6s %8s %7s %9s %8s %7s %7s%n",
                "Draft", "Suite", "Files", "Groups", "Cases", "Fallback", "Passed", "Failed", "Errors");
        for (Row row : all) {
            System.out.printf("%-13s %-9s %6d %8d %7d %9s %8d %7d %7d%n",
                    row.draft, row.suite, row.files, row.groups, row.cases,
                    row.fallback == null ? "—" : Integer.toString(row.fallback),
                    row.passed, row.failed, row.errors);
        }
        System.out.println("==========================================================");
    }

    private static int draftOrder(String draft) {
        switch (draft) {
            case "DRAFT_07": return 0;
            case "DRAFT_2019_09": return 1;
            case "DRAFT_2020_12": return 2;
            default: return 3;
        }
    }

    static final class Row {
        final String draft, suite;
        final int files, groups, cases;
        final Integer fallback;
        final int passed, failed, errors;

        Row(String draft, String suite, int files, int groups, int cases, Integer fallback,
            int passed, int failed, int errors) {
            this.draft = draft;
            this.suite = suite;
            this.files = files;
            this.groups = groups;
            this.cases = cases;
            this.fallback = fallback;
            this.passed = passed;
            this.failed = failed;
            this.errors = errors;
        }
    }
}
