package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorRegexEngineProcessorTest {
    private static NavigatorTestCompiler.Result compile(String fields, String schema) throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.regex.*; "
                + "@CompiledValidator public interface Validator { " + fields
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean validate(Object value); }";
        return NavigatorTestCompiler.compile(Map.of("fixture/Validator.java", source),
                CodegenProcessor.class);
    }

    @Test
    void customSyntaxIsDeferredToInterfaceEngine() throws Exception {
        String schema = "{\"patternProperties\":{\"*custom\":{\"pattern\":\"*custom\"}}}";
        NavigatorTestCompiler.Result result = compile(
                "RegexEngine CUSTOM = (expression, flags) -> RegexEngine.JDK_ENGINE.create(\"a\", flags);",
                schema);
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(output.contains("compileRegex("), output);
        assertTrue(output.contains("Validator.CUSTOM"), output);
        assertTrue(output.contains(".find("), output);
        assertFalse(output.contains(".matcher("), output);
        assertFalse(output.contains("SchemaPlan"), output);
    }

    @Test
    void defaultEngineStillRejectsInvalidSyntaxDuringProcessing() throws Exception {
        NavigatorTestCompiler.Result result = compile("", "{\"pattern\":\"[\"}");
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("invalid regex"), result.diagnostics());
    }

    @Test
    void defaultGuardRejectsBothKeywordsDuringProcessing() throws Exception {
        for (String schema : new String[]{
                "{\"pattern\":\"(a+)+\"}",
                "{\"patternProperties\":{\"(a+)+\":true}}"
        }) {
            NavigatorTestCompiler.Result result = compile("", schema);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("nested unbounded quantifiers"), result.diagnostics());
            result = compile("RegexEngine ENGINE = org.sjf4j.schema.Ecma262RegexEngine.JDK_ENGINE;", schema);
            assertTrue(result.success, result.diagnostics());
        }
    }

    @Test
    void multipleEngineFieldsAreRejected() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "RegexEngine A = RegexEngine.JDK_ENGINE; RegexEngine B = RegexEngine.JDK_ENGINE;",
                "{\"pattern\":\"a\"}");
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("multiple RegexEngine fields"), result.diagnostics());
    }
    @Test
    void inheritedEngineIsUsedForSchemaCompilation() throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.regex.RegexEngine; "
                + "interface Base { RegexEngine ENGINE = RegexEngine.JDK_ENGINE; } "
                + "@CompiledValidator public interface Validator extends Base { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral("{\"pattern\":\"(a+)+\"}") + ") "
                + "boolean validate(String value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Validator.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Validator_Impl.java").contains("Validator.ENGINE"));
    }
}
