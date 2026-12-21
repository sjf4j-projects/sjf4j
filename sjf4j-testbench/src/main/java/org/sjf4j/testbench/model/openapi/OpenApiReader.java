package org.sjf4j.testbench.model.openapi;

import java.util.Map;

/** Materializes the OpenAPI root and the P1 Info subtree from OBNT values. */
public final class OpenApiReader {
    private OpenApiReader() {}

    public static Object read(Object input) {
        if (!(input instanceof Map<?, ?> map)) return input;
        OpenApiDocument result = new OpenApiDocument();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = (String) entry.getKey();
            Object value = entry.getValue();
            switch (name) {
                case "openapi" -> result.openapi = value;
                case "info" -> result.info = readInfo(value);
                case "jsonSchemaDialect" -> result.jsonSchemaDialect = value;
                case "servers" -> result.servers = value;
                case "paths" -> result.paths = value;
                case "webhooks" -> result.webhooks = value;
                case "components" -> result.components = value;
                case "security" -> result.security = value;
                case "tags" -> result.tags = value;
                case "externalDocs" -> result.externalDocs = value;
                default -> result.extensions.put(name, value);
            }
        }
        return result;
    }

    private static Object readInfo(Object input) {
        if (!(input instanceof Map<?, ?> map)) return input;
        Info result = new Info();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = (String) entry.getKey();
            Object value = entry.getValue();
            switch (name) {
                case "title" -> result.title = value;
                case "summary" -> result.summary = value;
                case "description" -> result.description = value;
                case "termsOfService" -> result.termsOfService = value;
                case "contact" -> result.contact = readContact(value);
                case "license" -> result.license = readLicense(value);
                case "version" -> result.version = value;
                default -> result.extensions.put(name, value);
            }
        }
        return result;
    }

    private static Object readContact(Object input) {
        if (!(input instanceof Map<?, ?> map)) return input;
        Contact result = new Contact();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = (String) entry.getKey();
            Object value = entry.getValue();
            switch (name) {
                case "name" -> result.name = value;
                case "url" -> result.url = value;
                case "email" -> result.email = value;
                default -> result.extensions.put(name, value);
            }
        }
        return result;
    }

    private static Object readLicense(Object input) {
        if (!(input instanceof Map<?, ?> map)) return input;
        License result = new License();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = (String) entry.getKey();
            Object value = entry.getValue();
            switch (name) {
                case "name" -> result.name = value;
                case "identifier" -> result.identifier = value;
                case "url" -> result.url = value;
                default -> result.extensions.put(name, value);
            }
        }
        return result;
    }
}
