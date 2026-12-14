package org.sjf4j.processor.schema;

import org.sjf4j.util.Strings;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.VocabularyRegistry;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.schema.PlanningOptions;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaUtil;
import org.sjf4j.schema.SchemaLoader;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.ObjectSchema;
import org.sjf4j.schema.SchemaSupport;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.tools.JavaFileObject;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.nio.file.NoSuchFileException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;

/**
 * Resolves complete schema documents at annotation-processing time.
 * Schemas are analyzed for code generation, but runtime fallback loads the
 * original sources; the parsed document text is not emitted into generated code.
 */
final class SchemaResourceResolver {

    static final class Snapshot {
        final String[] uris;
        final String[] documents;
        final Set<String> externalUris;
        final String selectedUri;

        final SchemaPlan selectedPlan;
        final SchemaDialect defaultDialect;
        final String vocabularyFallback;
        final boolean hasDynamicRef;

        Snapshot(Map<URI, String> resources, URI selectedUri, Set<URI> externalSchemas,
                 SchemaRegistry registry, SchemaPlan selectedPlan) {
            this.selectedPlan = selectedPlan;
            this.defaultDialect = registry.getDefaultDialect();
            String unsupportedVocabulary = null;
            boolean dynamic = false;
            for (SchemaPlan plan : registry.resolvedPlans(selectedPlan)) {
                String keyword = null;
                if (plan.schema() instanceof ObjectSchema) {
                    ObjectSchema schema = (ObjectSchema) plan.schema();
                    String metaSchema = schema.getString("$schema");
                    if (schema.getNode("$vocabulary") != null) keyword = "$vocabulary";
                    else if (metaSchema != null && SchemaDialect.detect(metaSchema) == null) keyword = "$schema";
                }
                if (keyword == null && plan.hasVocabulary(VocabularyRegistry.DRAFT_2020_12_VOCAB_FORMAT_ASSERTION)) {
                    keyword = "format-assertion";
                }
                if (keyword != null) {
                    String reason = keyword + " at " + plan.schemaUri()
                            + " requires runtime vocabulary interpretation";
                    if (unsupportedVocabulary == null || reason.compareTo(unsupportedVocabulary) < 0)
                        unsupportedVocabulary = reason;
                }
                if (!dynamic) {
                    for (Evaluator evaluator : plan.evaluators()) {
                        if (evaluator instanceof Evaluator.DynamicRefEvaluator) {
                            dynamic = true;
                            break;
                        }
                    }
                }
            }
            this.vocabularyFallback = unsupportedVocabulary;
            this.hasDynamicRef = dynamic;
            this.selectedUri = selectedUri.toString();
            this.externalUris = new HashSet<String>();
            for (URI uri : externalSchemas) externalUris.add(uri.toString());
            uris = new String[resources.size()];
            documents = new String[resources.size()];
            int i = 0;
            for (Map.Entry<URI, String> entry : resources.entrySet()) {
                uris[i] = entry.getKey().toString();
                documents[i++] = entry.getValue();
            }
        }
    }

    /** Complete identity of a binding's retrieval and planning inputs. */
    private static final class CacheKey {
        private final Path resourceDirectory;
        private final String inline;
        private final String ref;
        private final String origin;
        private final String externalSchemas;
        private final String externalSchemasRef;

