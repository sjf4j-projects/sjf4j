package org.sjf4j.testbench.schema.official;

import java.io.Reader;

/** Test-only contract implemented by the generated official document validators. */
public interface OfficialStreamingValidator {
    boolean isValid(String input, boolean strictFormat);

    void requireValid(Reader input, boolean strictFormat);
}
