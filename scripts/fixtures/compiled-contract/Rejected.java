package contract;

import org.sjf4j.annotation.binding.*;
import org.sjf4j.annotation.mapping.CompiledMapper;
import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper;
import org.sjf4j.annotation.path.*;
import org.sjf4j.annotation.schema.*;
import org.sjf4j.schema.ValidationResult;
import java.sql.ResultSet;
import java.util.Map;
import java.util.List;

public final class Rejected {
    public static final class Jajo extends org.sjf4j.JsonArray {}

    @CompiledBinder(backend = Backend.SIMPLE)
    public interface Binding {
        @Read Jajo read(String json);
    }

    @CompiledMapper
    public interface Mapping<T> {
        T map(T value);
    }

    @CompiledJdbcMapper
    public interface Jdbc {
        Map<String, Integer> row(ResultSet rs);
    }

    @CompiledNavigator(fallback = true)
    public interface Paths {
        @FindByPath("$.missing")
        List<Object> find(Fixture.Row row);
    }

    @CompiledValidator(fallback = false)
    public interface Check {
        @ValidJsonSchema("true")
        ValidationResult validate(Object value);
    }
}