        CacheKey(Path resourceDirectory, String inline, String ref, String origin,
                 String externalSchemas, String externalSchemasRef) {
            this.resourceDirectory = resourceDirectory;
            this.inline = inline;
            this.ref = ref;
            this.origin = origin;
            this.externalSchemas = externalSchemas;
            this.externalSchemasRef = externalSchemasRef;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof CacheKey)) return false;
            CacheKey that = (CacheKey) other;
            return Objects.equals(resourceDirectory, that.resourceDirectory)
                    && inline.equals(that.inline)
                    && ref.equals(that.ref)
                    && Objects.equals(origin, that.origin)
                    && externalSchemas.equals(that.externalSchemas)
                    && externalSchemasRef.equals(that.externalSchemasRef);
        }

        @Override
        public int hashCode() {
            return Objects.hash(resourceDirectory, inline, ref, origin, externalSchemas, externalSchemasRef);
        }
    }

    private final CompilationContext context;
    private final PlanningOptions planningOptions;
    private final SchemaDialect defaultDialect;
    // One resolver per compiled interface; never share across regex engines or dialects.
    private final Map<CacheKey, Snapshot> snapshots = new LinkedHashMap<>();

    SchemaResourceResolver(CompilationContext context, RegexEngine engine, SchemaDialect defaultDialect) {
        this.context = context;
        this.defaultDialect = defaultDialect;
        this.planningOptions = PlanningOptions.builder().regexEngine(engine).build();
    }

    Snapshot resolve(ValidJsonSchema annotation, String ownerName, String originName,
                     Element sourceElement) {
        Path resourceDirectory = findResourceDirectory(sourceElement);
        String inline = annotation.value();
        String ref = annotation.ref().trim();
        // Inline bindings have their own retrieval URI; implicit file names
        // depend on the owner. Explicit resource bindings can share across
        // methods and Java projections, but not across resource directories
        // or external mappings. The selected fragment is part of ref.
        CacheKey key = new CacheKey(resourceDirectory, inline, ref,
                !inline.isEmpty() ? originName : ref.isEmpty() ? ownerName : null,
                annotation.externalSchemas(), annotation.externalSchemasRef().trim());
        Snapshot existing = snapshots.get(key);
        if (existing != null) return existing;
        Snapshot snapshot = resolveUncached(annotation, ownerName, originName, resourceDirectory);
        snapshots.put(key, snapshot);
        return snapshot;
    }

    private Snapshot resolveUncached(ValidJsonSchema annotation, String ownerName, String originName,
                                     Path resourceDirectory) {
        String externalJson = annotation.externalSchemas();
        if (externalJson.isEmpty() && !annotation.externalSchemasRef().trim().isEmpty()) {
            URI externalRef = SchemaLoader.DEFAULT_JSON_SCHEMA_DIR.resolve(
                    annotation.externalSchemasRef().trim());
            externalJson = read(externalRef, resourceDirectory);
            if (externalJson == null) {
                throw new IllegalArgumentException("externalSchemasRef not found: " + externalRef);
            }
        }
        Map<URI, JsonSchema> external = externalJson.isEmpty()
                ? Collections.emptyMap() : SchemaLoader.parseExternalSchemas(externalJson);
        String inline = annotation.value();
        String ref = annotation.ref().trim();
        URI documentUri;
        URI selectedUri;
        String rootDocument;
        boolean rootFromExternal = false;

        if (!inline.isEmpty()) {
            documentUri = URI.create("sjf4j:/" + originName + "/");
            selectedUri = documentUri;
            rootDocument = inline;
        } else {
            URI baseDir = SchemaLoader.DEFAULT_JSON_SCHEMA_DIR;
            if (!ref.isEmpty()) {
                selectedUri = baseDir.resolve(ref);
                if (!selectedUri.isAbsolute()) throw new IllegalArgumentException("non-absolute schema URI: " + ref);
                // Fragments select a schema within the resource; they are not
                // part of the document retrieval URI.
                documentUri = SchemaUtil.documentUri(selectedUri);
                if ("classpath".equals(documentUri.getScheme()) || "file".equals(documentUri.getScheme())) {
                    rootDocument = read(documentUri, resourceDirectory);
                } else {
                    JsonSchema mapped = external.get(documentUri);
                    if (mapped != null) {
                        rootDocument = SchemaSupport.writeJsonValue(mapped);
                        rootFromExternal = true;
                    } else {
                        rootDocument = null;
                    }
                }
            } else {
                String simple = ownerName.substring(ownerName.lastIndexOf('.') + 1);
                documentUri = baseDir.resolve(simple + ".json");
                rootDocument = read(documentUri, resourceDirectory);
                if (rootDocument == null) {
                    String snake = Strings.toSnakeCase(simple);
                    documentUri = baseDir.resolve(snake + ".json");
                }
                selectedUri = documentUri;
                rootDocument = read(documentUri, resourceDirectory);
            }
            if (rootDocument == null) {
                throw new IllegalArgumentException("schema resource not found: " + documentUri
                        + " (resource not found on the compilation classpath or alongside the source set)");
            }
        }

        Map<URI, String> resources = new LinkedHashMap<URI, String>();
        resources.put(documentUri, rootDocument);

        // externalSchemas is an input representation; the registry only sees
        // ordinary (retrieval URI, JsonSchema) pairs.
        for (Map.Entry<URI, JsonSchema> entry : external.entrySet()) {
            String document = SchemaSupport.writeJsonValue(entry.getValue());
            String present = resources.get(entry.getKey());
            if (present != null) {
                if (!(entry.getKey().equals(documentUri) && rootFromExternal)) {
                    throw new IllegalArgumentException("duplicate external schema URI: " + entry.getKey());
                }
            } else {
                resources.put(entry.getKey(), document);
            }
        }

        // Index the supplied documents once. The Planner discovers references
        // while building the actual graph, and requests missing documents by
        // their resolved retrieval URI. No second traversal of keyword JSON.
        SchemaRegistry registry = new SchemaRegistry(defaultDialect, planningOptions);
        if (!rootFromExternal) registry.index(documentUri, JsonSchema.fromJson(rootDocument));
        external.forEach(registry::index);
        SchemaPlan selected = registry.resolve(selectedUri, uri -> {
            if (!"classpath".equals(uri.getScheme()) && !"file".equals(uri.getScheme())) return null;
            String contents = read(uri, resourceDirectory);
            if (contents == null) return null;
            JsonSchema loaded = JsonSchema.fromJson(contents);
            resources.put(uri, contents);
            return loaded;
        });
        if (selected == null) throw new IllegalArgumentException("unresolved selected schema: " + selectedUri);
        return new Snapshot(resources, selectedUri, external.keySet(), registry, selected);
    }

    private String read(URI uri, Path resourceDirectory) {
        URI document = SchemaUtil.documentUri(uri);
        try (Reader reader = openResource(document, resourceDirectory)) {
            if (reader == null) return null;
            StringBuilder text = new StringBuilder();
            char[] buf = new char[4096];
            for (int n; (n = reader.read(buf)) != -1;) text.append(buf, 0, n);
            return text.toString();
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot load schema: " + document, e);
        }
    }

    private Reader openResource(URI uri, Path resourceDirectory) throws IOException {
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            try {
                return Files.newBufferedReader(Paths.get(uri), StandardCharsets.UTF_8);
            } catch (NoSuchFileException e) {
                return null;
            }
        }
        if (!"classpath".equalsIgnoreCase(uri.getScheme())) {
            throw new IOException("unsupported compile-time schema URI: " + uri);
        }
        String path = uri.getPath();
        // classpath:/name and classpath:///name are both absolute classpath
        // resource references; classpath resources themselves have no leading slash.
        while (path.startsWith("/")) path = path.substring(1);
        for (StandardLocation location : new StandardLocation[]{
                StandardLocation.CLASS_PATH, StandardLocation.CLASS_OUTPUT, StandardLocation.SOURCE_PATH}) {
            try {
                FileObject file = context.filer.getResource(location, "", path);
                return file.openReader(true);
            } catch (IOException | IllegalArgumentException ignored) {
                // Continue searching compiler resource locations.
            }
        }
        // In javac/IDEA, resources in src/<sourceSet>/resources may not have
        // been copied to the compilation classpath when annotation processing runs.
        // Resolve them relative to the Java source being compiled, not user.dir
        // (which can point to a different module in multi-project builds).
        if (resourceDirectory != null) {
            Path file = resourceDirectory.resolve(path).normalize();
            if (file.startsWith(resourceDirectory) && Files.isRegularFile(file)) {
                return Files.newBufferedReader(file, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /**
     * Finds the conventional resources root belonging to the Java compilation
     * unit. This is a fallback only: compiler resource locations take precedence.
     * No Gradle/Maven/IDEA-specific APIs or project-wide directory search.
     */
    private Path findResourceDirectory(Element sourceElement) {
        if (sourceElement == null) return null;
        try {
            URI uri = sourceUri(sourceElement);
            if (uri == null) return null;
            if (!"file".equalsIgnoreCase(uri.getScheme())) return null;
            Path directory = Paths.get(uri).toAbsolutePath().normalize().getParent();
            while (directory != null) {
                Path name = directory.getFileName();
                if (name != null && "java".equals(name.toString())) {
                    Path sourceSet = directory.getParent();
                    if (sourceSet != null) {
                        Path src = sourceSet.getParent();
                        Path srcName = src == null ? null : src.getFileName();
                        if (srcName != null && "src".equals(srcName.toString())) {
                            return sourceSet.resolve("resources").normalize();
                        }
                    }
                }
                directory = directory.getParent();
            }
        } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
            // Some source URIs cannot be represented as local file paths.
        }
        return null;
    }

    /**
     * Uses the javac Tree API when present without linking it at compile time:
     * this processor is compiled with --release 8, where com.sun.source.* is
     * intentionally unavailable on the Java platform API surface.
     */
    private URI sourceUri(Element element) {
        try {
            Class<?> treesType = Class.forName("com.sun.source.util.Trees");
            Object trees = treesType.getMethod("instance", ProcessingEnvironment.class)
                    .invoke(null, context.processingEnvironment);
            Object treePath = treesType.getMethod("getPath", Element.class).invoke(trees, element);
            if (treePath == null) return null;

            Class<?> pathType = Class.forName("com.sun.source.util.TreePath");
            Object unit = pathType.getMethod("getCompilationUnit").invoke(treePath);
            Class<?> unitType = Class.forName("com.sun.source.tree.CompilationUnitTree");
            JavaFileObject file = (JavaFileObject) unitType.getMethod("getSourceFile").invoke(unit);
            return file == null ? null : file.toUri();
        } catch (ReflectiveOperationException | IllegalArgumentException | SecurityException ignored) {
            // Other compilers or processing wrappers may not expose the Tree API.
            return null;
        }
    }
}
