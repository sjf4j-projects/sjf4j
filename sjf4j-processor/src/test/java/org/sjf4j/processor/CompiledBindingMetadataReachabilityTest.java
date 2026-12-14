package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledBindingMetadataReachabilityTest {
    @Test
    void fastjson2RetainsOnlyReferencedPackedGuardAndEnumEncoding() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                    package fixture;
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                    @CompiledBinder(backend=Backend.FASTJSON2) public interface Binder {
                        @Read String read(String json);
                        @Write byte[] writeBytes(First value);
                        @Write String writeString(Second value);
                        enum First { A }
                        enum Second { B }
                    }
                    """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        assertFalse(source.contains("FASTJSON2_LITTLE_ENDIAN"), source);
        assertTrue(source.contains("FIRST_ENUM_UTF8"), source);
        assertFalse(source.contains("FIRST_ENUM_UTF16"), source);
        assertTrue(source.contains("SECOND_ENUM_UTF16"), source);
        assertFalse(source.contains("SECOND_ENUM_UTF8"), source);
    }
}
