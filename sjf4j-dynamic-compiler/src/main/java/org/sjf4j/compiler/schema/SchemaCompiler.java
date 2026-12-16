package org.sjf4j.compiler.schema;

import org.sjf4j.CompiledInstances;
import org.sjf4j.compiler.CompilationException;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.util.Asserts;
import org.sjf4j.schema.SchemaDialect;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** @deprecated Use {@link org.sjf4j.compiler.DynamicCompiler}; retained for source compatibility. */
@Deprecated
public final class SchemaCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.schema.generated";
    private static final String ROOT = "org/sjf4j/compiler/schema/generated/schema.json";
    private static final String EXTERNAL = "org/sjf4j/compiler/schema/generated/external.json";

    private SchemaCompiler() {}

    /** Reports whether the system Java compiler is present in the current JVM. */
    public static boolean isAvailable() {
        return JavaSourceCompiler.isAvailable();
    }

    /** Compiles a schema with direct validation required. */
    public static DynamicValidator compile(String schema) {
        return compile(schema, SchemaDialect.DRAFT_2020_12);
    }

    /** Compiles a schema with the supplied default draft and direct validation required. */
    public static DynamicValidator compile(String schema, SchemaDialect defaultDialect) {
        return compile(schema, "", defaultDialect, false);
    }

    /**
     * Compiles a schema and an optional JSON object mapping absolute external
     * retrieval URIs to schema documents. Runtime fallback is explicit.
     * Resources are scoped to this compilation and remain available to fallback.
     */
    public static DynamicValidator compile(String schema, String externalSchemas, boolean fallback) {
        return compile(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, fallback);
    }

    /** Compiles with an explicit default draft; a document's $schema takes precedence. */
    public static DynamicValidator compile(String schema, String externalSchemas,
                                           SchemaDialect defaultDialect, boolean fallback) {
        Asserts.notNull(schema, "schema");
        Asserts.notNull(defaultDialect, "defaultDialect");
        Asserts.notNull(externalSchemas, "externalSchemas");
        if (!isAvailable()) throw new CompilationException("JDK compiler is unavailable");
        String simpleName = "Schema_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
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
                + "@org.sjf4j.annotation.schema.CompiledValidator(defaultDialect=org.sjf4j.schema.SchemaDialect."
                + defaultDialect.name() + ", fallback=" + fallback + ")\n"
                + "public interface " + simpleName + " extends org.sjf4j.compiler.schema.DynamicValidator {\n"
                + "  @Override @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/"
                + ROOT + "\"" + external + ")\n"
                + "  boolean isValid(Object value, boolean strictFormat);\n"
                + "  @Override @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/"
                + ROOT + "\"" + external + ")\n"
                + "  void requireValid(Object value, boolean strictFormat);\n"
                + "}\n";
        Class<?> type = JavaSourceCompiler.compile(PACKAGE + "." + simpleName, source, resources);
        try {
            return DynamicValidator.class.cast(CompiledInstances.create(type));
        } catch (RuntimeException | LinkageError e) {
            throw new CompilationException("cannot instantiate generated validator", e);
        }
    }
}
