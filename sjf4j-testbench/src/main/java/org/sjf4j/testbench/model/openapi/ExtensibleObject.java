package org.sjf4j.testbench.model.openapi;

import java.util.LinkedHashMap;
import java.util.Map;

/** Shared OpenAPI specification-extension properties (patternProperties ^x-). */
public abstract class ExtensibleObject {
    public final Map<String, Object> extensions = new LinkedHashMap<>();
}
