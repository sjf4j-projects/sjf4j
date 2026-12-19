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
    private static final String SCHEMA = "classpath:/schema/realworld/ansible-meta/schema.json";
    private static final String DIRECTORY = "/schema/realworld/ansible-meta/";
    private static final ObjectMapper JACKSON = new ObjectMapper();

    // The pinned corpus has tags on every role and two dependency object shapes.
    // Separate shapes preserve absent members instead of turning them into JSON null.
    public static final class Meta {
        public Role role;
        public List<Object> dependencies;
    }

    public static final class Role {
        public String name;
        public List<Platform> platforms;
        public List<String> tags;
    }

    public static final class Platform {
        public String name;
        public List<String> versions;
    }

    public static final class Dependency {
        public String role;
        public String source;
    }

    public static final class DetailedDependency {
        public String role;
        public String source;
        public String url;
        public String version;
    }

    @CompiledValidator
    public interface Checks {
        @ValidJsonSchema(ref = SCHEMA)
        boolean isValid(Meta value);

        @ValidJsonSchema(ref = SCHEMA)
        boolean isValid(Map<String, Object> value);
    }

    private Checks compiled;
    private SchemaPlan runtime;
    private Validator corvus;
    private com.networknt.schema.Schema networknt;
    private final List<Meta> pojos = new ArrayList<>();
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
                Meta pojo = JACKSON.treeToValue(tree, Meta.class);
                // Bind the object branch of the string/object union to a POJO.
                for (int i = 0; i < pojo.dependencies.size(); i++) {
                    JsonNode dependency = tree.get("dependencies").get(i);
                    if (dependency.isObject()) {
                        Object typed = dependency.has("url") || dependency.has("version")
                                ? JACKSON.treeToValue(dependency, DetailedDependency.class)
                                : JACKSON.treeToValue(dependency, Dependency.class);
                        pojo.dependencies.set(i, typed);
                    }
                }
                // Do not silently drop unknown properties or normalize absent/null members.
                if (!tree.equals(JACKSON.valueToTree(pojo))) {
                    throw new IllegalStateException("POJO does not preserve fixture #" + pojos.size());
                }
                JsonDocument document = JsonDocument.parse(bytes);
                if (!runtime.isValid(pojo, false) || !runtime.isValid(map, false)
                        || !compiled.isValid(pojo) || !compiled.isValid(map) || !manualIsValid(pojo)
                        || !networknt.validate(tree, OutputFormat.BOOLEAN) || !corvus.isValid(document)) {
                    throw new IllegalStateException("Invalid fixture #" + pojos.size());
                }
                pojos.add(pojo);
                maps.add(map);
                trees.add(tree);
                documents.add(document);
            }
        }
        if (pojos.size() != 100) throw new IllegalStateException("Expected 100 Ansible Meta fixtures");
    }

    public static void main(String[] args) throws Exception {
        org.openjdk.jmh.Main.main(new String[]{AnsibleMetaSchemaBenchmark.class.getName()});
    }

    @Benchmark
    public boolean pojo_isValid_runtime() {
        boolean valid = true;
        for (Meta value : pojos) valid &= runtime.isValid(value, false);
        return valid;
    }

    @Benchmark
    public boolean pojo_isValid_compiled() {
        boolean valid = true;
        for (Meta value : pojos) valid &= compiled.isValid(value);
        return valid;
    }

    // Static projection of the same schema onto the existing POJO model.
    // Declared properties are always present; null is a JSON null, not absence.
    static boolean manualIsValid(Meta value) {
        if (value == null || value.role == null || value.dependencies == null) return false;
        Role role = value.role;
        if (!validRoleName(role.name) || role.platforms == null || !validStrings(role.tags)) return false;
        for (int i = 0, n = role.platforms.size(); i < n; i++) {
            Platform platform = role.platforms.get(i);
            if (platform == null || !("linux".equals(platform.name) || "windows".equals(platform.name)
                    || "bsd".equals(platform.name)) || !validStrings(platform.versions)) return false;
        }
        for (int i = 0, n = value.dependencies.size(); i < n; i++) {
            Object item = value.dependencies.get(i);
            if (item instanceof String) continue;
            if (item instanceof Dependency) {
                Dependency dependency = (Dependency) item;
                if (dependency.role == null || !"local".equals(dependency.source)) return false;
            } else if (item instanceof DetailedDependency) {
                DetailedDependency dependency = (DetailedDependency) item;
                if (dependency.role == null || dependency.url == null || dependency.version == null
                        || !("local".equals(dependency.source) || "remote".equals(dependency.source))) return false;
            } else {
                return false;
            }
        }
        return true;
    }

    private static boolean validStrings(List<String> values) {
        if (values == null) return false;
        for (int i = 0, n = values.size(); i < n; i++) {
            if (values.get(i) == null) return false;
        }
        return true;
    }

    private static final java.util.regex.Pattern ROLE_NAME = java.util.regex.Pattern.compile("^[a-z][a-z0-9_]*$");

    private static boolean validRoleName(String name) {
        return name != null && ROLE_NAME.matcher(name).find();
    }

    @Benchmark
    public boolean pojo_isValid_manual() {
        boolean valid = true;
        for (Meta value : pojos) valid &= manualIsValid(value);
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
