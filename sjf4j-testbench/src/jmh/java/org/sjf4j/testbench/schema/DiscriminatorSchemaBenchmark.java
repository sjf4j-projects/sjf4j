package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class DiscriminatorSchemaBenchmark {
    private static final String PLATFORM_SCHEMA = "{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform0\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v0\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform1\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v1\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform2\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v2\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform3\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v3\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform4\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v4\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform5\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v5\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform6\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v6\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform7\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v7\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform8\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v8\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform9\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v9\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform10\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v10\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform11\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v11\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform12\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v12\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform13\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v13\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform14\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v14\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform15\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v15\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform16\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v16\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform17\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v17\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform18\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v18\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform19\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v19\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform20\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v20\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform21\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v21\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform22\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v22\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform23\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v23\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform24\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v24\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform25\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v25\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform26\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v26\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform27\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v27\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform28\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v28\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform29\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v29\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform30\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v30\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform31\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v31\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform32\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v32\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform33\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v33\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform34\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v34\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform35\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v35\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform36\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v36\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform37\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v37\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform38\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v38\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform39\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v39\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform40\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v40\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform41\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v41\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform42\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v42\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform43\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v43\"]}}}},{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"platform44\"},\"versions\":{\"type\":\"array\",\"items\":{\"enum\":[\"all\",\"v44\"]}}}}]}";

    public static final class Platform {
        public String name;
        public List<String> versions;
        public Platform(String name, List<String> versions) {
            this.name = name;
            this.versions = versions;
        }
    }

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(PLATFORM_SCHEMA)
        boolean valid(Map<String, Object> value);
        @ValidJsonSchema(PLATFORM_SCHEMA)
        boolean valid(Platform value);
    }
    @CompiledValidator
    public interface AnsibleChecks {
        @ValidJsonSchema(ref = "classpath:/schema/realworld/ansible-meta-full/schema.json")
        boolean valid(Map<String, Object> value);
    }
    private AnsibleChecks ansible;
    private final List<Map<String, Object>> corpus = new ArrayList<>();
    private Checks checks;
    private Map<String, Object> first, last, missing;
    private Platform pojoFirst, pojoLast;
    @Setup
    public void setup() throws java.io.IOException {
        checks = CompiledInstances.create(Checks.class);
        ansible = CompiledInstances.create(AnsibleChecks.class);
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/schema/realworld/ansible-meta-full/instances.jsonl")),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                Map<String, Object> value = mapper.readValue(line,
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                if (!ansible.valid(value)) throw new AssertionError("Invalid fixture " + corpus.size());
                corpus.add(value);
            }
        }
        if (corpus.size() != 333) throw new AssertionError("Expected 333 fixtures");
        first = Map.of("name", "platform0", "versions", List.of("v0"));
        last = Map.of("name", "platform44", "versions", List.of("v44"));
        missing = Map.of("versions", List.of("v44"));
        pojoFirst = new Platform("platform0", List.of("v0"));
        pojoLast = new Platform("platform44", List.of("v44"));
        if (!checks.valid(pojoFirst) || !checks.valid(pojoLast)
                || checks.valid(new Platform("unknown", List.of("v0")))
                || checks.valid(new Platform("platform0", List.of("v44")))
                || checks.valid(new Platform(null, List.of("v0")))
                || checks.valid((Platform) null)) throw new AssertionError("POJO discriminator");
        if (!checks.valid(first) || !checks.valid(last) || !checks.valid(missing)
                || checks.valid(Map.of("name", "unknown"))) throw new AssertionError();
    }
    @Benchmark public boolean ansible() {
        boolean valid = true;
        for (Map<String, Object> value : corpus) valid &= ansible.valid(value);
        return valid;
    }
    @Benchmark public boolean pojoFirst() { return checks.valid(pojoFirst); }
    @Benchmark public boolean pojoLast() { return checks.valid(pojoLast); }
    @Benchmark public boolean first() { return checks.valid(first); }
    @Benchmark public boolean last() { return checks.valid(last); }
    @Benchmark public boolean missing() { return checks.valid(missing); }
}
