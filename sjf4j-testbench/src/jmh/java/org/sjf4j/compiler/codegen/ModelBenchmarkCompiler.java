package org.sjf4j.compiler.codegen;

import org.sjf4j.binding.Binder;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.schema.SchemaDialect;

import java.io.IOException;

/** JMH-only access to the same generated reader and typed Check used by ModelCompiler. */
public final class ModelBenchmarkCompiler {
    private ModelBenchmarkCompiler() {}

    public interface Projection {
        Object read(byte[] input) throws IOException;
        boolean isValid(Object value);
    }

    public record Result(Projection projection, DynamicStreamingValidator pipeline,
                         String rootType, int pojos, int jojos, int fields) {}

    public static Result compile(String schema, SchemaDialect dialect, Binder<?, ?> binder)
            throws ReflectiveOperationException {
        String pkg = "org.sjf4j.compiler.model.generated";
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", dialect, binder, pkg);
        int pojos = 0, jojos = 0, fields = 0;
        for (var entry : unit.sources.entrySet()) {
            if (!entry.getKey().startsWith(pkg + ".Model_")) continue;
            if (entry.getValue().contains(" extends org.sjf4j.JsonObject")) jojos++;
            else pojos++;
            fields += (int) entry.getValue().lines().filter(line -> line.contains("@org.sjf4j.annotation.node.NodeProperty(")).count();
        }
        if (pojos + jojos != unit.modelClasses) throw new IllegalStateException("Model class count mismatch");
        String name = pkg + ".BenchmarkProjection";
        unit.sources.put(name, "package " + pkg + ";\n"
                + "public final class BenchmarkProjection implements " + Projection.class.getCanonicalName() + " {\n"
                + "  private final org.sjf4j.binding.Binder<?, ?> binder;\n"
                + "  private final Check check = org.sjf4j.CompiledInstances.create(Check.class);\n"
                + "  public BenchmarkProjection(org.sjf4j.binding.Binder<?, ?> binder) { this.binder = binder; }\n"
                + "  public Object read(byte[] input) throws java.io.IOException {\n"
                + "    try (org.sjf4j.binding.StreamingParser parser = binder.createParser(input)) {\n"
                + "      parser.beginDocument();\n"
                + "      Object value = ModelReader.read(parser);\n"
                + "      parser.endDocument();\n"
                + "      return value;\n"
                + "    }\n"
                + "  }\n"
                + "  public boolean isValid(Object value) { return check.isValid((" + unit.rootType + ") value, false); }\n"
                + "}\n");
        ClassLoader loader = JavaSourceCompiler.compile(unit.sources, unit.resources);
        Projection projection = Projection.class.cast(loader.loadClass(name)
                .getConstructor(Binder.class).newInstance(binder));
        return new Result(projection, unit.instantiate(loader, binder), unit.rootType, pojos, jojos, fields);
    }
}
