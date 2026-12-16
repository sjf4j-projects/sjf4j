package org.sjf4j.compiler.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.concurrent.TimeUnit;

/** Separates complete per-schema preparation from the steady-state validator. */
@State(Scope.Thread)
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5)
@Measurement(iterations = 5)
@Fork(3)
@Threads(1)
public class SchemaCompilationBenchmark {
    @Param({"simple", "nested"})
    public String shape;

    private String schema;
    private JsonSchema parsed;

    @Setup(Level.Trial)
    public void setup() {
        schema = SchemaWorkloads.schema(shape);
        parsed = JsonSchema.fromJson(schema);
    }

    @Benchmark
    public SchemaPlan formulate() {
        return JsonSchema.fromJson(schema).formulate();
    }

    /** Isolates planning from JSON parsing and javac. Each call builds a fresh plan. */
    @Benchmark
    public SchemaPlan formulateParsed() {
        return parsed.formulate();
    }

    @Benchmark
    public DynamicValidator compile() {
        return DynamicCompiler.compileValidator(schema);
    }
}
