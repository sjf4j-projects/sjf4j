package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SpecificationVersion;
import io.github.corvusdotnet.jsonschema.JsonDocument;
import io.github.corvusdotnet.jsonschema.Validator;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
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

/** Validation-only comparison over the pinned Ansible Meta corpus.
 * One operation validates every document; all parsing and model construction are untimed.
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
    private static final ObjectMapper JACKSON = strictMapper();

    private static ObjectMapper strictMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.disable(com.fasterxml.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS);
        mapper.coercionConfigFor(com.fasterxml.jackson.databind.type.LogicalType.Textual)
                .setCoercion(com.fasterxml.jackson.databind.cfg.CoercionInputShape.Integer,
                        com.fasterxml.jackson.databind.cfg.CoercionAction.Fail)
                .setCoercion(com.fasterxml.jackson.databind.cfg.CoercionInputShape.Float,
                        com.fasterxml.jackson.databind.cfg.CoercionAction.Fail)
                .setCoercion(com.fasterxml.jackson.databind.cfg.CoercionInputShape.Boolean,
                        com.fasterxml.jackson.databind.cfg.CoercionAction.Fail);
        return mapper;
    }

    @CompiledValidator
    public interface Checks {
        @ValidJsonSchema(ref = SCHEMA)
        boolean isValid(Map<String, Object> value);
    }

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
                        || !networknt.validate(tree, OutputFormat.BOOLEAN) || !corvus.isValid(document)) {
                    throw new IllegalStateException("Invalid fixture #" + pojos.size());
                }
                pojos.add(pojo);
                maps.add(map);
                trees.add(tree);
                documents.add(document);
            }
        }
        verifyProjection();
        if (pojos.size() != 333) throw new IllegalStateException("Expected 333 Ansible Meta fixtures");
    }

    // Exercise absence, explicit null, open objects and union branches outside timing.
    private void verifyProjection() throws IOException {
        String[] cases = {
                "null", "{}", "{\"additionalProperties\":null}",
                "{\"allow_duplicates\":null}", "{\"allow_duplicates\":\"true\"}",
                "{\"collections\":[1]}", "{\"collections\":[null]}",
                "{\"dependencies\":[{}]}", "{\"dependencies\":[{\"role\":\"r\",\"extra\":null}]}",
                "{\"dependencies\":[{\"role\":null}]}",
                "{\"dependencies\":[{\"role\":\"r\",\"tags\":[1]}]}",
                "{\"dependencies\":[{\"role\":\"r\",\"when\":[\"x\"]}]}",
                "{\"galaxy_info\":{\"standalone\":false,\"description\":\"d\",\"cloud_platforms\":null}}",
                "{\"galaxy_info\":{\"standalone\":false,\"description\":\"d\",\"unknown\":1}}",
                "{\"galaxy_info\":{\"standalone\":false,\"description\":\"d\",\"platforms\":[{\"name\":\"Ubuntu\",\"versions\":[\"all\"]}]}}",
                "{\"galaxy_info\":{\"standalone\":false,\"description\":\"d\",\"platforms\":[{\"versions\":[\"all\"]}]}}",
                "{\"galaxy_info\":{\"standalone\":false,\"description\":\"d\",\"platforms\":[{\"name\":\"unknown\"}]}}"
        };
        for (String json : cases) {
            JsonNode tree = JACKSON.readTree(json);
            Object raw = JACKSON.readValue(json, Object.class);
            boolean expected = runtime.isValid(raw, false);
            boolean actual;
            AnsibleMetaModel.Meta model;
            try {
                model = JACKSON.treeToValue(tree, AnsibleMetaModel.Meta.class);
                actual = AnsibleMetaManualValidator.isValid(model);
            } catch (com.fasterxml.jackson.core.JsonProcessingException rejected) {
                model = null;
                actual = false;
            }
            if (expected != actual)
                throw new IllegalStateException("Projection disagreement: " + json);
            if (expected && !tree.equals(JACKSON.valueToTree(model)))
                throw new IllegalStateException("Projection lost presence: " + json);
        }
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
}
