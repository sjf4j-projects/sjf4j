package org.sjf4j.testbench.binding.fabien;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;
import org.sjf4j.testbench.model.fabien.FabienDataGenerator;
import org.sjf4j.testbench.model.fabien.Users;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.io.SerializedString;
import tools.jackson.core.json.JsonFactory;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Jackson Core string writing with the same loop kept inline in source or extracted to a helper. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class Jackson3StringLoopBenchmark {
    private static final SerializedString ID = new SerializedString("id");
    private static final SerializedString NAME = new SerializedString("name");
    private static final SerializedString ITEMS = new SerializedString("items");

    @Param({"flat", "nested"})
    public String shape;

    @Param("original")
    public String content;

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final JsonFactory factory = new JsonFactory();
    private final List<List<Users.Friend>> groups = new ArrayList<>();
    private final List<String> strings = new ArrayList<>();

    @Setup
    public void setup() {
        if (!shape.equals("flat") && !shape.equals("nested")) {
            throw new IllegalArgumentException("Unknown shape: " + shape);
        }
        for (Users.User user : FabienDataGenerator.users(10_000, 12345).getUsers()) {
            List<Users.Friend> friends = user.getFriends();
            for (Users.Friend friend : friends) {
                friend.setName(transform(friend.getName()));
                strings.add(friend.getId());
                strings.add(friend.getName());
            }
            groups.add(friends);
        }
        byte[] expected = inlineLoop().toByteArray();
        if (!Arrays.equals(expected, extractedLoop().toByteArray())) {
            throw new IllegalStateException("Jackson string writers produced different bytes");
        }
        System.out.printf("Jackson Core %s; strings=%d; bytes=%d%n",
                factory.version(), strings.size(), expected.length);
    }

    private String transform(String name) {
        return switch (content) {
            case "original" -> name;
            case "longAscii" -> name.repeat(70);
            case "escaped" -> replacePrefix(name, "A\"b\\C\nd\tE4f5");
            case "nonAscii" -> replacePrefix(name, "甲乙丙丁戊己庚辛壬癸東京");
            case "nonAsciiTail" -> name.substring(0, Math.max(0, name.length() - 1)) + "雪";
            default -> throw new IllegalArgumentException("Unknown string content: " + content);
        };
    }

    private static String replacePrefix(String text, String prefix) {
        int length = Math.min(text.length(), prefix.length());
        return prefix.substring(0, length) + text.substring(length);
    }

    @Benchmark
    public ByteArrayOutputStream inlineLoop() {
        output.reset();
        try (JsonGenerator generator = factory.createGenerator(ObjectWriteContext.empty(), output)) {
            generator.writeStartArray();
            if (shape.equals("flat")) {
                for (int i = 0, size = strings.size(); i < size; i++) {
                    generator.writeString(strings.get(i));
                }
            } else {
                for (int i = 0, size = groups.size(); i < size; i++) {
                    writeGroup(generator, groups.get(i));
                }
            }
            generator.writeEndArray();
        }
        return output;
    }

    @Benchmark
    public ByteArrayOutputStream extractedLoop() {
        output.reset();
        try (JsonGenerator generator = factory.createGenerator(ObjectWriteContext.empty(), output)) {
            generator.writeStartArray();
            if (shape.equals("flat")) {
                writeFlat(generator, strings);
            } else {
                for (int i = 0, size = groups.size(); i < size; i++) {
                    writeGroup(generator, groups.get(i));
                }
            }
            generator.writeEndArray();
        }
        return output;
    }

    private static void writeFlat(JsonGenerator generator, List<String> values) {
        for (int i = 0, size = values.size(); i < size; i++) {
            generator.writeString(values.get(i));
        }
    }

    private static void writeGroup(JsonGenerator generator, List<Users.Friend> friends) {
        generator.writeStartObject();
        generator.writeName(ITEMS);
        generator.writeStartArray();
        for (int i = 0, size = friends.size(); i < size; i++) {
            Users.Friend friend = friends.get(i);
            generator.writeStartObject();
            generator.writeName(ID);
            generator.writeString(friend.getId());
            generator.writeName(NAME);
            generator.writeString(friend.getName());
            generator.writeEndObject();
        }
        generator.writeEndArray();
        generator.writeEndObject();
    }
}
