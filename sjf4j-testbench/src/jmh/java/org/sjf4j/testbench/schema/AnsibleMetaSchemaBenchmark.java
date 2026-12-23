package org.sjf4j.testbench.schema;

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
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Compare validation-only and end-to-end read/validation over the pinned Ansible Meta corpus.
 * Each operation validates every document. Only bytes_* methods include parsing/model construction.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
@State(Scope.Thread)
public class AnsibleMetaSchemaBenchmark {
    private static final String SCHEMA = "classpath:/schema/realworld/ansible-meta-full/schema.json";
    private static final String DIRECTORY = "/schema/realworld/ansible-meta-full/";
    private static final ObjectMapper JACKSON = new ObjectMapper();

    @CompiledValidator
    public interface Checks {
        @ValidJsonSchema(ref = SCHEMA)
        boolean isValid(Map<String, Object> value);
    }

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true)
    public interface StreamingChecks {
        @ValidJsonSchema(ref = SCHEMA)
        boolean isValid(@Input byte[] value);
    }

    private static final Sjf4j RAW = Sjf4j.builder()
            .jsonProvider(new Jackson2BinderProvider()).exactNumbers(true).build();

    private StreamingChecks streaming;
    private final List<byte[]> bytesList = new ArrayList<>();
    private Checks compiled;
    private SchemaPlan runtime;
    private Validator corvus;
    private com.networknt.schema.Schema networknt;
    private final List<AnsibleMetaModel.Meta> pojos = new ArrayList<>();
    private final List<Map<String, Object>> maps = new ArrayList<>();
    private final List<JsonNode> trees = new ArrayList<>();
    private final List<JsonDocument> documents = new ArrayList<>();

    private static InputStream resource(String name) {
        InputStream input = AnsibleMetaSchemaBenchmark.class.getResourceAsStream(DIRECTORY + name);
        if (input == null) throw new IllegalStateException("Missing fixture: " + name);
        return input;
    }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String schema;
        try (InputStream input = resource("schema.json")) {
            schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        runtime = JsonSchema.fromJson(schema).formulate();
        compiled = CompiledInstances.create(Checks.class);
        streaming = CompiledInstances.create(StreamingChecks.class);
        corvus = Validator.compile(schema);
        networknt = com.networknt.schema.SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7)
                .getSchema(JACKSON.readTree(schema));
        networknt.initializeValidators();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                resource("instances.jsonl"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                JsonNode tree = JACKSON.readTree(bytes);
                Map<String, Object> map = JACKSON.readValue(bytes,
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                AnsibleMetaModel.Meta pojo = JACKSON.treeToValue(tree, AnsibleMetaModel.Meta.class);
                // Do not silently drop unknown properties or normalize absent/null members.
                if (!tree.equals(JACKSON.valueToTree(pojo))) {
                    throw new IllegalStateException("POJO does not preserve fixture #" + pojos.size());
                }
                JsonDocument document = JsonDocument.parse(bytes);
                if (!runtime.isValid(map, false)
                        || !compiled.isValid(map) || !AnsibleMetaManualValidator.isValid(pojo)
                        || !networknt.validate(tree, OutputFormat.BOOLEAN) || !corvus.isValid(document)
                        || !corvus.isValid(bytes) || !streaming.isValid(bytes)
                        || !runtime.isValid(RAW.fromJson(bytes), false)) {
                    throw new IllegalStateException("Invalid fixture #" + pojos.size());
                }
                bytesList.add(bytes);
                pojos.add(pojo);
                maps.add(map);
                trees.add(tree);
                documents.add(document);
            }
        }
        if (pojos.size() != 333) throw new IllegalStateException("Expected 333 Ansible Meta fixtures");
    }

    public static void main(String[] args) throws Exception {
        org.openjdk.jmh.Main.main(new String[]{AnsibleMetaSchemaBenchmark.class.getName()});
    }

    @Benchmark
    public boolean pojo_isValid_manual() {
        boolean valid = true;
        for (AnsibleMetaModel.Meta value : pojos) valid &= AnsibleMetaManualValidator.isValid(value);
        return valid;
    }

    @Benchmark
    public boolean map_isValid_runtime() {
        boolean valid = true;
        for (Map<String, Object> value : maps) valid &= runtime.isValid(value, false);
        return valid;
    }

    @Benchmark
    public boolean map_isValid_compiled() {
        boolean valid = true;
        for (Map<String, Object> value : maps) valid &= compiled.isValid(value);
        return valid;
    }

    @Benchmark
    public boolean jsonNode_isValid_networknt() {
        boolean valid = true;
        for (JsonNode value : trees) valid &= networknt.validate(value, OutputFormat.BOOLEAN);
        return valid;
    }

    @Benchmark
    public boolean jsonDocument_isValid_corvus() {
        boolean valid = true;
        for (JsonDocument value : documents) valid &= corvus.isValid(value);
        return valid;
    }

    @Benchmark
    public boolean bytes_corvus() {
        boolean valid = true;
        for (byte[] bytes : bytesList) valid &= corvus.isValid(bytes);
        return valid;
    }

    /** Parse a fresh Jackson tree and validate it with NetworkNT. */
    @Benchmark
    public boolean bytes_networknt() throws IOException {
        boolean valid = true;
        for (byte[] bytes : bytesList)
            valid &= networknt.validate(JACKSON.readTree(bytes), OutputFormat.BOOLEAN);
        return valid;
    }

    @Benchmark
    public boolean bytes_raw_runtime() {
        boolean valid = true;
        for (byte[] bytes : bytesList) valid &= runtime.isValid(RAW.fromJson(bytes), false);
        return valid;
    }

    @Benchmark
    @SuppressWarnings("unchecked")
    public boolean bytes_raw_compiled() {
        boolean valid = true;
        for (byte[] bytes : bytesList) valid &= compiled.isValid((Map<String, Object>) RAW.fromJson(bytes));
        return valid;
    }

    @Benchmark
    public boolean bytes_streaming() {
        boolean valid = true;
        for (byte[] bytes : bytesList) valid &= streaming.isValid(bytes);
        return valid;
    }
}
