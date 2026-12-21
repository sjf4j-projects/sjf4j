package org.sjf4j.testbench.model.openapi;

/** OpenAPI 3.1 Info Object. */
public final class Info extends ExtensibleObject {
    public Object title = OpenApiDocument.Missing.VALUE;
    public Object summary = OpenApiDocument.Missing.VALUE;
    public Object description = OpenApiDocument.Missing.VALUE;
    public Object termsOfService = OpenApiDocument.Missing.VALUE;
    public Object contact = OpenApiDocument.Missing.VALUE;
    public Object license = OpenApiDocument.Missing.VALUE;
    public Object version = OpenApiDocument.Missing.VALUE;
}
