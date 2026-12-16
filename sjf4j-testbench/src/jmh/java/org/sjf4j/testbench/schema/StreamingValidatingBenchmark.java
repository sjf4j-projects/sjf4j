package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SpecificationVersion;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.testbench.model.creek.ModelState;
import org.sjf4j.testbench.model.creek.TestModel;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end Creek JSON Schema validation from the same Jackson2-serialized
 * bytes, comparing NetworkNT, SJF4J Runtime and SJF4J Compiled Streaming.
 *
 * <p>All three timed methods include Jackson2 parsing and validation. Schema
 * compilation, NetworkNT validator initialization and generated validator
 * construction are performed during trial setup.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
@State(Scope.Thread)
public class StreamingValidatingBenchmark {

    private static final ObjectMapper JACKSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private SchemaPlan runtime;
    private com.networknt.schema.Schema networknt;
    private StreamingValidator streaming;
    private byte[] json;

    public static void main(String[] args) throws Exception {
        org.openjdk.jmh.Main.main(new String[]{StreamingValidatingBenchmark.class.getName()});
    }

    @Setup(Level.Trial)
    public void setup(ModelState modelState) throws IOException {
        String schema;
        try (InputStream input = getClass().getResourceAsStream("/schema/creek-2020-12.json")) {
            if (input == null) {
                throw new IllegalStateException("Creek JSON Schema fixture not found");
            }
            schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        runtime = JsonSchema.fromJson(schema)
                .formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        networknt = com.networknt.schema.SchemaRegistry
                .withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(JACKSON.readTree(schema));
        networknt.initializeValidators();
        streaming = CompiledInstances.create(StreamingValidator.class);

        TestModel model = modelState.model;
        json = JACKSON.writeValueAsBytes(model);
        JsonNode parsed = JACKSON.readTree(json);

        // Keep the same exact-number and non-strict-format semantics as the
        // existing Creek schema benchmark, and fail before measurement on drift.
        if (!runtime.isValid(parsed, false)
                || !networknt.validate(parsed, OutputFormat.BOOLEAN)
                || !streaming.isValid(json)) {
            throw new IllegalStateException("Creek validators disagree on the shared JSON fixture");
        }
        if (parsed.get("decimal") == null || !parsed.get("decimal").isBigDecimal()
                || model.getDecimal().compareTo(parsed.get("decimal").decimalValue()) != 0) {
            throw new IllegalStateException("Jackson2 fixture lost exact Creek decimal precision");
        }
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface StreamingValidator {
        @ValidJsonSchema(ref = "classpath:/schema/creek-2020-12.json")
        boolean isValid(@Input byte[] json);
    }

    /** Jackson2 parses the full document to JsonNode before NetworkNT validation. */
    @Benchmark
    public boolean jackson2_networknt() throws IOException {
        return networknt.validate(JACKSON.readTree(json), OutputFormat.BOOLEAN);
    }

    /** Jackson2 parses the full document to JsonNode before SJF4J Runtime validation. */
    @Benchmark
    public boolean jackson2_runtime() throws IOException {
        return runtime.isValid(JACKSON.readTree(json), false);
    }

    /** SJF4J Compiled Streaming validates the serialized bytes without a full JsonNode tree. */
    @Benchmark
    public boolean jackson2_streaming() {
        return streaming.isValid(json);
    }
}
