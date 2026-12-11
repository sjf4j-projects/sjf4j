package org.sjf4j.schema;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.BinderFactory;
import org.sjf4j.path.PathSegment;

import java.io.Reader;

/**
 * Shared schema JSON binding and runtime support for generated validators.
 * Keeps schema document parsing independent of application runtime settings.
 */
public final class SchemaSupport {
    private SchemaSupport() {}

    /** Only schema JSON binding needs to initialize a backend. */
    private static final class BinderHolder {
        private static final Binder<?, ?> BINDER =
                BinderFactory.jsonProvider().create(NodeConfig.EXACT_NUMBERS);
    }

    static JsonSchema readSchema(String json) {
        return (JsonSchema) BinderHolder.BINDER.readNode(json, JsonSchema.class);
    }

    static JsonSchema readSchema(Reader reader) {
        return (JsonSchema) BinderHolder.BINDER.readNode(reader, JsonSchema.class);
    }

    /** Reads schema JSON literals and documents with exact generic numbers. */
    public static Object readJsonValue(String json) {
        return BinderHolder.BINDER.readNode(json, Object.class);
    }

    /** Writes a schema document or literal for compiled schema snapshots. */
    public static String writeJsonValue(Object node) {
        return BinderHolder.BINDER.writeNodeAsString(node);
    }

    /**
     * Executes a compiled validator's diagnostic fallback at its original
     * instance location, without exposing path-aware SchemaPlan APIs.
     */
    public static void requireValid(SchemaPlan plan, Object node,
                                    PathSegment instancePs, boolean strictFormat) {
        ValidationContext ctx = new ValidationContext(true, strictFormat, false);
        if (!plan.evaluate(node, instancePs, ctx)) {
            throw new ValidationException(ctx.toResult(false));
        }
    }

}
