package contract;

import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.*;
import org.sjf4j.annotation.mapping.*;
import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.annotation.path.*;
import org.sjf4j.annotation.schema.*;
import org.sjf4j.path.JsonPath;
import org.sjf4j.schema.ValidationException;
import org.sjf4j.schema.ValidationResult;

import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetMetaDataImpl;
import javax.sql.rowset.RowSetProvider;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Compiled by packaged APT; executed in a JVM with only core and schema JARs. */
public final class Fixture {
    public static final class Row {
        public int id;
        public String name;
    }

    public static final class Copy {
        public int id;
        public String name;
    }

    public static final class DynamicColumn {
        public Object name;
    }

    @OneOf(discriminatorKey = "kind", cases = @OneOfCase(type = Named.class, when = "named"))
    public interface Choice {}

    public static final class Named implements Choice {
        public String kind;
        public String name;
    }

    @CompiledBinder(backend = Backend.SIMPLE, implementation = Implementation.PORTABLE)
    public interface Binding {
        @Read Row read(String json);
        @Write String write(Row row);
    }

    @CompiledBinder(backend = Backend.SIMPLE, implementation = Implementation.PORTABLE)
    public interface DynamicBinding {
        @Write String write(Object value);
    }

    @CompiledMapper
    public interface Mapping {
        Copy copy(Row row);
    }

    @CompiledMapper
    public interface DynamicMapping {
        @MappingOptions(dynamics = DynamicPolicy.LENIENT)
        Row map(Map<String, Object> source);
    }

    @CompiledMapper
    public interface ChoiceMapping {
        Choice map(Map<String, Object> source);
    }

    @CompiledJdbcMapper
    public interface Jdbc {
        Row row(ResultSet rs);
    }

    @CompiledJdbcMapper
    public interface DynamicJdbc {
        DynamicColumn row(ResultSet rs);
    }

    @CompiledNavigator(fallback = false)
    public interface DirectPaths {
        @FindByPath("$[?(@.id > 0)].name")
        List<String> select(List<Row> rows);
    }

    @CompiledNavigator(fallback = false)
    public interface Descendants {
        @FindByPath("$..name")
        List<String> names(Object root);
    }

    @CompiledNavigator(fallback = true)
    public interface PredicateFallback {
        @FindByPath("$[?(count(@.items[*]) > 0)].name")
        List<String> names(List<Map<String, Object>> root);
    }

    @CompiledValidator(fallback = false)
    public interface DirectCheck {
        @ValidJsonSchema(ref = "classpath:/contract/root.json")
        boolean valid(Row value);

        @ValidJsonSchema(ref = "classpath:/contract/root.json")
        void requireValid(Row value);
    }

    @CompiledValidator(fallback = false)
    public interface DynamicCheck {
        @ValidJsonSchema(ref = "classpath:/contract/root.json")
        boolean valid(Object value);
    }

    @CompiledValidator(fallback = true)
    public interface FallbackCheck {
        @ValidJsonSchema(ref = "classpath:/contract/root.json")
        ValidationResult validate(Row value);
    }

    public static void main(String[] args) throws Exception {
        absent("org.sjf4j.processor.CodegenProcessor");
        absent("org.sjf4j.compiler.JavaSourceCompiler");
        absent("com.fasterxml.jackson.databind.ObjectMapper");

        Binding binding = CompiledInstances.create(Binding.class);
        Row row = binding.read("{\"id\":7,\"name\":\"Ada\"}");
        check(row.id == 7 && "Ada".equals(row.name), "typed read");
        check(binding.read(binding.write(row)).id == 7, "typed write");
        check("Ada".equals(binding.read(CompiledInstances.create(DynamicBinding.class).write(row)).name),
                "delegated write");

        Copy copy = CompiledInstances.create(Mapping.class).copy(row);
        check(copy.id == 7 && "Ada".equals(copy.name), "typed mapping");
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("id", 7);
        raw.put("name", "Ada");
        check("Ada".equals(CompiledInstances.create(DynamicMapping.class).map(raw).name), "dynamic mapping");
        raw.put("kind", "named");
        check("Ada".equals(((Named) CompiledInstances.create(ChoiceMapping.class).map(raw)).name), "OneOf mapping");

        try (CachedRowSet rs = rowSet()) {
            check(CompiledInstances.create(Jdbc.class).row(rs).id == 7, "typed JDBC row");
            rs.beforeFirst();
            check("Ada".equals(CompiledInstances.create(DynamicJdbc.class).row(rs).name), "dynamic JDBC column");
        }

        Row excluded = new Row();
        excluded.name = "Excluded";
        List<Row> rows = Arrays.asList(row, excluded);
        check(Collections.singletonList("Ada").equals(CompiledInstances.create(DirectPaths.class).select(rows)),
                "compiled filter");
        Map<String, Object> tree = Collections.<String, Object>singletonMap("child", raw);
        check(Collections.singletonList("Ada").equals(CompiledInstances.create(Descendants.class).names(tree)),
                "compiled descendants");
        raw.put("items", Collections.singletonList(1));
        List<Map<String, Object>> candidates = Collections.singletonList(raw);
        List<String> selected = CompiledInstances.create(PredicateFallback.class).names(candidates);
        check(Collections.singletonList("Ada").equals(selected), "predicate-only delegation");
        check(JsonPath.parse("$[?(count(@.items[*]) > 0)].name").find(candidates, String.class).equals(selected),
                "predicate runtime parity");

        DirectCheck direct = CompiledInstances.create(DirectCheck.class);
        DynamicCheck dynamic = CompiledInstances.create(DynamicCheck.class);
        FallbackCheck fallback = CompiledInstances.create(FallbackCheck.class);
        check(direct.valid(row) && dynamic.valid(raw) && fallback.validate(row).isValid(), "schema accepts");
        direct.requireValid(row);
        row.name = "x";
        raw.put("name", "x");
        check(!direct.valid(row) && !dynamic.valid(raw) && !fallback.validate(row).isValid(), "schema rejects");
        try {
            direct.requireValid(row);
            throw new AssertionError("requireValid must reject");
        } catch (ValidationException expected) {
            // Direct generated diagnostic, without loading a fallback plan.
        }
        System.out.println("Isolated runtime: all five Compiled APIs passed");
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

    private static void absent(String name) throws Exception {
        try {
            Class.forName(name);
            throw new AssertionError("Unexpected runtime dependency: " + name);
        } catch (ClassNotFoundException expected) {
            // The runtime JVM must not see compilation-only dependencies.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
