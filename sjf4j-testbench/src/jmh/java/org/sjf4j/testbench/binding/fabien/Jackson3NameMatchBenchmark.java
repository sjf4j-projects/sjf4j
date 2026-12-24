package org.sjf4j.testbench.binding.fabien;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import tools.jackson.core.JsonFactory;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.sym.BinaryNameMatcher;
import tools.jackson.core.sym.PropertyNameMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Isolates Jackson 3 property-name matching and value-token advancement.
 * Both methods parse and consume the same payload; only the cursor API differs.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class Jackson3NameMatchBenchmark {

    private static final JsonFactory FACTORY = JsonFactory.builder().build();
    private static final PropertyNameMatcher MATCHER =
            BinaryNameMatcher.construct(Arrays.asList("id", "name", "active", "score"), false);
    private static final int OBJECT_COUNT = 128;

    private byte[] input;

    @Setup(Level.Trial)
    public void setup() {
        StringBuilder json = new StringBuilder(32_768).append('[');
        for (int i = 0; i < OBJECT_COUNT; i++) {
            if (i != 0) json.append(',');
            json.append("{\"id\":").append(i)
                    .append(",\"name\":\"user-").append(i)
                    .append("\",\"active\":true,\"score\":")
                    .append(i * 17)
                    .append(",\"ignored\":{\"nested\":[1,2,3]}}");
        }
        input = json.append(']').toString().getBytes(StandardCharsets.UTF_8);
        // Validate both paths before measurement.
        long twoStep = parse(false);
        long fused = parse(true);
        if (twoStep != fused) {
            throw new IllegalStateException("Name-match paths produced different results: "
                    + twoStep + " != " + fused);
        }
    }

    @Benchmark
    public long twoStep() throws IOException {
        return parse(false);
    }

    @Benchmark
    public long fused() throws IOException {
        return parse(true);
    }

    private long parse(boolean fused) throws IOException {
        long checksum = 0;
        try (JsonParser parser = FACTORY.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_ARRAY) {
                throw new IOException("Expected root array");
            }
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                if (parser.currentToken() != JsonToken.START_OBJECT) {
                    throw new IOException("Expected object");
                }
                while (true) {
                    int index = fused
                            ? parser.nextNameMatchAndToken(MATCHER)
                            : parser.nextNameMatch(MATCHER);
                    if (index == PropertyNameMatcher.MATCH_END_OBJECT) {
                        break;
                    }
                    if (index == PropertyNameMatcher.MATCH_UNKNOWN_NAME) {
                        parser.nextToken();
                        parser.skipChildren();
                        continue;
                    }
                    if (index < 0) {
                        throw new IOException("Unexpected property matcher result " + index);
                    }
                    if (!fused) {
                        parser.nextToken();
                    }
                    switch (index) {
                        case 0:
                            checksum += parser.getIntValue();
                            break;
                        case 1:
                            checksum += parser.getString().length();
                            break;
                        case 2:
                            checksum += parser.getBooleanValue() ? 1 : 0;
                            break;
                        case 3:
                            checksum += parser.getIntValue();
                            break;
                        default:
                            throw new IOException("Unexpected property index " + index);
                    }
                }
            }
        }
        return checksum;
    }
}
