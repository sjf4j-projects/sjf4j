package org.sjf4j.compiler.codegen;

import org.sjf4j.binding.Binder;
import org.sjf4j.compiler.CompilationException;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Internal model-projected validation pipeline; not a public compiler API yet. */
final class ModelCompiler {
    private static final String PACKAGE = "org.sjf4j.compiler.model.generated";
    private static final String SCHEMA = "org/sjf4j/compiler/model/generated/schema.json";

    private ModelCompiler() {}

    static DynamicStreamingValidator compile(String schema, Binder<?, ?> binder) {
        if (!binder.config().exactNumbers) {
            throw new IllegalArgumentException("model validation requires exact numeric reads");
        }
        SchemaPlan plan = JsonSchema.fromJson(schema).formulate();
        ModelPlan model = ModelPlanner.plan(plan);
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter models = new ModelEmitter(PACKAGE, sources);
        String root = ModelReaderEmitter.emit(model, models, PACKAGE, sources);

        sources.put(PACKAGE + ".Check", "package " + PACKAGE + ";\n"
                + "@org.sjf4j.annotation.schema.CompiledValidator(fallback=true)\n"
                + "public interface Check {\n"
                + "  @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/" + SCHEMA + "\")\n"
                + "  boolean isValid(" + root + " value, boolean strictFormat);\n}\n");

        StringBuilder facade = new StringBuilder("package ").append(PACKAGE).append(";\n")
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
        sources.put(PACKAGE + ".ModelValidation", facade.toString());

        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.singletonMap(SCHEMA, schema));
        try {
            return DynamicStreamingValidator.class.cast(loader.loadClass(PACKAGE + ".ModelValidation")
                    .getConstructor(Binder.class, SchemaPlan.class).newInstance(binder, plan));
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new CompilationException("cannot instantiate model validator", e);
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
