package org.sjf4j.testbench.model.openapi;

/** OpenAPI 3.1 root; Info is modeled in P1. */
public final class OpenApiDocument extends ExtensibleObject {
    public enum Missing { VALUE }

    public Object openapi = Missing.VALUE;
    public Object info = Missing.VALUE;
    public Object jsonSchemaDialect = Missing.VALUE;
    public Object servers = Missing.VALUE;
    public Object paths = Missing.VALUE;
    public Object webhooks = Missing.VALUE;
    public Object components = Missing.VALUE;
    public Object security = Missing.VALUE;
    public Object tags = Missing.VALUE;
    public Object externalDocs = Missing.VALUE;
}
