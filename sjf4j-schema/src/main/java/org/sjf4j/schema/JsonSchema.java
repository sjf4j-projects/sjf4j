package org.sjf4j.schema;


import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.node.NodeMapper;

import java.io.Reader;


/**
 * Parsed JSON Schema document represented as an OBNT object node or value node.
 * <p>
 * Implementations are lightweight schema models. Runtime validation uses the
 * compiled {@link SchemaPlan} returned by {@link #formulate(SchemaRegistry)}.
 * A schema may be boolean ({@link BooleanSchema}) or object-shaped
 * ({@link ObjectSchema}); invalid schema content fails during parsing or
 * compilation rather than yielding a validation result for an instance.
 */
@OneOf(cases = {
        @OneOfCase(type = BooleanSchema.class),
        @OneOfCase(type = ObjectSchema.class),
})
public interface JsonSchema {

    /**
     * Compiles this schema into runtime evaluators.
     * <p>
     * Compilation resolves references, anchors, and keyword evaluators against
     * the provided registry's immutable planning policy and resource context.
     * References reuse completed plans from the registry and compile other
     * indexed resources only when needed. Explicit JSON Pointer misses may also
     * plan unindexed object or boolean schema nodes during reference binding.
     * Fallback is limited to the current local resource and cannot introduce new
     * resources. Explicit targets participate in the ordinary pending plan index.
     * No new plans are registered in the supplied registry. Global references
     * may trigger lazy compilation in the shared global registry. Passing {@code null} means "compile with an
     * empty external registry context".
     */
    SchemaPlan formulate(SchemaRegistry registry);


    /*
     * --------------------------------------------------------------
     * Default
     * --------------------------------------------------------------
     */
    /**
     * Compiles this schema with no caller-provided external registry.
     * <p>
     * Shared resources in {@link GlobalSchemas} are still available through the
     * registry. Global plans are compiled lazily in their own fixed environment.
     */
    default SchemaPlan formulate() {
        return formulate(null);
    }

    /**
     * @deprecated Use {@link #formulate(SchemaRegistry)} instead.
     */
    @Deprecated
    default SchemaPlan createPlan(SchemaRegistry registry) {
        return formulate(registry);
    }

    /**
     * @deprecated Use {@link #formulate()} instead.
     */
    @Deprecated
    default SchemaPlan createPlan() {
        return formulate();
    }

    /*
     * --------------------------------------------------------------
     * Static
     * --------------------------------------------------------------
     */

    /**
     * Parses JSON text into a schema model node using exact generic numeric reads.
     * <p>
     * The returned value is not compiled yet.
     */
    static JsonSchema fromJson(String json) {
        return SchemaSupport.readSchema(json);
    }

    /**
     * Reads a schema model directly from a reader using exact generic numeric reads.
     * The returned value is not compiled yet.
     */
    static JsonSchema fromJson(Reader reader) {
        return SchemaSupport.readSchema(reader);
    }

    /**
     * Creates a schema model from an already parsed OBNT representation.
     * Numeric precision already lost by the caller cannot be recovered.
     * <p>
     * The returned value is not compiled yet.
     */
    static JsonSchema fromNode(Object node) {
        return (JsonSchema) NodeMapper.convert(node, JsonSchema.class, false, NodeConfig.DEFAULT);
    }

}
