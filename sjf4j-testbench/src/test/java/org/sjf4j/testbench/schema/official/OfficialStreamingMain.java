package org.sjf4j.testbench.schema.official;

/** Standalone document validator suite; accepts the same arguments as OfficialCompiledMain. */
public final class OfficialStreamingMain {
    private OfficialStreamingMain() {}

    public static void main(String[] args) throws Exception {
        OfficialCompiledTest.runStandalone(args, true);
    }
}
