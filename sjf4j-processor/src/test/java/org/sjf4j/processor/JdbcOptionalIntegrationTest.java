package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JdbcOptionalIntegrationTest {

    @Test
    void generatesTypedContentReadsWithoutPrimitiveBoxing() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.sql.*;
                import java.util.*;
                import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
                import org.sjf4j.mapping.JdbcRowMapper;
                @CompiledJdbcMapper public interface Mapper {
                    Row single(ResultSet rs);
                    List<Row> all(ResultSet rs);
                    JdbcRowMapper<Row> prepare(ResultSetMetaData metadata);
                    record Row(OptionalInt count, OptionalLong total, OptionalDouble ratio,
                               Optional<String> label, Optional<Integer> boxed,
                               Optional<OptionalInt> nested, Optional<java.time.LocalDate> day) {}
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(source.contains(".getInt(countIndex)"), source);
        assertTrue(source.contains(".getLong(totalIndex)"), source);
        assertTrue(source.contains(".getDouble(ratioIndex)"), source);
        assertTrue(source.contains("OptionalInt.empty() : OptionalInt.of("), source);
        assertTrue(source.contains("OptionalLong.empty() : OptionalLong.of("), source);
        assertTrue(source.contains("OptionalDouble.empty() : OptionalDouble.of("), source);
        assertTrue(source.contains("Optional.ofNullable("), source);
        assertTrue(source.contains("LocalDate.class"), source);
        assertFalse(source.contains("OptionalInt.class"), source);
        assertFalse(source.contains("OptionalLong.class"), source);
        assertFalse(source.contains("OptionalDouble.class"), source);
        assertFalse(source.contains("Optional.class"), source);
        assertFalse(source.contains("Integer.valueOf(countRaw"), source);
        assertFalse(source.contains("Long.valueOf(totalRaw"), source);
        assertFalse(source.contains("Double.valueOf(ratioRaw"), source);
    }

    @Test
    void rejectsOptionalRowTargets() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.sql.ResultSet;
                import java.util.Optional;
                import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
                @CompiledJdbcMapper public interface Mapper {
                    Optional<Row> single(ResultSet rs);
                    record Row(String label) {}
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Unsupported JDBC row target"), result.diagnostics());
    }

    @Test
    void rejectsUnsupportedStructuralContent() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.sql.ResultSet;
                import java.util.*;
                import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
                @CompiledJdbcMapper public interface Mapper {
                    Row single(ResultSet rs);
                    record Row(Optional<List<String>> labels) {}
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Nested structural JDBC column mapping is not supported"),
                result.diagnostics());
    }
}
