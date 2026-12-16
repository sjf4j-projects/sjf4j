package org.sjf4j.compiler;

import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.util.Asserts;
import org.sjf4j.compiler.validator.DynamicRequireValidator;
import org.sjf4j.compiler.validator.DynamicStreamingRequireValidator;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Compiles JSON Schemas into specialized validators in the running JVM. */
final class ValidatorCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.validator.generated";
    private static final String ROOT = "org/sjf4j/compiler/validator/generated/schema.json";
    private static final String EXTERNAL = "org/sjf4j/compiler/validator/generated/external.json";

    private ValidatorCompiler() {}

    /** Compiles a Node validator with direct validation required. */
    static DynamicValidator compileValidator(String schema) {
        return compileValidator(schema, "", SchemaDialect.DRAFT_2020_12, false);
    }

    /** Compiles a Node validator with the supplied default draft. */
    static DynamicValidator compileValidator(String schema, SchemaDialect defaultDialect) {
        return compileValidator(schema, "", defaultDialect, false);
    }

    /** Compiles a Node validator with optional external schemas and explicit fallback. */
    static DynamicValidator compileValidator(String schema, String externalSchemas, boolean fallback) {
        return compileValidator(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, fallback);
    }

    /** Compiles a Node validator with an explicit default draft and fallback policy. */
    static DynamicValidator compileValidator(String schema, String externalSchemas,
                                           SchemaDialect defaultDialect, boolean fallback) {
        return compile(schema, externalSchemas, defaultDialect, fallback,
                Backend.AUTO, Operation.IS_VALID, false);
    }

    /** Compiles a Node validator exposing only the throwing requireValid operation. */
    static DynamicRequireValidator compileRequireValidator(String schema) {
        return compileRequireValidator(schema, "", SchemaDialect.DRAFT_2020_12, false);
    }

    /** Compiles a Node requireValid validator with the supplied default draft. */
    static DynamicRequireValidator compileRequireValidator(String schema, SchemaDialect defaultDialect) {
        return compileRequireValidator(schema, "", defaultDialect, false);
    }

    /** Compiles a Node requireValid validator with optional external schemas and fallback. */
    static DynamicRequireValidator compileRequireValidator(String schema, String externalSchemas, boolean fallback) {
        return compileRequireValidator(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, fallback);
    }

    /** Compiles a Node requireValid validator with optional external schemas and fallback. */
    static DynamicRequireValidator compileRequireValidator(String schema, String externalSchemas,
                                                         SchemaDialect defaultDialect, boolean fallback) {
        return compile(schema, externalSchemas, defaultDialect, fallback,
                Backend.AUTO, Operation.REQUIRE_VALID, false);
    }

    /** Compiles a Streaming validator using the AUTO backend selection policy. */
    static DynamicStreamingValidator compileStreamingValidator(String schema) {
        return compileStreamingValidator(schema, Backend.AUTO);
    }

    /** Compiles a Streaming validator for the selected JSON backend. */
    static DynamicStreamingValidator compileStreamingValidator(String schema, Backend backend) {
        return compileStreamingValidator(schema, "", SchemaDialect.DRAFT_2020_12, backend, false);
    }

    /** Compiles a Streaming validator with external schemas and fallback policy. */
    static DynamicStreamingValidator compileStreamingValidator(String schema, String externalSchemas,
            Backend backend, boolean fallback) {
        return compileStreamingValidator(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, backend, fallback);
    }

    /** Compiles a Streaming validator with external schemas, dialect and fallback policy. */
    static DynamicStreamingValidator compileStreamingValidator(String schema, String externalSchemas,
            SchemaDialect defaultDialect, Backend backend, boolean fallback) {
        return compile(schema, externalSchemas, defaultDialect, fallback,
                backend, Operation.IS_VALID, true);
    }

    /** Compiles a Streaming requireValid validator using AUTO backend selection. */
    static DynamicStreamingRequireValidator compileStreamingRequireValidator(String schema) {
        return compileStreamingRequireValidator(schema, Backend.AUTO);
    }

    /** Compiles a Streaming requireValid validator for the selected backend. */
    static DynamicStreamingRequireValidator compileStreamingRequireValidator(String schema, Backend backend) {
        return compileStreamingRequireValidator(schema, "", SchemaDialect.DRAFT_2020_12, backend, false);
    }

    /** Compiles a Streaming requireValid validator with external schemas and fallback policy. */
    static DynamicStreamingRequireValidator compileStreamingRequireValidator(String schema,
            String externalSchemas, SchemaDialect defaultDialect, Backend backend, boolean fallback) {
        return compile(schema, externalSchemas, defaultDialect, fallback,
                backend, Operation.REQUIRE_VALID, true);
    }

    @SuppressWarnings("unchecked")
    private static <T> T compile(String schema, String externalSchemas,
            SchemaDialect defaultDialect, boolean fallback, Backend backend,
            Operation operation, boolean streaming) {
        Asserts.notNull(schema, "schema");
        Asserts.notNull(externalSchemas, "externalSchemas");
        Asserts.notNull(defaultDialect, "defaultDialect");
        Asserts.notNull(backend, "backend");
        if (!JavaSourceCompiler.isAvailable()) throw new CompilationException("JDK compiler is unavailable");

        String simpleName = "Validator_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Map<String, String> resources = new LinkedHashMap<>();
        resources.put(ROOT, schema);
        String external = "";
        if (!externalSchemas.isEmpty()) {
            resources.put(EXTERNAL, externalSchemas);
            external = ", externalSchemasRef=\"classpath:/" + EXTERNAL + "\"";
        }

        String api = apiType(operation, streaming);
        StringBuilder source = new StringBuilder()
                .append("package ").append(PACKAGE).append(";\n")
                .append("@org.sjf4j.annotation.schema.CompiledValidator(")
                .append("defaultDialect=org.sjf4j.schema.SchemaDialect.").append(defaultDialect.name())
                .append(", fallback=").append(fallback);
        if (streaming) source.append(", backend=org.sjf4j.annotation.Backend.").append(backend.name());
        source.append(")\npublic interface ").append(simpleName)
                .append(" extends ").append(api).append(" {\n");

        if (streaming) {
            String method = operation == Operation.IS_VALID ? "isValid" : "requireValid";
            String result = operation == Operation.IS_VALID ? "boolean" : "void";
            appendStreamingMethod(source, method, result, "java.lang.String", "@org.sjf4j.annotation.Input ", external);
            appendStreamingMethod(source, method, result, "byte[]", "@org.sjf4j.annotation.Input ", external);
            appendStreamingMethod(source, method, result, "java.io.Reader", "", external);
            appendStreamingMethod(source, method, result, "java.io.InputStream", "", external);
        } else {
            String method = operation == Operation.IS_VALID ? "isValid" : "requireValid";
            String result = operation == Operation.IS_VALID ? "boolean" : "void";
            appendSchemaAnnotation(source, external);
            source.append("  @Override ").append(result).append(' ').append(method)
                    .append("(Object value, boolean strictFormat);\n");
        }
        source.append("}\n");

        Class<?> type = JavaSourceCompiler.compile(PACKAGE + "." + simpleName, source.toString(), resources);
        try {
            Object instance = CompiledInstances.create(type);
            if (operation == Operation.IS_VALID && !streaming) return (T) DynamicValidator.class.cast(instance);
            if (operation == Operation.REQUIRE_VALID && !streaming) return (T) DynamicRequireValidator.class.cast(instance);
            if (operation == Operation.IS_VALID) return (T) DynamicStreamingValidator.class.cast(instance);
            return (T) DynamicStreamingRequireValidator.class.cast(instance);
        } catch (RuntimeException | LinkageError e) {
            throw new CompilationException("cannot instantiate generated validator", e);
        }
    }

    private static void appendStreamingMethod(StringBuilder source, String method, String result,
            String parameterType, String inputAnnotation, String external) {
        appendSchemaAnnotation(source, external);
        source.append("  @Override ").append(result).append(' ').append(method).append('(')
                .append(inputAnnotation).append(parameterType).append(" input, boolean strictFormat);\n");
    }

    private static void appendSchemaAnnotation(StringBuilder source, String external) {
        source.append("  @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/")
                .append(ROOT).append("\"").append(external).append(")\n");
    }

    private static String apiType(Operation operation, boolean streaming) {
        if (streaming) return operation == Operation.IS_VALID
                ? "org.sjf4j.compiler.validator.DynamicStreamingValidator"
                : "org.sjf4j.compiler.validator.DynamicStreamingRequireValidator";
        return operation == Operation.IS_VALID
                ? "org.sjf4j.compiler.validator.DynamicValidator"
                : "org.sjf4j.compiler.validator.DynamicRequireValidator";
    }

    private enum Operation { IS_VALID, REQUIRE_VALID }
}
