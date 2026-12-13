package org.sjf4j.testbench.node;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.NodeConfig;
import org.sjf4j.Sjf4j;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;

import java.util.concurrent.TimeUnit;

/** Same semantic fixtures for generic and adapter-native equality/hash. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ExternalEqualityBenchmark {
    @Param({"map", "jackson2", "jackson3", "gson", "jsonp"})
    public String backend;

    @Param({"32", "256"})
    public int size;

    private Object source, equal, different, duplicates;
    private SchemaPlan uniqueItems;

    @Setup
    public void setup() throws Exception {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(i).append(",\"value\":\"v").append(i).append("\"}");
        }
        String text = json.append(']').toString();
        String prefix = text.substring(0, text.lastIndexOf(',',
                text.lastIndexOf('{')));
        source = read(text);
        equal = read(text);
        different = read(prefix + ",{\"id\":-1,\"value\":\"changed\"}]");
        duplicates = read(prefix + ",{\"id\":0.0,\"value\":\"v0\"}]");
        uniqueItems = JsonSchema.fromJson("{\"uniqueItems\":true}")
                .formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        if (!equal() || different() || hash() != NodeWalker.hash(equal, NodeConfig.DEFAULT)
                || !unique() || duplicate()) {
            throw new IllegalStateException("Invalid external equality fixture");
        }
    }

    private Object read(String json) throws Exception {
        switch (backend) {
            case "jackson2": return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            case "jackson3": return new tools.jackson.databind.ObjectMapper().readTree(json);
            case "gson": return com.google.gson.JsonParser.parseString(json);
            case "jsonp":
                try (jakarta.json.JsonReader reader =
                             jakarta.json.Json.createReader(new java.io.StringReader(json))) {
                    return reader.readValue();
                }
            default: return Sjf4j.global().fromJson(json);
        }
    }

    @Benchmark public boolean equal() { return NodeWalker.equals(source, equal, NodeConfig.DEFAULT); }
    @Benchmark public boolean different() { return NodeWalker.equals(source, different, NodeConfig.DEFAULT); }
    @Benchmark public int hash() { return NodeWalker.hash(source, NodeConfig.DEFAULT); }
    @Benchmark public boolean unique() { return uniqueItems.isValid(source); }
    @Benchmark public boolean duplicate() { return uniqueItems.isValid(duplicates); }
}
