package org.sjf4j.compiler.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SpecificationVersion;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.concurrent.TimeUnit;

/** Steady-state validation of the exact same Jackson2 tree, with setup excluded. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class DynamicValidationBenchmark {
    @Param({"simple", "nested"})
    public String shape;

    @Param({"valid", "invalid"})
    public String input;

    private JsonNode node;
    private SchemaPlan runtime;
    private DynamicValidator apt;
    private DynamicValidator dynamic;
    private com.networknt.schema.Schema networknt;

    @CompiledValidator
    public interface Simple extends DynamicValidator {
        @Override
        @ValidJsonSchema(SchemaWorkloads.SIMPLE)
        boolean isValid(Object value, boolean strictFormat);

        @Override
        @ValidJsonSchema(SchemaWorkloads.SIMPLE)
        void requireValid(Object value, boolean strictFormat);
    }

    @CompiledValidator
    public interface Nested extends DynamicValidator {
        @Override
        @ValidJsonSchema(SchemaWorkloads.NESTED)
        boolean isValid(Object value, boolean strictFormat);

        @Override
        @ValidJsonSchema(SchemaWorkloads.NESTED)
        void requireValid(Object value, boolean strictFormat);
    }

    @Setup(Level.Trial)
    public void setup() throws Exception {
        String schema = SchemaWorkloads.schema(shape);
        ObjectMapper mapper = new ObjectMapper();
        boolean expected = "valid".equals(input);
        node = mapper.readTree(SchemaWorkloads.instance(shape, expected));
        runtime = JsonSchema.fromJson(schema).formulate();
        apt = "simple".equals(shape) ? CompiledInstances.create(Simple.class)
                : CompiledInstances.create(Nested.class);
        dynamic = SchemaCompiler.compile(schema);
        networknt = com.networknt.schema.SchemaRegistry
                .withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(mapper.readTree(schema));
        networknt.initializeValidators();
        if (runtime() != expected || apt() != expected
                || dynamic() != expected || networknt() != expected) {
            throw new IllegalStateException("Validation mismatch: " + shape + "/" + input);
        }
    }

    @Benchmark public boolean runtime() { return runtime.isValid(node, false); }
    @Benchmark public boolean apt() { return apt.isValid(node, false); }
    @Benchmark public boolean dynamic() { return dynamic.isValid(node, false); }
    @Benchmark public boolean networknt() { return networknt.validate(node, OutputFormat.BOOLEAN); }
}
