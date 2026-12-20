package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SpecificationVersion;
import io.github.corvusdotnet.jsonschema.JsonDocument;
import io.github.corvusdotnet.jsonschema.Validator;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Sjf4j;
import org.sjf4j.backend.jackson2.binding.Jackson2BinderProvider;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.codegen.ModelBenchmarkCompiler;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.testbench.model.creek.ModelState;
import org.sjf4j.testbench.model.creek.TestModel;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Diagnostic schema-to-model comparison. Each operation validates one complete dataset.
 * Compilation, fixture checks and validation-only input materialization are outside timing.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class SchemaModelBenchmark {
    private static final ObjectMapper JACKSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final Sjf4j RAW = Sjf4j.builder()
            .jsonProvider(new Jackson2BinderProvider()).exactNumbers(true).build();

    private record Fixtures(String schema, SchemaDialect dialect, byte[][] bytes) {
        static Fixtures load(String dataset, ModelState modelState) throws IOException {
            String directory = "/schema/realworld/" + dataset + "/";
            boolean creek = dataset.equals("creek");
            String schema;
            try (InputStream input = resource(creek ? "/schema/creek-2020-12.json" : directory + "schema.json")) {
                schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            byte[][] bytes;
            if (creek) {
                bytes = new byte[][]{JACKSON.writeValueAsBytes(modelState.model)};
            } else {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        resource(directory + "instances.jsonl"), StandardCharsets.UTF_8))) {
                    bytes = reader.lines().filter(line -> !line.isBlank())
                            .map(line -> line.getBytes(StandardCharsets.UTF_8)).toArray(byte[][]::new);
                }
            }
            int expected = switch (dataset) {
                case "creek" -> 1;
                case "ansible-meta-full" -> 333;
                case "openapi" -> 20;
                default -> throw new IllegalArgumentException(dataset);
            };
            if (bytes.length != expected) throw new IllegalStateException("Unexpected " + dataset + " fixture count");
            return new Fixtures(schema, dataset.equals("ansible-meta-full")
                    ? SchemaDialect.DRAFT_07 : SchemaDialect.DRAFT_2020_12, bytes);
        }
    }

    private static InputStream resource(String path) {
        InputStream input = SchemaModelBenchmark.class.getResourceAsStream(path);
        if (input == null) throw new IllegalStateException("Missing fixture: " + path);
        return input;
    }

    @State(Scope.Thread)
    public static class Dataset {
        @Param({"creek", "ansible-meta-full", "openapi"})
        public String dataset;

        byte[][] bytes;
        Object[] raw, projected;
        JsonNode[] trees;
        JsonDocument[] documents;
        ModelBenchmarkCompiler.Result generated;
        DynamicValidator compiled;
        Validator corvus;
        com.networknt.schema.Schema networknt;
        SchemaStreamingBenchmark.StreamingValidator streaming;

        @Setup(Level.Trial)
        public void setup(ModelState modelState) throws Exception {
            Fixtures f = Fixtures.load(dataset, modelState);
            bytes = f.bytes;
            SchemaPlan runtime = JsonSchema.fromJson(f.schema).formulate(new SchemaRegistry(f.dialect));
            compiled = DynamicCompiler.compileValidator(f.schema, "", f.dialect, true);
            generated = ModelBenchmarkCompiler.compile(f.schema, f.dialect, RAW.jsonBinder());
            corvus = Validator.compile(f.schema);
            networknt = com.networknt.schema.SchemaRegistry.withDefaultDialect(f.dialect == SchemaDialect.DRAFT_07
                    ? SpecificationVersion.DRAFT_7 : SpecificationVersion.DRAFT_2020_12).getSchema(JACKSON.readTree(f.schema));
            networknt.initializeValidators();
            streaming = switch (dataset) {
                case "creek" -> CompiledInstances.create(SchemaStreamingBenchmark.CreekStreaming.class);
                case "ansible-meta-full" -> CompiledInstances.create(AnsibleMetaSchemaBenchmark.StreamingChecks.class)::isValid;
                case "openapi" -> CompiledInstances.create(SchemaStreamingBenchmark.OpenApiStreaming.class);
                default -> throw new IllegalArgumentException(dataset);
            };
            raw = new Object[bytes.length];
            projected = new Object[bytes.length];
            trees = new JsonNode[bytes.length];
            documents = new JsonDocument[bytes.length];
            for (int i = 0; i < bytes.length; i++) {
                byte[] input = bytes[i];
                raw[i] = RAW.fromJson(input);
                trees[i] = JACKSON.readTree(input);
                documents[i] = JsonDocument.parse(input);
                // Fail explicitly rather than silently timing raw replay as typed validation.
                projected[i] = generated.projection().read(input);
                if (!runtime.isValid(raw[i], false) || !compiled.isValid(raw[i])
                        || !generated.projection().isValid(projected[i]) || !generated.pipeline().isValid(input)
                        || !corvus.isValid(documents[i]) || !corvus.isValid(input)
                        || !networknt.validate(trees[i], OutputFormat.BOOLEAN) || !streaming.isValid(input)) {
                    throw new IllegalStateException("Validation disagreement: " + dataset + " #" + i);
                }
            }
            System.out.printf("MODEL dataset=%s documents=%d bytes=%d root=%s pojos=%d jojos=%d fields=%d validReplays=0%n",
                    dataset, bytes.length, Arrays.stream(bytes).mapToLong(b -> b.length).sum(),
                    generated.rootType(), generated.pojos(), generated.jojos(), generated.fields());
        }
    }

    private interface Handwritten {
        Object read(byte[] input) throws IOException;
        boolean isValid(Object input);
    }

    /** Only datasets with an existing handwritten typed model; no substituted baselines. */
    @State(Scope.Thread)
    public static class HandwrittenDataset {
        @Param({"creek", "ansible-meta-full"})
        public String dataset;
        byte[][] bytes;
        Object[] values;
        Handwritten model;

        @Setup(Level.Trial)
        public void setup(ModelState modelState) throws IOException {
            Fixtures f = Fixtures.load(dataset, modelState);
            bytes = f.bytes;
            model = switch (dataset) {
                case "creek" -> new Handwritten() {
                    public Object read(byte[] input) throws IOException {
                        return CreekSchemaBenchmark.CreekBinder.INSTANCE.readTestModel(input);
                    }
                    public boolean isValid(Object input) {
                        return CreekSchemaBenchmark.CreekValidator.INSTANCE.isValid((TestModel) input);
                    }
                };
                case "ansible-meta-full" -> new Handwritten() {
                    final AnsibleMetaSchemaBenchmark.TypedBinder binder =
                            CompiledInstances.create(AnsibleMetaSchemaBenchmark.TypedBinder.class);
                    final AnsibleMetaSchemaBenchmark.TypedChecks check =
                            CompiledInstances.create(AnsibleMetaSchemaBenchmark.TypedChecks.class);
                    public Object read(byte[] input) { return binder.read(input); }
                    public boolean isValid(Object input) { return check.isValid((AnsibleMetaTypedModel.Meta) input); }
                };
                default -> throw new IllegalArgumentException(dataset);
            };
            values = new Object[bytes.length];
            for (int i = 0; i < bytes.length; i++) {
                values[i] = model.read(bytes[i]);
                if (!model.isValid(values[i])) throw new IllegalStateException("Invalid handwritten fixture #" + i);
            }
        }
    }

    @Benchmark public boolean validate_generated(Dataset s) {
        boolean valid = true;
        for (Object value : s.projected) valid &= s.generated.projection().isValid(value);
        return valid;
    }

    @Benchmark public boolean validate_raw_compiled(Dataset s) {
        boolean valid = true;
        for (Object value : s.raw) valid &= s.compiled.isValid(value);
        return valid;
    }

    @Benchmark public boolean validate_networknt(Dataset s) {
        boolean valid = true;
        for (JsonNode value : s.trees) valid &= s.networknt.validate(value, OutputFormat.BOOLEAN);
        return valid;
    }

    @Benchmark public boolean validate_corvus(Dataset s) {
        boolean valid = true;
        for (JsonDocument value : s.documents) valid &= s.corvus.isValid(value);
        return valid;
    }

    @Benchmark public boolean validate_handwritten(HandwrittenDataset s) {
        boolean valid = true;
        for (Object value : s.values) valid &= s.model.isValid(value);
        return valid;
    }

    @Benchmark public boolean bytes_generated(Dataset s) {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.generated.pipeline().isValid(bytes);
        return valid;
    }

    @Benchmark public boolean bytes_raw_compiled(Dataset s) {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.compiled.isValid(RAW.fromJson(bytes));
        return valid;
    }

    @Benchmark public boolean bytes_streaming(Dataset s) {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.streaming.isValid(bytes);
        return valid;
    }

    @Benchmark public boolean bytes_networknt(Dataset s) throws IOException {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN);
        return valid;
    }

    @Benchmark public boolean bytes_corvus(Dataset s) {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.corvus.isValid(bytes);
        return valid;
    }

    @Benchmark public boolean bytes_handwritten(HandwrittenDataset s) throws IOException {
        boolean valid = true;
        for (byte[] bytes : s.bytes) valid &= s.model.isValid(s.model.read(bytes));
        return valid;
    }
}
