package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WireValueBoundaryProcessorTest {

    @Test
    void compiledNavigatorRejectsWireValueRootAndSelectedProperty() throws Exception {
        NavigatorTestCompiler.Result root = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$") WireValue root(WireValue value);
                }
                """), CodegenProcessor.class);
        assertFalse(root.success, root.diagnostics());
        assertTrue(root.diagnostics().contains("WireValue"), root.diagnostics());

        NavigatorTestCompiler.Result property = NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", """
                package fixture;
                public class Model {
                    public org.sjf4j.binding.WireValue wire;
                }
                """,
                "fixture/Paths.java", """
                package fixture;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$.wire") WireValue wire(Model value);
                }
                """), CodegenProcessor.class);
        assertFalse(property.success, property.diagnostics());
        assertTrue(property.diagnostics().contains("WireValue"), property.diagnostics());
    }

    @Test
    void serializedInputNavigatorRejectsWireValueResults() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.List;
                import org.sjf4j.annotation.Input;
                import org.sjf4j.annotation.path.*;
                import org.sjf4j.binding.WireValue;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$.wire") WireValue get(@Input String input);
                    @FindByPath("$.*") List<WireValue> find(@Input String input);
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("WireValue"), result.diagnostics());
    }

    @Test
    void compiledFindRejectsWireValueRootAndElementTypes() throws Exception {
        NavigatorTestCompiler.Result root = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.List;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @FindByPath("$") List<Object> find(WireValue value);
                }
                """), CodegenProcessor.class);
        assertFalse(root.success, root.diagnostics());
        assertTrue(root.diagnostics().contains("WireValue"), root.diagnostics());

        NavigatorTestCompiler.Result element = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.List;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @FindByPath("$.*") List<WireValue> find(List<WireValue> value);
                }
                """), CodegenProcessor.class);
        assertFalse(element.success, element.diagnostics());
        assertTrue(element.diagnostics().contains("WireValue"), element.diagnostics());
    }

    @Test
    void compiledNavigatorRejectsDynamicallyTypedWireValueAtRuntime() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.List;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$") Object root(Object value);
                    @GetByPath("$.wire") Object child(Object value);
                    @FindByPath("$") List<Object> find(Object value);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Paths_Impl");
            Object paths = implementation.getConstructor().newInstance();
            Object wire = new org.sjf4j.binding.WireValue("{}");
            java.lang.reflect.Method root = implementation.getMethod("root", Object.class);
            java.lang.reflect.Method child = implementation.getMethod("child", Object.class);
            java.lang.reflect.Method find = implementation.getMethod("find", Object.class);
            assertNodeException(root, paths, wire);
            assertNodeException(child, paths, java.util.Collections.singletonMap("wire", wire));
            assertNodeException(find, paths, wire);
        }
    }

    @Test
    void compiledValidatorRejectsDynamicallyTypedWireValueAtRuntime() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Check.java", """
                package fixture;
                import org.sjf4j.annotation.schema.*;
                @CompiledValidator(fallback=false) public interface Check {
                    @ValidJsonSchema("true") boolean valid(Object value);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Check_Impl");
            Object check = implementation.getConstructor().newInstance();
            java.lang.reflect.Method valid = implementation.getMethod("valid", Object.class);
            assertNodeException(valid, check, new org.sjf4j.binding.WireValue("{}"));
        }
    }

    private static void assertNodeException(java.lang.reflect.Method method, Object target, Object value)
            throws Exception {
        java.lang.reflect.InvocationTargetException failure = assertThrows(
                java.lang.reflect.InvocationTargetException.class, () -> method.invoke(target, value));
        assertInstanceOf(org.sjf4j.exception.NodeException.class, failure.getCause());
    }

    @Test
    void compiledApisRejectWireValueThroughOptionalTypes() throws Exception {
        NavigatorTestCompiler.Result navigator = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$") Object root(Optional<WireValue> value);
                    @FindByPath("$") java.util.List<Object> find(Optional<WireValue> value);
                }
                """), CodegenProcessor.class);
        assertFalse(navigator.success, navigator.diagnostics());
        assertTrue(navigator.diagnostics().contains("WireValue"), navigator.diagnostics());

        NavigatorTestCompiler.Result validator = NavigatorTestCompiler.compile(Map.of(
                "fixture/Check.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.schema.*;
                @CompiledValidator(fallback=true) public interface Check {
                    @ValidJsonSchema("true") boolean valid(Optional<WireValue> value);
                }
                """), CodegenProcessor.class);
        assertFalse(validator.success, validator.diagnostics());
        assertTrue(validator.diagnostics().contains("WireValue"), validator.diagnostics());
    }

    @Test
    void compiledValidatorRejectsWireValueParameter() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Check.java", """
                package fixture;
                import org.sjf4j.binding.WireValue;
                import org.sjf4j.annotation.schema.*;
                @CompiledValidator(fallback=true) public interface Check {
                    @ValidJsonSchema("{\\"type\\":\\"object\\"}")
                    boolean valid(WireValue value);
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("WireValue"), result.diagnostics());
    }
}
