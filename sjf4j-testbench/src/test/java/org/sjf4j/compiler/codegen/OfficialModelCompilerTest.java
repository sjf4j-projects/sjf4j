package org.sjf4j.compiler.codegen;

import org.junit.jupiter.api.Test;
import org.sjf4j.schema.SchemaDialect;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OfficialModelCompilerTest {
    @Test
    void batchesIndependentResourcesAndDialectsAndMeasuresReplay() {
        String uri = "https://example.com/shared";
        String schema = "{\"$ref\":\"" + uri + "\"}";
        Map<String, OfficialModelCompiler.Outcome> results = OfficialModelCompiler.compile(List.of(
                new OfficialModelCompiler.Spec("string", schema,
                        "{\"" + uri + "\":{\"type\":\"string\"}}", SchemaDialect.DRAFT_07),
                new OfficialModelCompiler.Spec("number", schema,
                        "{\"" + uri + "\":{\"type\":\"number\"}}", SchemaDialect.DRAFT_2020_12)));
        OfficialModelCompiler.Outcome string = results.get("string");
        OfficialModelCompiler.Outcome number = results.get("number");
        assertNull(string.error(), string.error());
        assertNull(number.error(), number.error());
        assertEquals(new OfficialModelCompiler.Result(true, true, false),
                string.validate("abc", "\"abc\"", false));
        assertEquals(new OfficialModelCompiler.Result(false, false, true),
                string.validate(1, "1", false));
        assertEquals(new OfficialModelCompiler.Result(true, true, false),
                number.validate(1, "1", false));
        assertEquals(new OfficialModelCompiler.Result(false, false, true),
                number.validate("abc", "\"abc\"", false));
    }
}
