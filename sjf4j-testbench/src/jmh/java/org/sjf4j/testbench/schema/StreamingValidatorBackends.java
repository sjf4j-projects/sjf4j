package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end boolean validation of the same serialized JSON bytes and exact schema.
 * Only parser/binding and validation are measured; plans and fixtures are prebuilt.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class StreamingValidatorBackends {
    private static final String SCHEMA_START = """
            {"type":"array","minItems":1,"items":{
              "type":"object","required":["id","name","active","score","tags"],
              "additionalProperties":false,"properties":{
                "id":{"type":"integer","minimum":0},
                "name":{"type":"string","minLength":2,"maxLength":64},
                "active":{"type":"boolean"},
                "score":{"type":"number","minimum":0,"maximum":100},
                "tags":{"type":"array","minItems":1,"items":{"type":"string","minLength":1}
            """;
    private static final String SCHEMA_END = "}}}}";
    static final String DIRECT = SCHEMA_START + SCHEMA_END;
    static final String HYBRID = SCHEMA_START + ",\"uniqueItems\":true" + SCHEMA_END;

    public interface InputValidator {
        boolean isValid(byte[] input);
    }

    public interface DirectInput extends InputValidator {
        @Override
        @ValidJsonSchema(DIRECT)
        boolean isValid(@Input byte[] input);
    }

    public interface HybridInput extends InputValidator {
        @Override
        @ValidJsonSchema(HYBRID)
        boolean isValid(@Input byte[] input);
    }

    @CompiledValidator(backend = Backend.JACKSON2) public interface Jackson2Direct extends DirectInput {}
    @CompiledValidator(backend = Backend.JACKSON3) public interface Jackson3Direct extends DirectInput {}
    @CompiledValidator(backend = Backend.FASTJSON2) public interface Fastjson2Direct extends DirectInput {}
    @CompiledValidator(backend = Backend.GSON) public interface GsonDirect extends DirectInput {}
    @CompiledValidator(backend = Backend.JSONP) public interface JsonpDirect extends DirectInput {}
    @CompiledValidator(backend = Backend.SIMPLE) public interface SimpleDirect extends DirectInput {}

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true) public interface Jackson2Hybrid extends HybridInput {}
    @CompiledValidator(backend = Backend.JACKSON3, fallback = true) public interface Jackson3Hybrid extends HybridInput {}
    @CompiledValidator(backend = Backend.FASTJSON2, fallback = true) public interface Fastjson2Hybrid extends HybridInput {}
    @CompiledValidator(backend = Backend.GSON, fallback = true) public interface GsonHybrid extends HybridInput {}
    @CompiledValidator(backend = Backend.JSONP, fallback = true) public interface JsonpHybrid extends HybridInput {}
    @CompiledValidator(backend = Backend.SIMPLE, fallback = true) public interface SimpleHybrid extends HybridInput {}

    public interface NodeValidator {
        boolean isValid(Object value);
    }

    @CompiledValidator
    public interface DirectNode extends NodeValidator {
        @Override
        @ValidJsonSchema(DIRECT)
        boolean isValid(Object value);
    }

    @CompiledValidator
    public interface HybridNode extends NodeValidator {
        @Override
        @ValidJsonSchema(HYBRID)
        boolean isValid(Object value);
    }

    @State(Scope.Thread)
    public static class Data {
        @Param({"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE"})
        public String backend;

        @Param({"10", "1024"})
        public int sizeKb;

        @Param({"direct", "hybrid", "invalid_head"})
        public String workload;

        byte[] json;
        Binder<?, ?> binder;
        SchemaPlan runtime;
        NodeValidator compiled;
        InputValidator streaming;

        @Setup(Level.Trial)
        public void setup() {
            boolean hybrid = workload.equals("hybrid");
            boolean expected = !workload.equals("invalid_head");
            NodeConfig config = NodeConfig.EXACT_NUMBERS;
            switch (backend) {
                case "JACKSON2" -> {
                    binder = new Jackson2Binder(config);
                    streaming = hybrid ? CompiledInstances.create(Jackson2Hybrid.class) : CompiledInstances.create(Jackson2Direct.class);
                }
                case "JACKSON3" -> {
                    binder = new Jackson3Binder(config);
                    streaming = hybrid ? CompiledInstances.create(Jackson3Hybrid.class) : CompiledInstances.create(Jackson3Direct.class);
                }
                case "FASTJSON2" -> {
                    binder = new Fastjson2Binder(config);
                    streaming = hybrid ? CompiledInstances.create(Fastjson2Hybrid.class) : CompiledInstances.create(Fastjson2Direct.class);
                }
                case "GSON" -> {
                    binder = new GsonBinder(config);
                    streaming = hybrid ? CompiledInstances.create(GsonHybrid.class) : CompiledInstances.create(GsonDirect.class);
                }
                case "JSONP" -> {
                    binder = new JsonpBinder(config);
                    streaming = hybrid ? CompiledInstances.create(JsonpHybrid.class) : CompiledInstances.create(JsonpDirect.class);
                }
                case "SIMPLE" -> {
                    binder = new SimpleJsonBinder(config);
                    streaming = hybrid ? CompiledInstances.create(SimpleHybrid.class) : CompiledInstances.create(SimpleDirect.class);
                }
                default -> throw new IllegalArgumentException(backend);
            }
            runtime = JsonSchema.fromJson(hybrid ? HYBRID : DIRECT).formulate();
            compiled = hybrid ? CompiledInstances.create(HybridNode.class) : CompiledInstances.create(DirectNode.class);

            StringBuilder document = new StringBuilder(sizeKb * 1024 + 128).append('[');
            int count = 0;
            while (document.length() < sizeKb * 1024) {
                if (count != 0) document.append(',');
                document.append(user(count == 0 && !expected ? -1 : count, false));
                count++;
            }
            json = document.append(']').toString().getBytes(StandardCharsets.UTF_8);
            System.out.printf("Streaming Validator fixture %s %s %dKiB: %d bytes, %d users%n",
                    backend, workload, sizeKb, json.length, count);

            StreamingValidatorBackends b = new StreamingValidatorBackends();
            require(expected, b.raw_runtime(this), "raw + runtime");
            require(expected, b.raw_compiled(this), "raw + compiled");
            require(expected, b.streaming(this), "streaming");

            // Prove presence of the hybrid constraint and reject wrong data
            // independently of the large fixture before the measured calls.
            byte[] repeatedTags = ("[" + user(0, true) + "]").getBytes(StandardCharsets.UTF_8);
            Object raw = binder.readNode(repeatedTags, Object.class);
            require(!hybrid, runtime.isValid(raw), "runtime duplicate tags");
            require(!hybrid, compiled.isValid(raw), "compiled duplicate tags");
            require(!hybrid, streaming.isValid(repeatedTags), "streaming duplicate tags");
        }

        private static String user(int id, boolean duplicate) {
            return "{\"id\":" + id + ",\"name\":\"user-abcdefghijklmnopqrstuvwxyz\","
                    + "\"active\":true,\"score\":23.125,\"tags\":[\"alpha\",\"beta\",\""
                    + (duplicate ? "alpha" : "gamma") + "\"]}";
        }

        private void require(boolean expected, boolean actual, String implementation) {
            if (expected != actual) throw new AssertionError(backend + " " + workload + " " + implementation
                    + ": expected " + expected + ", got " + actual);
        }
    }

    @Benchmark public boolean raw_runtime(Data d) {
        return d.runtime.isValid(d.binder.readNode(d.json, Object.class));
    }

    @Benchmark public boolean raw_compiled(Data d) {
        return d.compiled.isValid(d.binder.readNode(d.json, Object.class));
    }

    @Benchmark public boolean streaming(Data d) {
        return d.streaming.isValid(d.json);
    }
}
