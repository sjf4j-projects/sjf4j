package org.sjf4j.schema;

import org.sjf4j.path.PathSegment;

import java.net.URI;

/**
 * Shared schema resources, including the official meta-schemas.
 * Register custom resources during application initialization, not concurrently.
 * Indexed definitions must not be modified or replaced. Plans are compiled lazily
 * in a fixed default planning environment and shared across registries.
 * Static references from a global plan can only target global resources.
 */
public final class GlobalSchemas {

    private static final SchemaRegistry REGISTRY = new SchemaRegistry();

    private GlobalSchemas() {}

    /** Indexes a schema with an absolute declared $id. */
    public static void index(JsonSchema schema) {
        index(null, schema);
    }

    /** Indexes a schema with its retrieval URI, without compiling it. */
    public static void index(URI retrievalUri, JsonSchema schema) {
        // Unlike a standalone boolean plan, a global resource must have a URI.
        if (retrievalUri == null && schema instanceof BooleanSchema) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_URI,
                    "missing root schema uri: specify $id or a retrieval URI",
                    PathSegment.Root.INSTANCE, null));
        }
        REGISTRY.index(retrievalUri, schema);
    }

    /** Resolves and caches a global plan; returns null for an unknown resource. */
    public static SchemaPlan resolve(URI uri) {
        return REGISTRY.resolve(uri);
    }

    /** Resolves a global root without falling back from the global registry itself. */
    static SchemaPlan resolve(String id, SchemaRegistry requester) {
        if (requester == REGISTRY) return null;
        SchemaPlan plan = REGISTRY.findLocalPlan(id);
        if (plan != null) return plan;
        return REGISTRY.findLocalResource(id) == null ? null : REGISTRY.resolve(id, null);
    }

    /** Finds an indexed global resource without triggering planning. */
    static SchemaResource find(String id) {
        return REGISTRY.findLocalResource(id);
    }

    private static final SchemaLoader.Local BUILTIN_SCHEMA_LOADER =
            new SchemaLoader.Local(SchemaLoader.DEFAULT_JSON_SCHEMA_DIR);

    static {
        _indexBuiltin("draft07/schema.json", "https://json-schema.org/draft-07/schema");

        _indexBuiltin("draft2019-09/meta/core.json", null);
        _indexBuiltin("draft2019-09/meta/applicator.json", null);
        _indexBuiltin("draft2019-09/meta/validation.json", null);
        _indexBuiltin("draft2019-09/meta/meta-data.json", null);
        _indexBuiltin("draft2019-09/meta/format.json", null);
        _indexBuiltin("draft2019-09/meta/content.json", null);
        _indexBuiltin("draft2019-09/schema.json", null);

        _indexBuiltin("draft2020-12/meta/core.json", null);
        _indexBuiltin("draft2020-12/meta/applicator.json", null);
        _indexBuiltin("draft2020-12/meta/validation.json", null);
        _indexBuiltin("draft2020-12/meta/meta-data.json", null);
        _indexBuiltin("draft2020-12/meta/format-annotation.json", null);
        _indexBuiltin("draft2020-12/meta/format-assertion.json", null);
        _indexBuiltin("draft2020-12/meta/unevaluated.json", null);
        _indexBuiltin("draft2020-12/meta/content.json", null);
        _indexBuiltin("draft2020-12/schema.json", null);
    }


    private static void _indexBuiltin(String filePath, String alias) {
        URI uri = SchemaLoader.DEFAULT_JSON_SCHEMA_DIR.resolve(filePath);
        JsonSchema schema = BUILTIN_SCHEMA_LOADER.load(uri);
        if (schema == null) throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_LOAD,
                "global schema not found", PathSegment.Root.INSTANCE, uri));
        if (!(schema instanceof ObjectSchema)) throw new SchemaException(SchemaUtil.formatSchemaLine(
                SchemaUtil.Code.SCHEMA_LOAD, "global schema must be object-shaped",
                PathSegment.Root.INSTANCE, uri));
        index(uri, schema);
        if (alias != null) index(URI.create(alias), schema);
    }
}
