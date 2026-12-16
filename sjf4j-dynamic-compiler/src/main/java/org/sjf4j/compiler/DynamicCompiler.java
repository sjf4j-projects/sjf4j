package org.sjf4j.compiler;

import org.sjf4j.annotation.Backend;
import org.sjf4j.compiler.validator.DynamicRequireValidator;
import org.sjf4j.compiler.validator.DynamicStreamingRequireValidator;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.SchemaDialect;

/**
 * Entry point for runtime compilation of SJF4J compiled capabilities.
 *
 * <p>Each method compiles only the requested operation. Domain-specific
 * compilation is delegated to internal compilers.</p>
 */
public final class DynamicCompiler {
    private DynamicCompiler() {}

    /** Compiles a Node validator with direct validation required. */
    public static DynamicValidator compileValidator(String schema) {
        return ValidatorCompiler.compileValidator(schema);
    }

    /** Compiles a Node validator with the supplied default draft. */
    public static DynamicValidator compileValidator(String schema, SchemaDialect defaultDialect) {
        return ValidatorCompiler.compileValidator(schema, defaultDialect);
    }

    /** Compiles a Node validator with optional external schemas and explicit fallback. */
    public static DynamicValidator compileValidator(String schema, String externalSchemas, boolean fallback) {
        return ValidatorCompiler.compileValidator(schema, externalSchemas, fallback);
    }

    /** Compiles a Node validator with an explicit default draft and fallback policy. */
    public static DynamicValidator compileValidator(String schema, String externalSchemas,
            SchemaDialect defaultDialect, boolean fallback) {
        return ValidatorCompiler.compileValidator(schema, externalSchemas, defaultDialect, fallback);
    }

    /** Compiles a Node requireValid validator. */
    public static DynamicRequireValidator compileRequireValidator(String schema) {
        return ValidatorCompiler.compileRequireValidator(schema);
    }

    /** Compiles a Node requireValid validator with the supplied default draft. */
    public static DynamicRequireValidator compileRequireValidator(String schema, SchemaDialect defaultDialect) {
        return ValidatorCompiler.compileRequireValidator(schema, defaultDialect);
    }

    /** Compiles a Node requireValid validator with optional external schemas and fallback. */
    public static DynamicRequireValidator compileRequireValidator(
            String schema, String externalSchemas, boolean fallback) {
        return ValidatorCompiler.compileRequireValidator(schema, externalSchemas, fallback);
    }

    /** Compiles a Node requireValid validator with an explicit default draft and fallback policy. */
    public static DynamicRequireValidator compileRequireValidator(String schema, String externalSchemas,
            SchemaDialect defaultDialect, boolean fallback) {
        return ValidatorCompiler.compileRequireValidator(schema, externalSchemas, defaultDialect, fallback);
    }

    /** Compiles a Streaming validator using the AUTO backend selection policy. */
    public static DynamicStreamingValidator compileStreamingValidator(String schema) {
        return ValidatorCompiler.compileStreamingValidator(schema);
    }

    /** Compiles a Streaming validator for the selected JSON backend. */
    public static DynamicStreamingValidator compileStreamingValidator(String schema, Backend backend) {
        return ValidatorCompiler.compileStreamingValidator(schema, backend);
    }

    /** Compiles a Streaming validator with external schemas and fallback policy. */
    public static DynamicStreamingValidator compileStreamingValidator(
            String schema, String externalSchemas, Backend backend, boolean fallback) {
        return ValidatorCompiler.compileStreamingValidator(schema, externalSchemas, backend, fallback);
    }

    /** Compiles a Streaming validator with external schemas, dialect and fallback policy. */
    public static DynamicStreamingValidator compileStreamingValidator(String schema, String externalSchemas,
            SchemaDialect defaultDialect, Backend backend, boolean fallback) {
        return ValidatorCompiler.compileStreamingValidator(
                schema, externalSchemas, defaultDialect, backend, fallback);
    }

    /** Compiles a Streaming requireValid validator using AUTO backend selection. */
    public static DynamicStreamingRequireValidator compileStreamingRequireValidator(String schema) {
        return ValidatorCompiler.compileStreamingRequireValidator(schema);
    }

    /** Compiles a Streaming requireValid validator for the selected JSON backend. */
    public static DynamicStreamingRequireValidator compileStreamingRequireValidator(
            String schema, Backend backend) {
        return ValidatorCompiler.compileStreamingRequireValidator(schema, backend);
    }

    /** Compiles a Streaming requireValid validator with external schemas, dialect and fallback policy. */
    public static DynamicStreamingRequireValidator compileStreamingRequireValidator(String schema,
            String externalSchemas, SchemaDialect defaultDialect, Backend backend, boolean fallback) {
        return ValidatorCompiler.compileStreamingRequireValidator(
                schema, externalSchemas, defaultDialect, backend, fallback);
    }
}
