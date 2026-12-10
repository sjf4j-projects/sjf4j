package org.sjf4j.compiler;

import org.sjf4j.CompiledInstances;

import javax.tools.ToolProvider;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Compiles JSON Schemas into executable validators in a running JVM. */
public final class SchemaCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.generated";
    private static final String ROOT = "org/sjf4j/compiler/generated/schema.json";
    private static final String EXTERNAL = "org/sjf4j/compiler/generated/external.json";

    private SchemaCompiler() {}

    /** Typed validation entry point; no reflective call on the validation path. */
    @FunctionalInterface
    public interface Validator {
        boolean isValid(Object value, boolean strictFormat);

        default boolean isValid(Object value) {
            return isValid(value, false);
        }
    }

    /** Reports whether the system Java compiler is present in the current JVM. */
    public static boolean isAvailable() {
        try {
            return ToolProvider.getSystemJavaCompiler() != null;
        } catch (LinkageError e) {
            return false;
        }
    }

    /** Compiles a schema with direct validation required. */
    public static Validator compile(String schema) {
        return compile(schema, "", false);
    }

    /**
     * Compiles a schema and an optional JSON object mapping absolute external
     * retrieval URIs to schema documents. Runtime fallback is explicit.
     * Resources are scoped to this compilation and remain available to fallback.
     */
    public static Validator compile(String schema, String externalSchemas, boolean fallback) {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(externalSchemas, "externalSchemas");
        if (!isAvailable()) throw new CompilationException("JDK compiler is unavailable");
        String simpleName = "Validator_" + UUID.randomUUID().toString().replace("-", "");
        Map<String, String> resources = new LinkedHashMap<>();
        resources.put(ROOT, schema);
        String external = "";
        if (!externalSchemas.isEmpty()) {
            resources.put(EXTERNAL, externalSchemas);
            external = ", externalSchemasRef=\"classpath:/" + EXTERNAL + "\"";
        }
        // Schema text is a resource, not Java source: no source escaping or
        // annotation-string constant-size limit applies to the input document.
        String source = "package " + PACKAGE + ";\n"
                + "@org.sjf4j.annotation.schema.CompiledValidator(fallback=" + fallback + ")\n"
                + "public interface " + simpleName + " extends org.sjf4j.compiler.SchemaCompiler.Validator {\n"
                + "  @Override @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/"
                + ROOT + "\"" + external + ")\n"
                + "  boolean isValid(Object value, boolean strictFormat);\n"
                + "}\n";
        Class<?> type = JavaSourceCompiler.compile(PACKAGE + "." + simpleName, source, resources);
        try {
            return Validator.class.cast(CompiledInstances.create(type));
        } catch (RuntimeException | LinkageError e) {
            throw new CompilationException("cannot instantiate generated validator", e);
        }
    }
}
