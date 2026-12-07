package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JdbcOptionalTargetPathTest {
    @Test
    void emitsStrictTargetPathThroughOptional() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.sql.ResultSet;
                import java.util.Optional;
                import org.sjf4j.annotation.mapping.Mapping;
                import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
                @CompiledJdbcMapper public interface Mapper {
                    @Mapping(target="$.child.name", source="name")
                    Row map(ResultSet rs);
                    class Row { public final Optional<Child> child = Optional.of(new Child()); }
                    class Child { public String name; }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains(".orElse(null)"), generated);
        assertTrue(generated.contains(".name = "), generated);
        assertFalse(generated.contains("Optional.class"), generated);
    }
}
