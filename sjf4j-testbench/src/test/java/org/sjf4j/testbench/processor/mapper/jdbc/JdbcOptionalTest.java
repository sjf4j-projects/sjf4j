package org.sjf4j.testbench.processor.mapper.jdbc;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
import org.sjf4j.annotation.mapping.Mapping;
import org.sjf4j.annotation.mapping.jdbc.ColumnProjectionPolicy;
import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
import org.sjf4j.annotation.mapping.jdbc.JdbcMappingOptions;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.mapping.JdbcRowMapper;
import org.sjf4j.value.ValueCodec;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class JdbcOptionalTest {

    public enum Status { ACTIVE }

    public record Tag(String text) {}

    public interface Codecs {
        @NodeValue(format = "plain", defaultCodec = true)
        ValueCodec<Tag, String> TAG = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, Tag::text, raw -> new Tag(Objects.requireNonNull(raw)));

        @NodeValue(format = "named")
        ValueCodec<Tag, String> NAMED = new ValueCodec.SimpleValueCodec<>(
                Tag.class, String.class, Tag::text, raw -> new Tag("named:" + Objects.requireNonNull(raw)));
    }

    public record Row(OptionalInt count, OptionalLong total, OptionalDouble ratio,
                      Optional<String> label, Optional<Integer> boxed,
                      Optional<OptionalInt> nested, Optional<LocalDate> day,
                      Optional<Status> status, Optional<Tag> tag) {}

    public static class Projected {
        public Optional<String> label = Optional.of("initial");
        public OptionalInt count = OptionalInt.of(9);
        @NodeProperty(valueFormat = "named")
        public Optional<Tag> tag = Optional.of(new Tag("initial"));
    }

    public record Computed(OptionalInt count) {}

    @CompiledJdbcMapper
    interface Mapper extends Codecs {
        Row single(ResultSet rs);
        List<Row> all(ResultSet rs);
        JdbcRowMapper<Row> prepare(ResultSetMetaData metadata);

        @JdbcMappingOptions(columnProjection = ColumnProjectionPolicy.PRESENT_ONLY)
        Projected projected(ResultSet rs);

        @Mapping(target = "count", sources = "count", compute = "this::increment")
        Computed computed(ResultSet rs);

        default OptionalInt increment(OptionalInt value) {
            return value.isPresent() ? OptionalInt.of(value.getAsInt() + 1) : OptionalInt.empty();
        }
    }

    private final Mapper mapper = CompiledInstances.create(Mapper.class);
    private static final String PRESENT = """
            select 0 as "count", cast(0 as bigint) as "total", cast(0 as double) as "ratio",
                   '' as "label", 0 as "boxed", 0 as "nested", date '2026-12-07' as "day",
                   'ACTIVE' as "status", 'tag' as "tag"
            """;
    private static final String ABSENT = """
            select cast(null as int) as "count", cast(null as bigint) as "total",
                   cast(null as double) as "ratio", cast(null as varchar) as "label",
                   cast(null as int) as "boxed", cast(null as int) as "nested",
                   cast(null as date) as "day", cast(null as varchar) as "status",
                   cast(null as varchar) as "tag"
            """;

    @Test
    void mapsPresentAndNullColumnsAcrossCursorModes() throws Exception {
        Row present = new Row(OptionalInt.of(0), OptionalLong.of(0), OptionalDouble.of(0),
                Optional.of(""), Optional.of(0), Optional.of(OptionalInt.of(0)),
                Optional.of(LocalDate.of(2026, 12, 7)), Optional.of(Status.ACTIVE), Optional.of(new Tag("tag")));
        Row absent = new Row(OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:jdbc-optional");
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery(PRESENT)) {
                Row row = mapper.single(rs);
                assertEquals(present, row);
                assertEquals(Sjf4j.global().convert(0, OptionalInt.class), row.count());
                assertEquals(Sjf4j.global().convert(0, new TypeReference<Optional<OptionalInt>>() {}),
                        row.nested());
            }
            try (ResultSet rs = statement.executeQuery(ABSENT)) {
                Row row = mapper.single(rs);
                assertEquals(absent, row);
                assertEquals(Sjf4j.global().convert(null, OptionalInt.class), row.count());
                assertEquals(Sjf4j.global().convert(null, new TypeReference<Optional<OptionalInt>>() {}),
                        row.nested());
            }
            try (ResultSet rs = statement.executeQuery(PRESENT + " union all " + ABSENT + " order by \"day\" nulls last")) {
                assertEquals(List.of(present, absent), mapper.all(rs));
            }
            try (ResultSet rs = statement.executeQuery(PRESENT + " union all " + ABSENT + " order by \"day\" nulls last")) {
                JdbcRowMapper<Row> prepared = mapper.prepare(rs.getMetaData());
                assertTrue(rs.next());
                assertEquals(present, prepared.map(rs));
                assertTrue(rs.next());
                assertEquals(absent, prepared.map(rs));
                assertFalse(rs.next());
            }
        }
    }

    @Test
    void distinguishesMissingProjectedColumnFromSqlNullAndSupportsComputeInput() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:jdbc-optional-projection");
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("select cast(null as varchar) as \"label\"")) {
                Projected row = mapper.projected(rs);
                assertEquals(Optional.empty(), row.label);
                assertEquals(OptionalInt.of(9), row.count);
                assertEquals(Optional.of(new Tag("initial")), row.tag);
            }
            try (ResultSet rs = statement.executeQuery("select 'x' as \"tag\"")) {
                assertEquals(Optional.of(new Tag("named:x")), mapper.projected(rs).tag);
            }
            try (ResultSet rs = statement.executeQuery("select cast(null as varchar) as \"tag\"")) {
                assertEquals(Optional.empty(), mapper.projected(rs).tag);
            }
            try (ResultSet rs = statement.executeQuery("select 0 as \"count\"")) {
                assertEquals(new Computed(OptionalInt.of(1)), mapper.computed(rs));
            }
            try (ResultSet rs = statement.executeQuery("select cast(null as int) as \"count\"")) {
                assertEquals(new Computed(OptionalInt.empty()), mapper.computed(rs));
            }
        }
    }
}
