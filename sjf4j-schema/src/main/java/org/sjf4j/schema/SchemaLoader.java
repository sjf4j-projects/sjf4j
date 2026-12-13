package org.sjf4j.schema;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Loads a complete JSON Schema document from a retrieval URI.
 * Local implementations can resolve relative references against a configured
 * base URI. Resource loading does not select fragments or compile plans.
 */
@FunctionalInterface
public interface SchemaLoader {

    /** Default classpath directory for annotation-based schema discovery. */
    URI DEFAULT_JSON_SCHEMA_DIR = URI.create("classpath:/json-schemas/");

    /**
     * Returns the parsed document, or null if it is missing.
     * Any URI fragment is ignored for retrieval; fragment resolution belongs to SchemaRegistry.
     * The returned model does not carry its retrieval URI. Pass this loader to
     * {@link SchemaRegistry#resolve(URI, SchemaLoader)} to load missing references
     * while planning, or use {@link SchemaRegistry#index(URI, JsonSchema)} to
     * pre-register a document.
     */
    JsonSchema load(URI uri);

    /**
     * Returns whether this loader can attempt the URI. A registry uses this
     * to skip unsupported schemes and continue with its global resource catalog.
     * Custom loaders support all URIs by default and may narrow this predicate.
     */
    default boolean supports(URI uri) {
        Asserts.notNull(uri, "uri");
        return true;
    }

    /**
     * Resolves a reference to its retrieval URI. Loaders with a configured
     * base directory should override this method to resolve relative refs to absolute URIs.
     * Preserve any fragment for the caller's subsequent plan selection.
     */
    default URI resolve(URI uri) {
        return Asserts.notNull(uri, "uri");
    }

    /**
     * Parses a JSON object mapping absolute retrieval URIs to JSON Schema
     * documents, using the official JSON Schema Test Suite representation.
     */
    static Map<URI, JsonSchema> parseExternalSchemas(String json) {
        Object root = SchemaSupport.readJsonValue(Asserts.notNull(json, "json"));
        if (JsonType.of(root) != JsonType.OBJECT) {
            throw new IllegalArgumentException("externalSchemas must be a JSON object");
        }
        Map<URI, JsonSchema> result = new LinkedHashMap<URI, JsonSchema>();
        JsonObject object = NodeMapper.toJsonObject(root, NodeConfig.DEFAULT);
        for (Map.Entry<String, Object> entry : object.entrySet()) {
            URI uri;
            try {
                uri = URI.create(entry.getKey());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("invalid external schema URI: " + entry.getKey(), e);
            }
            if (!uri.isAbsolute() || uri.getRawFragment() != null) {
                throw new IllegalArgumentException(
                        "external schema retrieval URI must be absolute without a fragment: " + uri);
            }
            JsonType type = JsonType.of(entry.getValue());
            if (type != JsonType.OBJECT && type != JsonType.BOOLEAN) {
                throw new IllegalArgumentException(
                        "external schema must be an object or boolean: " + uri);
            }
            result.put(uri, JsonSchema.fromNode(entry.getValue()));
        }
        return result;
    }

    /**
     * Loads local {@code file:} and {@code classpath:} resources.
     * <p>
     * The base URI identifies a directory. An absolute {@code file:} or
     * {@code classpath:} URI is used as provided. A relative directory URI
     * (for example {@code schemas/} or {@code ./schemas/}) is interpreted as
     * a file-system directory relative to the JVM working directory
     * ({@code user.dir}), not the directory containing the application JAR.
     * Relative schema references are resolved against the resulting base URI.
     * Network schemes are not supported.
     */
    final class Local implements SchemaLoader {
        private final URI baseUri;
        private final ClassLoader classLoader;

        /**
         * Creates a loader rooted at a directory URI. Relative base URIs are
         * resolved as paths under the JVM working directory ({@code user.dir}).
         * Classpath resources are loaded with the loader that loaded SchemaLoader.
         */
        public Local(URI baseUri) {
            this(baseUri, SchemaLoader.class.getClassLoader());
        }

