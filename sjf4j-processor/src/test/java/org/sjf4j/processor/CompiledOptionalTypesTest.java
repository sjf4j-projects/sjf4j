package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOptionalTypesTest {

    @Test
    void resolvesNativeWrappersAndDirectionalContentTypes() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Types.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.binding.WireValue;
                public interface Types<T extends Number> {
                    class Values<T extends Number> {
                        public Optional<String> text;
                        public OptionalInt number;
                        public OptionalLong wide;
                        public OptionalDouble decimal;
                        public Optional<Optional<List<Long>>> nested;
                        public Optional<OptionalInt> nestedPrimitive;
                        public Optional<? extends Number> upper;
                        public Optional<? super Integer> lower;
                        public Optional<?> unknown;
                        public Optional<T> variable;
                        @SuppressWarnings("rawtypes") public Optional raw;
                        public List<String> list;
                        public WireValue wireValue;
                    }
                }
                """), Probe.class);
        assertTrue(result.success, result.diagnostics());
    }

    @SupportedAnnotationTypes("*")
    public static final class Probe extends AbstractProcessor {
        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            if (round.processingOver()) return false;
            TypeElement owner = processingEnv.getElementUtils().getTypeElement("fixture.Types");
            TypeElement values = processingEnv.getElementUtils().getTypeElement("fixture.Types.Values");
            assertNotNull(owner);
            assertNotNull(values);
            TypeSystem types = new ProcessorContext(processingEnv).forInterface(owner).types;
            check(types, field(values, "text"), CompiledNodeKind.OPTIONAL,
                    "java.lang.String", "java.lang.String", "java.lang.String");
            check(types, field(values, "number"), CompiledNodeKind.OPTIONAL_INT, "int", "int", "int");
            check(types, field(values, "wide"), CompiledNodeKind.OPTIONAL_LONG, "long", "long", "long");
            check(types, field(values, "decimal"), CompiledNodeKind.OPTIONAL_DOUBLE, "double", "double", "double");
            check(types, field(values, "nested"), CompiledNodeKind.OPTIONAL,
                    "java.util.Optional<java.util.List<java.lang.Long>>",
                    "java.util.Optional<java.util.List<java.lang.Long>>", "java.util.List<java.lang.Long>");
            check(types, field(values, "nestedPrimitive"), CompiledNodeKind.OPTIONAL,
                    "java.util.OptionalInt", "java.util.OptionalInt", "int");
            check(types, field(values, "upper"), CompiledNodeKind.OPTIONAL,
                    "java.lang.Number", null, "java.lang.Number");
            check(types, field(values, "lower"), CompiledNodeKind.OPTIONAL,
                    "java.lang.Object", null, "java.lang.Object");
            check(types, field(values, "unknown"), CompiledNodeKind.OPTIONAL,
                    "java.lang.Object", null, "java.lang.Object");
            check(types, field(values, "variable"), CompiledNodeKind.OPTIONAL,
                    "java.lang.Number", null, "java.lang.Number");
            check(types, field(values, "raw"), CompiledNodeKind.OPTIONAL,
                    "java.lang.Object", "java.lang.Object", "java.lang.Object");

            TypeMirror wireValue = field(values, "wireValue");
            assertEquals(CompiledNodeKind.WIRE_VALUE, types.nodeKind(wireValue));
            assertEquals(JsonType.UNKNOWN, types.jsonType(wireValue));
            assertFalse(types.canUseExternalNode(wireValue));
            assertFalse(types.isExternalNode(wireValue));
            assertThrows(IllegalArgumentException.class,
                    () -> types.validateCodecDeclaration(wireValue, types.objectType()));

            TypeMirror list = field(values, "list");
            assertNull(types.optionalReadType(list));
            assertNull(types.optionalWriteType(list));
            assertEquals(list.toString(), types.unwrapOptionalType(list).toString());
            assertNull(types.optionalReadType(null));
            assertNull(types.optionalWriteType(null));
            assertNull(types.unwrapOptionalType(null));
            return false;
        }

        private static TypeMirror field(TypeElement owner, String name) {
            for (Element member : owner.getEnclosedElements()) {
                if (member.getKind() == ElementKind.FIELD && member.getSimpleName().contentEquals(name)) {
                    return member.asType();
                }
            }
            throw new AssertionError(name);
        }

        private static void check(TypeSystem types, TypeMirror type, CompiledNodeKind kind,
                                  String read, String write, String unwrapped) {
            assertEquals(kind, types.nodeKind(type));
            assertEquals(JsonType.UNKNOWN, types.jsonType(type));
            assertEquals(read, types.optionalReadType(type).toString());
            TypeMirror writeType = types.optionalWriteType(type);
            assertEquals(write, writeType == null ? null : writeType.toString());
            assertEquals(unwrapped, types.unwrapOptionalType(type).toString());
            assertFalse(types.canUseExternalNode(type));
            assertFalse(types.isExternalNode(type));
            assertThrows(IllegalArgumentException.class, () -> types.validateCodecDeclaration(type, types.objectType()));
        }
    }
}
