package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.processor.SemanticsModels.Envelope;
import org.sjf4j.processor.SemanticsModels.KeyChoice;
import org.sjf4j.processor.SemanticsModels.Named;
import org.sjf4j.processor.SemanticsModels.Row;
import org.sjf4j.processor.SemanticsModels.RowCopy;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.path.JsonPath;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.ValidationResult;

import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetMetaDataImpl;
import javax.sql.rowset.RowSetProvider;
import java.net.URLClassLoader;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Shared cross-API fixtures: assert outcomes and generated execution boundaries together. */
class CompiledSemanticsTest {

    private static final String IMPORT_MODELS = "package fixture; import org.sjf4j.processor.SemanticsModels.*; ";
    private static final String ROW_SCHEMA = "{\"type\":\"object\",\"required\":[\"id\",\"name\"],"
            + "\"properties\":{\"id\":{\"type\":\"integer\",\"minimum\":1},"
            + "\"name\":{\"type\":\"string\",\"minLength\":2}}}";
    private static final String ROW_JSON = "{\"id\":7,\"name\":\"Ada\"}";
    private static final String ENVELOPE_JSON = "{\"row\":" + ROW_JSON
            + ",\"rows\":[" + ROW_JSON + "],\"extra\":{\"name\":\"dynamic\"},"
            + "\"shape\":" + ROW_JSON
            + ",\"selected\":{\"kind\":\"named\",\"name\":\"fallback\"},\"after\":9}";

