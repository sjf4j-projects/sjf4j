package org.sjf4j.testbench.schema;

import io.github.corvusdotnet.jsonschema.JsonDocument;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

import java.util.concurrent.TimeUnit;

import static org.sjf4j.testbench.schema.SchemaStreamingBenchmark.SJF4J;
import org.sjf4j.testbench.schema.SchemaStreamingBenchmark.DatasetState;

/** Diagnostic only: separate parsing, node validation and direct byte validation. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class SchemaValidationBreakdownBenchmark {

    @State(Scope.Thread)
    public static class ParsedState {
        Object[] nodes;
        JsonDocument[] corvusDocuments;

        @Setup(Level.Trial)
        public void setup(DatasetState state) {
            nodes = new Object[state.documents.length];
            corvusDocuments = new JsonDocument[state.documents.length];
            for (int i = 0; i < nodes.length; i++) {
                nodes[i] = SJF4J.fromJson(state.documents[i]);
                corvusDocuments[i] = JsonDocument.parse(state.documents[i]);
                if (!state.runtime.isValid(nodes[i], false)
                        || !state.compiled.isValid(nodes[i])
                        || !state.corvus.isValid(corvusDocuments[i])) {
                    throw new IllegalStateException("Invalid parsed fixture: " + state.dataset + " #" + i);
                }
            }
        }
    }

    @Benchmark
    public void sjf4j_parse(DatasetState state, Blackhole bh) {
        for (byte[] bytes : state.documents) bh.consume(SJF4J.fromJson(bytes));
    }

    @Benchmark
    public void corvus_parse(DatasetState state, Blackhole bh) {
        for (byte[] bytes : state.documents) bh.consume(JsonDocument.parse(bytes));
    }

    @Benchmark
    public boolean sjf4j_runtime_validate(DatasetState state, ParsedState parsed) {
        boolean valid = true;
        for (Object node : parsed.nodes) valid &= state.runtime.isValid(node, false);
        return valid;
    }

    @Benchmark
    public boolean sjf4j_compiled_validate(DatasetState state, ParsedState parsed) {
        boolean valid = true;
        for (Object node : parsed.nodes) valid &= state.compiled.isValid(node);
        return valid;
    }

    @Benchmark
    public boolean corvus_validate(DatasetState state, ParsedState parsed) {
        boolean valid = true;
        for (JsonDocument doc : parsed.corvusDocuments) valid &= state.corvus.isValid(doc);
        return valid;
    }

    @Benchmark
    public boolean sjf4j_parse_validate(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) valid &= state.compiled.isValid(SJF4J.fromJson(bytes));
        return valid;
    }

    @Benchmark
    public boolean corvus_parse_validate(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) valid &= state.corvus.isValid(JsonDocument.parse(bytes));
        return valid;
    }

    @Benchmark
    public boolean sjf4j_direct(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) valid &= state.streaming.isValid(bytes);
        return valid;
    }

    @Benchmark
    public boolean corvus_direct(DatasetState state) {
        boolean valid = true;
        for (byte[] bytes : state.documents) valid &= state.corvus.isValid(bytes);
        return valid;
    }
}
