package org.sjf4j.compiler.codegen;

import org.sjf4j.Nodes;
import org.sjf4j.binding.Binder;
import org.sjf4j.compiler.CompilationException;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaRegistry;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/** Internal model-projected validation pipeline; not a public compiler API yet. */
final class ModelCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.model.generated";

    private ModelCompiler() {}

    static DynamicStreamingValidator compile(String schema, Binder<?, ?> binder) {
        Compilation compilation = prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, PACKAGE);
        return compilation.instantiate(JavaSourceCompiler.compile(compilation.sources, compilation.resources), binder);
    }

    /** Prepare one independent compilation unit for a single or batched javac task. */
    static Compilation prepare(String schema, String externalSchemas, SchemaDialect dialect,
                               Binder<?, ?> binder, String packageName) {
        if (!binder.config().exactNumbers) {
            throw new IllegalArgumentException("model validation requires exact numeric reads");
        }
        SchemaRegistry registry = new SchemaRegistry(dialect);
        Map<String, String> resources = new LinkedHashMap<>();
        String resourceRoot = packageName.replace('.', '/');
        String schemaPath = resourceRoot + "/schema.json";
        resources.put(schemaPath, schema);
        String externalAttribute = "";
        if (!externalSchemas.isEmpty()) {
            Object external = binder.readNode(externalSchemas, Object.class);
            Nodes.forEachObject(external, (uri, document) ->
                    registry.index(URI.create(uri), JsonSchema.fromNode(document)));
            String externalPath = resourceRoot + "/external.json";
            resources.put(externalPath, externalSchemas);
            externalAttribute = ", externalSchemasRef=\"classpath:/" + externalPath + "\"";
        }
        SchemaPlan plan = JsonSchema.fromJson(schema).formulate(registry);
        ModelPlan model = ModelPlanner.plan(plan);
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter models = new ModelEmitter(packageName, sources);
        String root = ModelReaderEmitter.emit(model, models, packageName, sources);
        int modelClasses = sources.size() - 1; // excluding ModelReader

        sources.put(packageName + ".Check", "package " + packageName + ";\n"
                + "@org.sjf4j.annotation.schema.CompiledValidator(fallback=true, defaultDialect="
                + "org.sjf4j.schema.SchemaDialect." + dialect.name() + ")\n"
                + "public interface Check {\n"
                + "  @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/" + schemaPath + "\""
                + externalAttribute + ")\n"
                + "  boolean isValid(" + root + " value, boolean strictFormat);\n}\n");

        StringBuilder facade = new StringBuilder("package ").append(packageName).append(";\n")
                .append("import org.sjf4j.CompiledInstances;\n")
                .append("import org.sjf4j.binding.Binder;\n")
                .append("import org.sjf4j.binding.StreamingParser;\n")
                .append("import org.sjf4j.exception.BindingException;\n")
                .append("import org.sjf4j.schema.SchemaPlan;\n")
                .append("import org.sjf4j.compiler.validator.DynamicStreamingValidator;\n")
                .append("import java.io.IOException;\n")
                .append("public final class ModelValidation implements DynamicStreamingValidator {\n")
                .append("  private final Binder<?, ?> binder;\n")
                .append("  private final SchemaPlan fallback;\n")
                .append("  private final Check check = CompiledInstances.create(Check.class);\n")
                .append("  public ModelValidation(Binder<?, ?> binder, SchemaPlan fallback) {\n")
                .append("    this.binder = binder;\n    this.fallback = fallback;\n  }\n");
        appendReplayable(facade, root, "String");
        appendReplayable(facade, root, "byte[]");
        // A non-replayable source cannot be re-read after a failed projection.
        // Preserve its existing raw validation semantics until that path has a
        // lossless single-pass projection/recovery strategy.
        appendRaw(facade, "java.io.Reader");
        appendRaw(facade, "java.io.InputStream");
        facade.append("}\n");
        sources.put(packageName + ".ModelValidation", facade.toString());
        return new Compilation(packageName, root, sources, resources, plan, modelClasses);
    }

    static final class Compilation {
        final String packageName;
        final String rootType;
        final Map<String, String> sources;
        final Map<String, String> resources;
        final SchemaPlan plan;
        final int modelClasses;

        Compilation(String packageName, String rootType, Map<String, String> sources, Map<String, String> resources,
                    SchemaPlan plan, int modelClasses) {
            this.packageName = packageName;
            this.rootType = rootType;
            this.sources = sources;
            this.resources = resources;
            this.plan = plan;
            this.modelClasses = modelClasses;
        }

        DynamicStreamingValidator instantiate(ClassLoader loader, Binder<?, ?> binder) {
            if (!binder.config().exactNumbers) {
                throw new IllegalArgumentException("model validation requires exact numeric reads");
            }
            try {
                return DynamicStreamingValidator.class.cast(loader.loadClass(packageName + ".ModelValidation")
                        .getConstructor(Binder.class, SchemaPlan.class).newInstance(binder, plan));
            } catch (ReflectiveOperationException | LinkageError e) {
                throw new CompilationException("cannot instantiate model validator", e);
            }
        }
    }

    private static void appendReplayable(StringBuilder out, String root, String inputType) {
        out.append("  @Override public boolean isValid(").append(inputType)
                .append(" input, boolean strictFormat) {\n")
                .append("    ").append(root).append(" value;\n")
                .append("    try (StreamingParser parser = binder.createParser(input)) {\n")
                .append("      parser.beginDocument();\n")
                .append("      value = ModelReader.read(parser);\n")
                .append("      parser.endDocument();\n")
                .append("    } catch (BindingException | IOException e) {\n")
                .append("      return fallback.isValid(binder.readNode(input, Object.class), strictFormat);\n")
                .append("    }\n")
                .append("    return check.isValid(value, strictFormat);\n  }\n");
    }

    private static void appendRaw(StringBuilder out, String inputType) {
        out.append("  @Override public boolean isValid(").append(inputType)
                .append(" input, boolean strictFormat) {\n")
                .append("    return fallback.isValid(binder.readNode(input, Object.class), strictFormat);\n  }\n");
    }
}