        /**
         * Creates a loader with an explicit ClassLoader for classpath resources.
         * This is useful when schema resources belong to a dynamically loaded
         * validator and are not visible to SchemaLoader's defining loader.
         */
        public Local(URI baseUri, ClassLoader classLoader) {
            this.classLoader = Asserts.notNull(classLoader, "classLoader");
            Asserts.notNull(baseUri, "baseUri");
            if (!baseUri.toString().endsWith("/") || baseUri.getRawQuery() != null
                    || baseUri.getRawFragment() != null) {
                throw new IllegalArgumentException("schema base URI must be a directory: " + baseUri);
            }
            if (baseUri.isAbsolute()) {
                this.baseUri = baseUri;
            } else {
                URI absolute = Paths.get(baseUri.getPath()).toAbsolutePath().normalize().toUri();
                this.baseUri = absolute.toString().endsWith("/")
                        ? absolute : URI.create(absolute.toString() + "/");
            }
        }

        public URI baseUri() {
            return baseUri;
        }

        /** Local loaders support only file and classpath retrieval URIs. */
        @Override
        public boolean supports(URI uri) {
            Asserts.notNull(uri, "uri");
            String scheme = uri.getScheme();
            return "file".equalsIgnoreCase(scheme) || "classpath".equalsIgnoreCase(scheme);
        }

        /** Resolves a relative reference against the configured schema directory. */
        @Override
        public URI resolve(URI uri) {
            return baseUri.resolve(Asserts.notNull(uri, "uri"));
        }

        /**
         * Reads UTF-8 JSON text through the existing local file/classpath lookup.
         * Unlike load(), the content need not represent a single JsonSchema.
         */
        public String readText(URI uri) {
            URI document = SchemaUtil.documentUri(resolve(uri));
            try (Reader reader = open(document, document.getScheme())) {
                if (reader == null) return null;
                StringBuilder text = new StringBuilder();
                char[] buf = new char[4096];
                for (int n; (n = reader.read(buf)) != -1;) text.append(buf, 0, n);
                return text.toString();
            } catch (IOException e) {
                throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_LOAD,
                        "failed to read schema resource", PathSegment.Root.INSTANCE, document), e);
            }
        }

        /** Loads the annotation's inline or local JSON resource map. */
        public Map<URI, JsonSchema> loadExternalSchemas(String inline, String ref) {
            if (inline != null && !inline.isEmpty()) return SchemaLoader.parseExternalSchemas(inline);
            if (ref == null || ref.trim().isEmpty()) return Collections.emptyMap();
            URI uri = resolve(URI.create(ref.trim()));
            String json = readText(uri);
            if (json == null) throw new IllegalArgumentException("externalSchemasRef not found: " + uri);
            return SchemaLoader.parseExternalSchemas(json);
        }

        @Override
        public JsonSchema load(URI uri) {
            URI document = SchemaUtil.documentUri(resolve(uri));
            String scheme = document.getScheme();
            try (Reader reader = open(document, scheme)) {
                return reader == null ? null : JsonSchema.fromJson(reader);
            } catch (IOException e) {
                throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_LOAD,
                        "failed to read schema resource", PathSegment.Root.INSTANCE, document), e);
            }
        }

        private Reader open(URI uri, String scheme) throws IOException {
            if ("file".equalsIgnoreCase(scheme)) {
                try {
                    return Files.newBufferedReader(Paths.get(uri), StandardCharsets.UTF_8);
                } catch (NoSuchFileException e) {
                    return null;
                }
            }
            if ("classpath".equalsIgnoreCase(scheme)) {
                String path = uri.getPath();
                if (path == null || path.isEmpty()) path = uri.getSchemeSpecificPart();
                // Treat classpath:/name and classpath:///name as the same resource.
                while (path.startsWith("/")) path = path.substring(1);
                InputStream stream = classLoader.getResourceAsStream(path);
                return stream == null ? null : new InputStreamReader(stream, StandardCharsets.UTF_8);
            }
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_LOAD,
                    "unsupported schema URI scheme '" + scheme + "'",
                    PathSegment.Root.INSTANCE, uri));
        }
    }
}
