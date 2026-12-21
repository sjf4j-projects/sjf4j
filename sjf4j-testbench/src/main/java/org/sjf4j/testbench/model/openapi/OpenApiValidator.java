package org.sjf4j.testbench.model.openapi;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.sjf4j.testbench.model.openapi.OpenApiDocument.Missing.VALUE;

/** Handwritten validation for the OpenAPI root and Info sub-tree (P0/P1). */
public final class OpenApiValidator {
    private static final Pattern VERSION = Pattern.compile("^3\\.1\\.\\d+(-.+)?$");

    private OpenApiValidator() {}

    public static boolean isValidRoot(Object input) {
        if (!(input instanceof OpenApiDocument doc)) return false;
        if (!(doc.openapi instanceof String version) || !VERSION.matcher(version).matches()) return false;
        if (doc.info == VALUE || !isValidInfo(doc.info)) return false;
        if (doc.paths == VALUE && doc.components == VALUE && doc.webhooks == VALUE) return false;
        if (doc.jsonSchemaDialect != VALUE && !(doc.jsonSchemaDialect instanceof String)) return false;
        if (doc.servers != VALUE && !(doc.servers instanceof List<?>)) return false;
        if (doc.webhooks != VALUE && !(doc.webhooks instanceof Map<?, ?>)) return false;
        if (doc.security != VALUE && !(doc.security instanceof List<?>)) return false;
        if (doc.tags != VALUE && !(doc.tags instanceof List<?>)) return false;
        return validExtensions(doc);
    }

    public static boolean isValidInfo(Object input) {
        if (!(input instanceof Info info)) return false;
        if (!(info.title instanceof String) || !(info.version instanceof String)) return false;
        if (info.summary != VALUE && !(info.summary instanceof String)) return false;
        if (info.description != VALUE && !(info.description instanceof String)) return false;
        if (info.termsOfService != VALUE && !(info.termsOfService instanceof String)) return false;
        if (info.contact != VALUE && !isValidContact(info.contact)) return false;
        if (info.license != VALUE && !isValidLicense(info.license)) return false;
        return validExtensions(info);
    }

    public static boolean isValidContact(Object input) {
        if (!(input instanceof Contact contact)) return false;
        if (contact.name != VALUE && !(contact.name instanceof String)) return false;
        if (contact.url != VALUE && !(contact.url instanceof String)) return false;
        if (contact.email != VALUE && !(contact.email instanceof String)) return false;
        return validExtensions(contact);
    }

    public static boolean isValidLicense(Object input) {
        if (!(input instanceof License license)) return false;
        if (!(license.name instanceof String)) return false;
        if (license.identifier != VALUE && !(license.identifier instanceof String)) return false;
        if (license.url != VALUE && !(license.url instanceof String)) return false;
        if (license.identifier != VALUE && license.url != VALUE) return false;
        return validExtensions(license);
    }

    private static boolean validExtensions(ExtensibleObject object) {
        for (String name : object.extensions.keySet()) {
            if (!name.startsWith("x-")) return false;
        }
        return true;
    }
}
