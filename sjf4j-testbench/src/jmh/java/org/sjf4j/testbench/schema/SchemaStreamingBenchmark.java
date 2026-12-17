package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SpecificationVersion;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Sjf4j;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.backend.jackson2.binding.Jackson2BinderProvider;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.testbench.model.creek.ModelState;
import org.sjf4j.testbench.model.creek.TestModel;

import io.github.corvusdotnet.jsonschema.JsonDocument;
import io.github.corvusdotnet.jsonschema.Validator;
import org.sjf4j.compiler.validator.DynamicValidator;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end Creek JSON Schema validation from the same Jackson2-serialized
 * bytes, comparing NetworkNT, SJF4J Runtime, APT Streaming and Dynamic Streaming.
 *
 * <p>Runtime parses the bytes to an Object/OBNT value through SJF4J's Jackson2
 * binder. All four timed methods include parsing and validation. Schema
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
public class SchemaStreamingBenchmark {

    private static final ObjectMapper JACKSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private static final Sjf4j SJF4J = Sjf4j.builder()
            .jsonProvider(new Jackson2BinderProvider())
            .exactNumbers(true)
            .build();

    public static void main(String[] args) throws Exception {
        org.openjdk.jmh.Main.main(new String[]{SchemaStreamingBenchmark.class.getName()});
    }

    @State(Scope.Thread)
    public static class CreekState {
        private SchemaPlan runtime;
        private com.networknt.schema.Schema networknt;
        private StreamingValidator streaming;
        private DynamicStreamingValidator dynamicStreaming;
        private byte[] json;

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
            dynamicStreaming = DynamicCompiler.compileStreamingValidator(
                    schema, "", SchemaDialect.DRAFT_2020_12, Backend.JACKSON2, true);

            TestModel model = modelState.model;
            json = JACKSON.writeValueAsBytes(model);
            JsonNode jacksonNode = JACKSON.readTree(json);
            Object objectNode = SJF4J.fromJson(json);

            // Keep the same exact-number and non-strict-format semantics as the
            // existing Creek schema benchmark, and fail before measurement on drift.
            if (!runtime.isValid(objectNode, false)
                    || !networknt.validate(jacksonNode, OutputFormat.BOOLEAN)
                    || !streaming.isValid(json)
                    || !dynamicStreaming.isValid(json)) {
                throw new IllegalStateException("Creek validators disagree on the shared JSON fixture");
            }
            if (!(objectNode instanceof Map<?, ?> map)
                    || !(map.get("decimal") instanceof BigDecimal decimal)
                    || model.getDecimal().compareTo(decimal) != 0
                    || jacksonNode.get("decimal") == null
                    || !jacksonNode.get("decimal").isBigDecimal()
                    || model.getDecimal().compareTo(jacksonNode.get("decimal").decimalValue()) != 0) {
                throw new IllegalStateException("Creek fixture lost exact decimal precision");
            }
        }

    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface StreamingValidator {
        @ValidJsonSchema(ref = "classpath:/schema/creek-2020-12.json")
        boolean isValid(@Input byte[] json);
    }

    /** Jackson2 parses the full document to JsonNode before NetworkNT validation. */
    @Benchmark
    public boolean jackson2_networknt(CreekState state) throws IOException {
        return state.networknt.validate(JACKSON.readTree(state.json), OutputFormat.BOOLEAN);
    }

    /** SJF4J's Jackson2 binder parses the full document to Object/OBNT before Runtime validation. */
    @Benchmark
    public boolean jackson2_runtime(CreekState state) {
        return state.runtime.isValid(SJF4J.fromJson(state.json), false);
    }

    /** SJF4J Compiled Streaming validates the serialized bytes without a full OBNT tree. */
    @Benchmark
    public boolean jackson2_streaming(CreekState state) {
        return state.streaming.isValid(state.json);
    }

    /** Runtime-generated Streaming validator; compilation is outside measurement. */
    @Benchmark
    public boolean jackson2_dynamic_streaming(CreekState state) {
        return state.dynamicStreaming.isValid(state.json);
    }

    /** Original domain-inspired fixtures are bundled as classpath resources. */
    @State(Scope.Thread)
    public static class RealWorldState {
        @Param({"stylecop", "gitpod-configuration", "ansible-meta", "openapi"})
        public String dataset;

        private static InputStream resource(String path) {
            InputStream input = SchemaStreamingBenchmark.class.getResourceAsStream(path);
            if (input == null) throw new IllegalStateException("Missing fixture: " + path);
            return input;
        }

        private byte[][] documents;
        private SchemaPlan runtime;
        private com.networknt.schema.Schema networknt;
        private DynamicValidator compiled;
        private DynamicStreamingValidator streaming;
        private Validator corvus;

        @Setup(Level.Trial)
        public void setup() throws IOException {
            String directory = "/schema/realworld/" + dataset + "/";
            String schema;
            try (InputStream input = resource(directory + "schema.json")) {
                schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    resource(directory + "instances.jsonl"), StandardCharsets.UTF_8))) {
                documents = reader.lines().filter(line -> !line.isBlank())
                        .map(line -> line.getBytes(StandardCharsets.UTF_8))
                        .toArray(byte[][]::new);
            }
            if (documents.length == 0) {
                throw new IllegalStateException("Empty dataset: " + dataset);
            }
            SchemaDialect dialect = dataset.equals("openapi")
                    ? SchemaDialect.DRAFT_2020_12 : SchemaDialect.DRAFT_07;
            SpecificationVersion version = dataset.equals("openapi")
                    ? SpecificationVersion.DRAFT_2020_12 : SpecificationVersion.DRAFT_7;
            runtime = JsonSchema.fromJson(schema).formulate(new SchemaRegistry(dialect));
            networknt = com.networknt.schema.SchemaRegistry.withDefaultDialect(version)
                    .getSchema(JACKSON.readTree(schema));
            networknt.initializeValidators();
            compiled = DynamicCompiler.compileValidator(schema, "", dialect, true);
            streaming = DynamicCompiler.compileStreamingValidator(
                    schema, "", dialect, Backend.JACKSON2, true);
            corvus = Validator.compile(schema);
            for (int i = 0; i < documents.length; i++) {
                byte[] bytes = documents[i];
                Object node = SJF4J.fromJson(bytes);
                if (!runtime.isValid(node, false)
                        || !networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN)
                        || !compiled.isValid(node)
                        || !streaming.isValid(bytes)
                        || !corvus.isValid(JsonDocument.parse(bytes))) {
                    throw new IllegalStateException("Invalid fixture: " + dataset + " #" + i);
                }
            }
        }
    }

    // One operation is a complete pass over the dataset. All methods include parsing.
    @Benchmark
    public boolean realworld_networknt(RealWorldState state) throws IOException {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN);
        }
        return valid;
    }

    @Benchmark
    public boolean realworld_runtime(RealWorldState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.runtime.isValid(SJF4J.fromJson(bytes), false);
        }
        return valid;
    }

    @Benchmark
    public boolean realworld_compiled(RealWorldState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.compiled.isValid(SJF4J.fromJson(bytes));
        }
        return valid;
    }

    @Benchmark
    public boolean realworld_streaming(RealWorldState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.streaming.isValid(bytes);
        }
        return valid;
    }

    @Benchmark
    public boolean realworld_corvus(RealWorldState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.corvus.isValid(JsonDocument.parse(bytes));
        }
        return valid;
    }
}
