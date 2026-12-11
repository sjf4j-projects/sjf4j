package org.sjf4j.testbench.patch;

/**
 * Standalone entry point for JSON Patch and Merge Patch RFC regression cases.
 * Arguments: [tests.json|spec_tests.json|appendix-a.json [caseIndex]].
 * Case indexes are zero-based positions in the original fixture.
 */
public final class PatchRfcMain {
    private PatchRfcMain() {
    }

    public static void main(String[] args) throws Throwable {
        PatchRfcTest.runStandalone(args);
    }
}
