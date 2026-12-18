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

/** End-to-end parsing and validation across five datasets. */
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

    static final Sjf4j SJF4J = Sjf4j.builder()
            .jsonProvider(new Jackson2BinderProvider())
            .exactNumbers(true)
            .build();

    public static void main(String[] args) throws Exception {
        org.openjdk.jmh.Main.main(new String[]{SchemaStreamingBenchmark.class.getName()});
    }

    public interface StreamingValidator {
        boolean isValid(byte[] json);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface CreekStreaming extends StreamingValidator {
        @Override
        @ValidJsonSchema(ref = "classpath:/schema/creek-2020-12.json")
        boolean isValid(@Input byte[] json);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface StyleCopStreaming extends StreamingValidator {
        @Override
        @ValidJsonSchema(ref = "classpath:/schema/realworld/stylecop/schema.json")
        boolean isValid(@Input byte[] json);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface GitpodStreaming extends StreamingValidator {
        @Override
        @ValidJsonSchema(ref = "classpath:/schema/realworld/gitpod-configuration/schema.json")
        boolean isValid(@Input byte[] json);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface AnsibleStreaming extends StreamingValidator {
        @Override
        @ValidJsonSchema(ref = "classpath:/schema/realworld/ansible-meta/schema.json")
        boolean isValid(@Input byte[] json);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface OpenApiStreaming extends StreamingValidator {
        @Override
        @ValidJsonSchema(ref = "classpath:/schema/realworld/openapi/schema.json")
        boolean isValid(@Input byte[] json);
    }

    /** Synthetic and pinned upstream fixtures are prepared as classpath resources. */
    @State(Scope.Thread)
    public static class DatasetState {
        @Param({"creek", "stylecop", "gitpod-configuration", "ansible-meta", "openapi"})
        public String dataset;

        private static InputStream resource(String path) {
            InputStream input = SchemaStreamingBenchmark.class.getResourceAsStream(path);
            if (input == null) throw new IllegalStateException("Missing fixture: " + path);
            return input;
        }

        byte[][] documents;
        SchemaPlan runtime;
        private com.networknt.schema.Schema networknt;
        DynamicValidator compiled;
        DynamicStreamingValidator streaming;
        private StreamingValidator apt;
        Validator corvus;

        @Setup(Level.Trial)
        public void setup(ModelState modelState) throws IOException {
            String directory = "/schema/realworld/" + dataset + "/";
            String schema;
            try (InputStream input = resource(dataset.equals("creek") ? "/schema/creek-2020-12.json" : directory + "schema.json")) {
                schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (dataset.equals("creek")) {
                documents = new byte[][]{JACKSON.writeValueAsBytes(modelState.model)};
                Object node = SJF4J.fromJson(documents[0]);
                JsonNode tree = JACKSON.readTree(documents[0]);
                if (!(node instanceof Map<?, ?> map)
                        || !(map.get("decimal") instanceof BigDecimal decimal)
                        || modelState.model.getDecimal().compareTo(decimal) != 0
                        || !tree.get("decimal").isBigDecimal()
                        || modelState.model.getDecimal().compareTo(tree.get("decimal").decimalValue()) != 0) {
                    throw new IllegalStateException("Creek fixture lost exact decimal precision");
                }
            } else try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    resource(directory + "instances.jsonl"), StandardCharsets.UTF_8))) {
                documents = reader.lines().filter(line -> !line.isBlank())
                        .map(line -> line.getBytes(StandardCharsets.UTF_8))
                        .toArray(byte[][]::new);
            }
            if (dataset.equals("openapi") && documents.length != 107) {
                throw new IllegalStateException("Expected 107 upstream OpenAPI documents, got " + documents.length);
            }
            if (documents.length == 0) {
                throw new IllegalStateException("Empty dataset: " + dataset);
            }
            SchemaDialect dialect = (dataset.equals("openapi") || dataset.equals("creek"))
                    ? SchemaDialect.DRAFT_2020_12 : SchemaDialect.DRAFT_07;
            SpecificationVersion version = (dataset.equals("openapi") || dataset.equals("creek"))
                    ? SpecificationVersion.DRAFT_2020_12 : SpecificationVersion.DRAFT_7;
            runtime = JsonSchema.fromJson(schema).formulate(new SchemaRegistry(dialect));
            networknt = com.networknt.schema.SchemaRegistry.withDefaultDialect(version)
                    .getSchema(JACKSON.readTree(schema));
            networknt.initializeValidators();
            compiled = DynamicCompiler.compileValidator(schema, "", dialect, true);
            streaming = DynamicCompiler.compileStreamingValidator(
                    schema, "", dialect, Backend.JACKSON2, true);
            apt = switch (dataset) {
                case "creek" -> CompiledInstances.create(CreekStreaming.class);
                case "stylecop" -> CompiledInstances.create(StyleCopStreaming.class);
                case "gitpod-configuration" -> CompiledInstances.create(GitpodStreaming.class);
                case "ansible-meta" -> CompiledInstances.create(AnsibleStreaming.class);
                case "openapi" -> CompiledInstances.create(OpenApiStreaming.class);
                default -> throw new IllegalArgumentException(dataset);
            };
            corvus = Validator.compile(schema);
            for (int i = 0; i < documents.length; i++) {
                byte[] bytes = documents[i];
                Object node = SJF4J.fromJson(bytes);
                if (!runtime.isValid(node, false)
                        || !networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN)
                        || !compiled.isValid(node)
                        || !streaming.isValid(bytes)
                        || !apt.isValid(bytes)
                        || !corvus.isValid(bytes)) {
                    throw new IllegalStateException("Invalid fixture: " + dataset + " #" + i);
                }
            }
        }
    }

    // One operation is a complete pass over the dataset. All methods include parsing.
    @Benchmark
    public boolean networknt(DatasetState state) throws IOException {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN);
        }
        return valid;
    }

    @Benchmark
    public boolean runtime(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.runtime.isValid(SJF4J.fromJson(bytes), false);
        }
        return valid;
    }

    @Benchmark
    public boolean dynamic_node(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.compiled.isValid(SJF4J.fromJson(bytes));
        }
        return valid;
    }

    @Benchmark
    public boolean dynamic_streaming(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.streaming.isValid(bytes);
        }
        return valid;
    }

    @Benchmark
    public boolean corvus(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.corvus.isValid(bytes);
        }
        return valid;
    }
    @Benchmark
    public boolean compiled_streaming(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) {
            valid &= state.apt.isValid(bytes);
        }
        return valid;
    }
}
