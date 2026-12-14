package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryDiscoveryTest {

    private static Map<String, String> sources(String binder) {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Money.java",
                "package fixture; public final class Money { public String value; }");
        sources.put("fixture/Codecs.java",
                "package fixture; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { "
                + " @NodeValue "
                + " public static final ValueCodec<Money, String> MONEY = "
                + " new ValueCodec.SimpleValueCodec<>(Money.class, String.class, "
                + " m -> m.value, raw -> new Money()); "
                + " @NodeValue(format=\"compact\") "
                + " public static final ValueCodec<Money, String> COMPACT = "
                + " new ValueCodec.SimpleValueCodec<>(Money.class, String.class, "
                + " m -> m.value, raw -> new Money()); "
                + "}");
        sources.put("fixture/Binder.java", binder);
        return sources;
    }

    @Test
    void discoversBuiltinAndInheritedCodecs() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources(
                "package fixture; "
                + "import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder extends Codecs {}"),
                RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER fixture.Money/ -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER fixture.Money/compact -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER java.util.UUID/standard -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER java.time.Instant/epochMillis -> java.lang.Long"),
                result.diagnostics());
    }

    @Test
    void namedDefaultCodecWinsOverEarlierNondefaultField() throws Exception {
        Map<String, String> sources = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder;"
                + "@CompiledBinder public interface Binder extends AmountCodecs {}");
        sources.put("fixture/Amount.java",
                "package fixture; public final class Amount { public long value; }");
        sources.put("fixture/AmountCodecs.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue;"
                + "import org.sjf4j.value.ValueCodec;"
                + "public interface AmountCodecs {"
                + " @NodeValue(format=\"epoch\")"
                + " public static final ValueCodec<Amount, Long> A_EPOCH = "
                + " new ValueCodec.SimpleValueCodec<>(Amount.class, Long.class,"
                + " x -> x.value, raw -> new Amount());"
                + " @NodeValue(format=\"iso\", defaultCodec=true)"
                + " public static final ValueCodec<Amount, String> Z_ISO = "
                + " new ValueCodec.SimpleValueCodec<>(Amount.class, String.class,"
                + " x -> Long.toString(x.value), raw -> new Amount());"
                + "}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                sources, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DEFAULT fixture.Amount -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Amount -> VALUE_CODEC_STRING"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("STABLE fixture.Amount -> null"),
                result.diagnostics());
    }

    @Test
    void logicalKindIsScopedAndSeparateFromStableRawType() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder public interface Binder extends Codecs {}");
        input.put("fixture/OtherBinder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder public interface OtherBinder {}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Money -> VALUE_CODEC_STRING"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("STABLE fixture.Money -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("OTHER KIND fixture.Money -> OBJECT_POJO"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.String -> VALUE_STRING"),
                result.diagnostics());
        assertFalse(result.diagnostics().contains("ADAPTER java.lang.String ->"), result.diagnostics());
    }

    @Test
    void nativeExternalCodecAndOneOfUseOneClassification() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder public interface Binder extends Extensions {}");
        input.put("fixture/Encoded.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class Encoded { "
                + "@ValueToRaw public String raw() { return \"text\"; } "
                + "@RawToValue public Encoded(String text) {} }");
        input.put("fixture/Choice.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@OneOf(cases=@OneOfCase(type=Choice.Text.class)) public interface Choice { "
                + "@NodeValue final class Text implements Choice { "
                + "@RawToValue public Text(String text) {} "
                + "@ValueToRaw public String raw() { return \"text\"; } } }");
        input.put("fixture/Tree.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class Tree { "
                + "@ValueToRaw public String raw() { return \"text\"; } "
                + "@RawToValue public Tree(String text) {} }");
        input.put("fixture/Extensions.java",
                "package fixture; import org.sjf4j.external.ExternalNode; import org.sjf4j.value.ValueCodec; "
                + "public interface Extensions { "
                + "ExternalNode<Tree,Object> TREE = null; "
                + "ExternalNode<java.io.Serializable,Object> SERIALIZABLE = null; "
                + "ValueCodec<CharSequence,Long> CHAR_SEQUENCE = null; }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.String -> VALUE_STRING"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Encoded -> VALUE_CODEC_STRING"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("STABLE fixture.Encoded -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Tree -> COMPILE_TIME_UNKNOWN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Choice -> COMPILE_TIME_UNKNOWN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.Object -> COMPILE_TIME_UNKNOWN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.Character -> VALUE_STRING_CHARACTER"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.Boolean -> VALUE_BOOLEAN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.lang.Integer -> VALUE_NUMBER"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.util.Map -> OBJECT_MAP"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND java.util.List -> ARRAY_LIST"),
                result.diagnostics());
    }

    @Test
    void rejectsInvalidCodecDeclarationsEvenWhenUnused() throws Exception {
        for (String raw : new String[]{"Character", "Void", "Object", "java.util.HashMap", "java.util.ArrayList"}) {
            Map<String, String> input = sources(
                    "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "import org.sjf4j.value.ValueCodec; "
                    + "@CompiledBinder public interface Binder { ValueCodec<Money," + raw + "> BAD = null; }");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(input, CodegenProcessor.class);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("invalid ValueCodec raw type"), result.diagnostics());
        }
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledBinder public interface Binder { ValueCodec<String,Long> BAD = null; }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(input, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("cannot register ValueCodec for native OBNT type"), result.diagnostics());
    }

    @Test
    void invalidAnnotatedRawTypeIsRejectedWhenConsumed() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Binder { java.util.HashMap encode(Money value); }");
        input.put("fixture/Money.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class Money { "
                + "@ValueToRaw public java.util.HashMap raw() { return new java.util.HashMap(); } "
                + "@RawToValue public Money(java.util.HashMap raw) {} }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(input, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("invalid ValueCodec raw type"), result.diagnostics());
    }

    @Test
    void importsMultipleExplicitClasspathRegistries() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources(
                "package fixture; "
                + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder public interface Binder extends ClasspathRegistries.First, ClasspathRegistries.Second {}"),
                RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER java.time.Instant/alpha -> java.lang.String"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER java.time.Instant/beta -> java.lang.String"),
                result.diagnostics());
    }

    @Test
    void classpathRegistriesAreNotGloballyDiscovered() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources(
                "package fixture; "
                + "import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder {}"),
                RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.diagnostics().contains("DISCOVER java.time.Instant/alpha"),
                result.diagnostics());
        assertFalse(result.diagnostics().contains("DISCOVER java.time.Instant/beta"),
                result.diagnostics());
    }

    @Test
    void explicitRegistriesAreScopedPerCompiledInterface() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder public interface Binder extends ClasspathRegistries.First {}");
        input.put("fixture/OtherBinder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder public interface OtherBinder extends ClasspathRegistries.Second {}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER java.time.Instant/alpha"), result.diagnostics());
        assertFalse(result.diagnostics().contains("DISCOVER java.time.Instant/beta"), result.diagnostics());
        assertTrue(result.diagnostics().contains("OTHER beta -> java.lang.String"), result.diagnostics());
        assertFalse(result.diagnostics().contains("OTHER alpha"), result.diagnostics());
    }

    @Test
    void diamondInheritanceDeduplicatesHolder() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "interface Left extends Codecs {} interface Right extends Codecs {} "
                + "@CompiledBinder public interface Binder extends Left, Right {}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER fixture.Money/ -> java.lang.String"));
    }

    @Test
    void explicitRegistriesDoNotChangeExistingCodeGeneration() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java",
                "package fixture; "
                + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "import java.io.IOException; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder extends ClasspathRegistries.First, ClasspathRegistries.Second { "
                + " @Read String read(String json) throws IOException; "
                + " }"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Binder_Impl.java").contains("class Binder_Impl"));
    }

    @Test
    void unrelatedCodecFieldsAreNotValidated() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Bad.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public class Bad { "
                + "@NodeValue public static final ValueCodec<Bad, String> CODEC = "
                + "new ValueCodec.SimpleValueCodec<>(Bad.class, String.class, "
                + "value -> \"bad\", raw -> new Bad()); "
                + "}"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }

    @Test
    void standaloneNodeValueTypeIsValidWithoutCompiledConsumers() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Value.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class Value { "
                + "private final String value; "
                + "@RawToValue public Value(String value) { this.value = value; } "
                + "@ValueToRaw public String raw() { return value; } "
                + "}"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }


    @Test
    void rejectsDuplicateFormatAcrossSourceRegistryFields() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; @CompiledBinder "
                + "public interface Binder extends Codecs, ExtraCodecs {}");
        input.put("fixture/ExtraCodecs.java",
                "package fixture; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface ExtraCodecs { "
                + " @NodeValue public static final ValueCodec<Money, String> MONEY = "
                + " new ValueCodec.SimpleValueCodec<>(Money.class, String.class, "
                + " m -> m.value, raw -> new Money()); "
                + "}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("duplicate @NodeValue codec format"),
                result.diagnostics());
    }
    @Test
    void precompiledExternalNodeIsScopedPerCompiledInterface() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder "
                + "public interface Binder extends ClasspathRegistries.ExternalNodes {}");
        input.put("fixture/OtherBinder.java",
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface OtherBinder {}");
        input.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledMapper "
                + "public interface Mapper extends ClasspathRegistries.ExternalNodes {}");

        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL fixture.Binder true"), result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL fixture.OtherBinder false"), result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL fixture.Mapper true"), result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL METADATA fixture.Binder java.lang.Object "
                + "org.sjf4j.processor.ClasspathRegistries.ExternalNodes.ROOT"), result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL METADATA fixture.OtherBinder none"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL METADATA fixture.Mapper java.lang.Object "
                + "org.sjf4j.processor.ClasspathRegistries.ExternalNodes.ROOT"), result.diagnostics());
    }

    @Test
    void externalMetadataMatchesRootAndSubtype() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.external.ExternalNode; "
                + "@CompiledBinder public interface Binder { ExternalNode<Tree,String> ADAPTER = null; }");
        input.put("fixture/Tree.java", "package fixture; public class Tree {}");
        input.put("fixture/TreeChild.java", "package fixture; public final class TreeChild extends Tree {}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.Tree -> COMPILE_TIME_UNKNOWN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("KIND fixture.TreeChild -> COMPILE_TIME_UNKNOWN"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("ADAPTER fixture.Tree -> fixture.Tree, java.lang.String, fixture.Binder.ADAPTER"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("ADAPTER fixture.TreeChild -> fixture.Tree, java.lang.String, fixture.Binder.ADAPTER"),
                result.diagnostics());
    }

    @Test
    void sourceExternalOnlyRegistryNeedsNoCodecDeclaration() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder extends ExternalOnly {}");
        input.put("fixture/ExternalOnly.java",
                "package fixture; "
                + "import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "public interface ExternalOnly { "
                + "ExternalNode<ClasspathRegistries.ExternalValue, Object> adapter = null; "
                + "}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("EXTERNAL fixture.Binder true"), result.diagnostics());
    }

    @Test
    void rejectsUnresolvedExternalNodeGenericRoot() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder extends InvalidNode {}");
        input.put("fixture/InvalidNode.java",
                "package fixture; "
                + "import org.sjf4j.external.ExternalNode; "
                + "public interface InvalidNode { "
                + "ExternalNode<?, ?> adapter = null; "
                + "}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("ExternalNode declaration must specify concrete N"),
                result.diagnostics());
    }


    @Test
    void compiledBinderAndMapperAcceptRegisteredExternalRoots() throws Exception {
        Map<String, String> input = new LinkedHashMap<>();
        input.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder(backend=Backend.SIMPLE) "
                + "public interface Binder extends ClasspathRegistries.ExternalNodes { "
                + "@Write String write(ClasspathRegistries.ExternalValue value) throws java.io.IOException; "
                + "}");
        input.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledMapper "
                + "public interface Mapper extends ClasspathRegistries.ExternalNodes { "
                + "String map(ClasspathRegistries.ExternalValue value); "
                + "}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(input, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Binder_Impl.java").contains("class Binder_Impl"));
        assertTrue(result.generatedSource("fixture/Mapper_Impl.java").contains("class Mapper_Impl"));
    }


    @Test
    void emptyRegistryIsAcceptedByCompiledBinder() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/EmptyNodes.java",
                "package fixture; "
                + "interface EmptyNodes {}",
                "fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder extends EmptyNodes {}"),
                CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }


    @Test
    void externalNodeFactoryMethodsAreIgnored() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder extends BadExternal {}");
        input.put("fixture/BadExternal.java",
                "package fixture; "
                + "import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "public interface BadExternal { "
                + "static ExternalNode<ClasspathRegistries.ExternalValue, Object> factory() { return null; } "
                + "}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(input, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }


    @Test
    void compiledClasspathFactoriesAreIgnored() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder "
                + "public interface Binder extends ClasspathRegistries.LegacyFactory {}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(input, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }


    @Test
    void directCodecFieldsAreDiscoveredWithoutAnnotations() throws Exception {
        Map<String, String> input = sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledBinder public interface Binder { "
                + "ValueCodec<Money, Long> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, Long.class, value -> 1L, raw -> new Money()); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                input, RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("DISCOVER fixture.Money/ -> java.lang.Long"),
                result.diagnostics());
        assertFalse(result.diagnostics().contains("DISCOVER fixture.Money/compact"),
                result.diagnostics());
    }

    @Test
    void unrelatedSourceFieldsAreNotDiscovered() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources(
                "package fixture; import org.sjf4j.annotation.binding.CompiledBinder; "
                + "@CompiledBinder public interface Binder {}"),
                RegistryDiscoveryProbeProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.diagnostics().contains("DISCOVER fixture.Money/"),
                result.diagnostics());
    }

    @Test
    void duplicateExternalRootsAreRejectedAcrossSuperinterfaces() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", "package fixture; "
                + "import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.external.ExternalNode; "
                + "interface First { ExternalNode<Root, Object> A = null; } "
                + "interface Second { ExternalNode<Root, Object> B = null; } "
                + "class Root {} "
                + "@CompiledBinder public interface Binder extends First, Second {}"),
                CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("duplicate ExternalNode root type"),
                result.diagnostics());
    }

    @Test
    void rejectsNativeObntExternalRoots() throws Exception {
        for (String root : new String[]{"Object", "String", "Boolean", "Integer",
                "Number", "Character", "Void", "Enum", "java.util.HashMap",
                "java.util.ArrayList", "java.util.HashSet", "org.sjf4j.JsonObject",
                "org.sjf4j.JsonArray", "CustomMap", "CustomArray", "Choice"}) {
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", "package fixture; "
                    + "import org.sjf4j.annotation.binding.CompiledBinder; "
                    + "import org.sjf4j.external.ExternalNode; "
                    + "class CustomMap extends java.util.HashMap<String, Object> {} "
                    + "class CustomArray extends org.sjf4j.JsonArray {} "
                    + "enum Choice { A } "
                    + "@CompiledBinder public interface Binder { ExternalNode<" + root
                    + ", Object> ADAPTER = null; }"),
                    CodegenProcessor.class);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("external node type must not be a native OBNT type"),
                    result.diagnostics());
        }
    }

    @Test
    void overlappingExternalRootsAreRejectedAcrossSuperinterfaces() throws Exception {
        for (String parents : new String[]{"First, Second", "Second, First"}) {
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", "package fixture; "
                    + "import org.sjf4j.annotation.binding.CompiledBinder; "
                    + "import org.sjf4j.external.ExternalNode; "
                    + "interface First { ExternalNode<Root, Root> A = null; } "
                    + "interface Second { ExternalNode<Child, Root> B = null; } "
                    + "class Root {} class Child extends Root {} "
                    + "@CompiledBinder public interface Binder extends " + parents + " {}"),
                    CodegenProcessor.class);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("overlapping ExternalNode root types"),
                    result.diagnostics());
        }
    }

    @Test
    void multipleDefaultsAreRejectedAcrossSuperinterfaces() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", "package fixture; "
                + "import org.sjf4j.annotation.binding.CompiledBinder; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "class Money {} "
                + "interface First { ValueCodec<Money, String> A = null; } "
                + "interface Second { @NodeValue(format=\"other\", defaultCodec=true) "
                + "ValueCodec<Money, String> B = null; } "
                + "@CompiledBinder public interface Binder extends First, Second {}"),
                CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("multiple default @NodeValue codecs"),
                result.diagnostics());
    }
}
