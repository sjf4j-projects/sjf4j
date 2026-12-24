package org.sjf4j.compiler;

import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.compiler.validator.DynamicBinders;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Compiles JSON Schemas into specialized validators in the running JVM. */
final class ValidatorCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.generated";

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
        return DynamicValidator.class.cast(compile(schema, externalSchemas, defaultDialect, fallback,
                Backend.AUTO, Operation.IS_VALID, false));
    }

    /** Compiles a Node validator with only the throwing requireValid operation generated. */
    static DynamicValidator compileRequireValidator(String schema) {
        return compileRequireValidator(schema, "", SchemaDialect.DRAFT_2020_12, false);
    }

    /** Compiles a Node requireValid validator with the supplied default draft. */
    static DynamicValidator compileRequireValidator(String schema, SchemaDialect defaultDialect) {
        return compileRequireValidator(schema, "", defaultDialect, false);
    }

    /** Compiles a Node validator with only the throwing requireValid operation generated. */
    static DynamicValidator compileRequireValidator(String schema, String externalSchemas, boolean fallback) {
        return compileRequireValidator(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, fallback);
    }

    /** Compiles a Node requireValid validator with optional external schemas and fallback. */
    static DynamicValidator compileRequireValidator(String schema, String externalSchemas,
                                                         SchemaDialect defaultDialect, boolean fallback) {
        return DynamicValidator.class.cast(compile(schema, externalSchemas, defaultDialect, fallback,
                Backend.AUTO, Operation.REQUIRE_VALID, false));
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
        return DynamicStreamingValidator.class.cast(compile(schema, externalSchemas, defaultDialect, fallback,
                backend, Operation.IS_VALID, true));
    }

    /** Compiles a Streaming requireValid validator using AUTO backend selection. */
    static DynamicStreamingValidator compileStreamingRequireValidator(String schema) {
        return compileStreamingRequireValidator(schema, Backend.AUTO);
    }

    /** Compiles a Streaming validator with only the throwing requireValid operation generated. */
    static DynamicStreamingValidator compileStreamingRequireValidator(String schema, Backend backend) {
        return compileStreamingRequireValidator(schema, "", SchemaDialect.DRAFT_2020_12, backend, false);
    }

    /** Compiles a Streaming validator with only the throwing requireValid operation generated. */
    static DynamicStreamingValidator compileStreamingRequireValidator(String schema,
            String externalSchemas, SchemaDialect defaultDialect, Backend backend, boolean fallback) {
        return DynamicStreamingValidator.class.cast(compile(schema, externalSchemas, defaultDialect, fallback,
                backend, Operation.REQUIRE_VALID, true));
    }

    private static Object compile(String schema, String externalSchemas,
            SchemaDialect defaultDialect, boolean fallback, Backend backend,
            Operation operation, boolean streaming) {
        Asserts.notNull(schema, "schema");
        Asserts.notNull(externalSchemas, "externalSchemas");
        Asserts.notNull(defaultDialect, "defaultDialect");
        Asserts.notNull(backend, "backend");
        if (!JavaSourceCompiler.isAvailable()) throw new CompilationException("JDK compiler is unavailable");
        if (streaming) {
            try {
                backend = DynamicBinders.resolve(backend);
                DynamicBinders.get(backend);
            } catch (RuntimeException failure) {
                throw new CompilationException("cannot initialize streaming backend " + backend, failure);
            }
        }

        String simpleName = "Validator_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String validatorId = simpleName.substring("Validator_".length());
        String resourceRoot = "META-INF/sjf4j/validators/" + validatorId;
        String schemaPath = resourceRoot + "/schema.json";
        String externalPath = resourceRoot + "/external.json";
        Map<String, String> resources = new LinkedHashMap<>();
        resources.put(schemaPath, schema);
        String external = "";
        if (!externalSchemas.isEmpty()) {
            resources.put(externalPath, externalSchemas);
            external = ", externalSchemasRef=\"classpath:/" + externalPath + "\"";
        }

        String api = apiType(streaming);
        if (streaming) api += operation == Operation.IS_VALID ? ".IsValid" : ".RequireValid";
        String method = operation == Operation.IS_VALID ? "isValid" : "requireValid";
        String result = operation == Operation.IS_VALID ? "boolean" : "void";
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, PACKAGE, simpleName)) {
            out.line("package " + PACKAGE + ";");
            out.blank();
            out.line("@org.sjf4j.annotation.schema.CompiledValidator("
                    + "defaultDialect=org.sjf4j.schema.SchemaDialect." + defaultDialect.name()
                    + ", fallback=" + fallback
                    + (streaming ? ", backend=org.sjf4j.annotation.Backend." + backend.name() : "")
                    + ")");
            out.beginBlock("public interface " + simpleName + " extends " + api);
            if (streaming) {
                out.line("org.sjf4j.binding.Binder<?, ?> BINDER = "
                        + "org.sjf4j.compiler.validator.DynamicBinders.get("
                        + "org.sjf4j.annotation.Backend." + backend.name() + ");");
                out.blank();
                out.line("@Override default org.sjf4j.binding.Binder<?, ?> inputBinder() { return BINDER; }");
                out.blank();
                appendSchemaAnnotation(out, schemaPath, external);
                out.line(result + " " + method
                        + "(org.sjf4j.binding.StreamingParser parser, boolean strictFormat);");
            } else {
                appendSchemaAnnotation(out, schemaPath, external);
                out.line("@Override " + result + " " + method + "(Object value, boolean strictFormat);");
            }
            out.endBlock();
        } catch (IOException e) {
            throw new CompilationException("cannot generate validator source", e);
        }

        Class<?> type = JavaSourceCompiler.compile(PACKAGE + "." + simpleName, source.toString(), resources);
        try {
            Object instance = CompiledInstances.create(type);
            if (streaming) return DynamicStreamingValidator.class.cast(instance);
            return DynamicValidator.class.cast(instance);
        } catch (RuntimeException | LinkageError e) {
            throw new CompilationException("cannot instantiate generated validator", e);
        }
    }

    private static void appendSchemaAnnotation(JavaWriter source, String schemaPath, String external) {
        source.line("@org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/"
                + schemaPath + "\"" + external + ")");
    }

    private static String apiType(boolean streaming) {
        return streaming
                ? "org.sjf4j.compiler.validator.DynamicStreamingValidator"
                : "org.sjf4j.compiler.validator.DynamicValidator";
    }

    private enum Operation { IS_VALID, REQUIRE_VALID }
}
