package org.sjf4j.testbench.schema.official;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;

import java.util.stream.Stream;

/** Runs every required official validation case through serialized input. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public final class OfficialStreamingTest {
    private final OfficialCompiledTest suite = new OfficialCompiledTest();

    @TestFactory
    Stream<DynamicNode> officialDrafts() throws Exception {
        return suite.officialDrafts(true);
    }

    @AfterAll
    void writeReport() throws Exception {
        suite.writeReport();
    }
}