    @Test
    void N02_N10_N13_B01_B07_X15_sharedModelAcrossCompiledApis() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Binding.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding { "
                + "@Read Row readRow(String json); @Read Envelope read(String json); "
                + "@Write String write(Row value); @Write String writeDynamic(Object value); }");
        sources.put("fixture/Mapping.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.mapping.*; import java.util.Map; "
                + "@CompiledMapper public interface Mapping { RowCopy copy(Row row); "
                + "Row fromMap(Map<String,Object> row); KeyChoice choice(Map<String,Object> source); }");
        sources.put("fixture/Jdbc.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.mapping.jdbc.*; import java.sql.ResultSet; "
                + "@CompiledJdbcMapper public interface Jdbc { Row row(ResultSet rs); }");
        sources.put("fixture/Paths.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.path.*; import java.util.List; "
                + "@CompiledNavigator public interface Paths { "
                + "@GetByPath(\"$.row.name\") String name(Envelope root); "
                + "@GetByPath(\"$.extra.name\") Object dynamic(Envelope root); "
                + "@FindByPath(\"$.rows[*].name\") List<String> names(Envelope root); "
                + "@PutByPath(\"$.row.name\") String rename(Envelope root, String value); }");
        sources.put("fixture/Check.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(ROW_SCHEMA) + ") boolean row(Row value); "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(ROW_SCHEMA) + ") boolean dynamic(Object value); }");
        sources.put("fixture/Report.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.schema.*; import org.sjf4j.schema.ValidationResult; "
                + "@CompiledValidator(fallback=true) public interface Report { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(ROW_SCHEMA) + ") ValidationResult row(Row value); }");

        NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());

        String binding = compiled.generatedSource("fixture/Binding_Impl.java");
        // The envelope/row remain generated. Only the path-discriminated value delegates.
        assertTrue(binding.contains(".row ="), binding);
        assertTrue(binding.contains(".after ="), binding);
        assertTrue(binding.contains("switch (jsonType)"), binding);
        assertTrue(binding.contains("OneOfIO.readOneOf("), binding);
        assertTrue(binding.contains(".readRaw("), binding);
        assertFalse(binding.contains("StreamingIO.readNode("), binding);

        String mapping = compiled.generatedSource("fixture/Mapping_Impl.java");
        assertTrue(mapping.contains(".id"), mapping);
        assertTrue(mapping.contains(".name"), mapping);
        assertTrue(mapping.contains("NodeMapper.to("), mapping); // X06: OneOf conversion
        assertFalse(mapping.contains("StreamingIO"), mapping);

        String jdbc = compiled.generatedSource("fixture/Jdbc_Impl.java");
        assertTrue(jdbc.contains(".getInt("), jdbc);
        assertTrue(jdbc.contains(".getString("), jdbc);
        assertFalse(jdbc.contains("NodeMapper.to("), jdbc);

        String paths = compiled.generatedSource("fixture/Paths_Impl.java");
        assertTrue(paths.contains(".row"), paths);
        assertTrue(paths.contains("NodeWalker.tryGetInObject("), paths);
        assertFalse(paths.contains(".find("), paths);

        String check = compiled.generatedSource("fixture/Check_Impl.java");
        assertTrue(check.contains(".name"), check);
        assertTrue(check.contains("Nodes."), check);
        assertFalse(check.contains("private static final class SchemaPlan"), check);
        String report = compiled.generatedSource("fixture/Report_Impl.java");
        assertTrue(report.contains(".ROOT_") && report.contains(".validate("), report);

        Jackson2Binder runtime = new Jackson2Binder();
        Envelope expected = (Envelope) runtime.readNode(ENVELOPE_JSON, Envelope.class);
        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Object binder = instance(loader, "Binding");
            Row row = (Row) call(binder, "readRow", String.class, ROW_JSON);
            assertRow(row, 7, "Ada");
            Envelope envelope = (Envelope) call(binder, "read", String.class, ENVELOPE_JSON);
            assertRow(envelope.row, expected.row.id, expected.row.name);
            assertRow(envelope.rows.get(0), 7, "Ada");
            assertRow(assertInstanceOf(Row.class, envelope.shape), 7, "Ada");
            assertEquals(expected.extra, envelope.extra);
            assertEquals(((Named) expected.selected).name, assertInstanceOf(Named.class, envelope.selected).name);
            assertEquals(9, envelope.after);
            Object expectedRaw = runtime.readNode(ROW_JSON, Object.class);
            assertEquals(expectedRaw, runtime.readNode((String) call(binder, "write", Row.class, row), Object.class));
            assertEquals(expectedRaw, runtime.readNode((String) call(binder, "writeDynamic", Object.class, row), Object.class));

            Object mapper = instance(loader, "Mapping");
            RowCopy copy = (RowCopy) call(mapper, "copy", Row.class, row);
            assertEquals(row.id, copy.id);
            assertEquals(row.name, copy.name);
            assertRow((Row) call(mapper, "fromMap", Map.class, expectedRaw), 7, "Ada");
            Named choice = assertInstanceOf(Named.class, call(mapper, "choice", Map.class,
                    Map.of("kind", "named", "name", "mapped")));
            assertEquals("mapped", choice.name);

            Object rows = instance(loader, "Jdbc");
            try (CachedRowSet rs = rowSet()) {
                assertRow((Row) call(rows, "row", ResultSet.class, rs), 7, "Ada");
            }

            Object navigator = instance(loader, "Paths");
            assertEquals(JsonPath.parse("$.row.name").getNode(expected),
                    call(navigator, "name", Envelope.class, envelope));
            assertEquals(JsonPath.parse("$.extra.name").getNode(expected),
                    call(navigator, "dynamic", Envelope.class, envelope));
            assertEquals(JsonPath.parse("$.rows[*].name").find(expected, String.class),
                    call(navigator, "names", Envelope.class, envelope));

            Object validator = instance(loader, "Check");
            Object fallback = instance(loader, "Report");
            for (String name : List.of("Ada", "x")) {
                row.name = name;
                boolean valid = JsonSchema.fromJson(ROW_SCHEMA).formulate().isValid(row);
                assertEquals(valid, call(validator, "row", Row.class, row));
                assertEquals(valid, call(validator, "dynamic", Object.class, row));
                assertEquals(valid, ((ValidationResult) call(fallback, "row", Row.class, row)).isValid());
            }
            assertEquals("Ada", navigator.getClass().getMethod("rename", Envelope.class, String.class)
                    .invoke(navigator, envelope, "Grace"));
            assertEquals("Grace", envelope.row.name);
        }
    }

    @Test
    void N10_X15_invalidStaticOperationsDoNotBecomeFallback() throws Exception {
        Map<String, String> invalid = Map.of(
                "fixture/Paths.java", IMPORT_MODELS
                        + "import org.sjf4j.annotation.path.*; "
                        + "@CompiledNavigator(fallback=true) public interface Paths { "
                        + "@GetByPath(\"$.missing\") Object missing(Row row); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(invalid, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("missing"), result.diagnostics());

        result = NavigatorTestCompiler.compile(Map.of("fixture/Jdbc.java", IMPORT_MODELS
                + "import org.sjf4j.annotation.mapping.jdbc.*; import java.sql.ResultSet; import java.util.Map; "
                + "@CompiledJdbcMapper public interface Jdbc { Map<String,Integer> row(ResultSet rs); }"),
                CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Map<String, Object>"), result.diagnostics());
    }

    private static CachedRowSet rowSet() throws Exception {
        RowSetMetaDataImpl metadata = new RowSetMetaDataImpl();
        metadata.setColumnCount(2);
        metadata.setColumnName(1, "id");
        metadata.setColumnLabel(1, "id");
        metadata.setColumnType(1, Types.INTEGER);
        metadata.setColumnName(2, "name");
        metadata.setColumnLabel(2, "name");
        metadata.setColumnType(2, Types.VARCHAR);
        CachedRowSet rows = RowSetProvider.newFactory().createCachedRowSet();
        rows.setMetaData(metadata);
        rows.moveToInsertRow();
        rows.updateInt(1, 7);
        rows.updateString(2, "Ada");
        rows.insertRow();
        rows.moveToCurrentRow();
        rows.beforeFirst();
        return rows;
    }

    private static Object instance(ClassLoader loader, String name) throws Exception {
        return loader.loadClass("fixture." + name + "_Impl").getConstructor().newInstance();
    }

    private static Object call(Object owner, String method, Class<?> type, Object value) throws Exception {
        return owner.getClass().getMethod(method, type).invoke(owner, value);
    }

    private static void assertRow(Row row, int id, String name) {
        assertNotNull(row);
        assertEquals(id, row.id);
        assertEquals(name, row.name);
    }
}
