package org.sjf4j.processor;

import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.mapping.CompiledMapper;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.discovery.ExternalNodeMetadata;
import org.sjf4j.processor.discovery.ValueCodecMetadata;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Test-only annotation processor that queries discovered metadata without generating code. */
public final class RegistryDiscoveryProbeProcessor extends AbstractProcessor {
    private ProcessorContext context;
    private boolean finished;

    @Override
    public synchronized void init(ProcessingEnvironment environment) {
        super.init(environment);
        context = new ProcessorContext(environment);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of(CompiledBinder.class.getName(), CompiledMapper.class.getName());
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (finished || round.processingOver()) return false;
        finished = true;
        TypeElement owner = context.elements.getTypeElement("fixture.Binder");
        CompilationContext binder = context.forInterface(owner);
        CompiledMetadata metadata = binder.metadata;
        for (String name : new String[]{"fixture.Money", "fixture.Amount", "fixture.Encoded", "fixture.Choice", "fixture.Tree", "fixture.TreeChild", UUID.class.getName(), Instant.class.getName(), String.class.getName(),
                Object.class.getName(), Character.class.getName(), Boolean.class.getName(),
                Integer.class.getName(), "java.util.Map", "java.util.List"}) {
            TypeElement value = context.elements.getTypeElement(name);
            if (value == null) continue;
            processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                    "KIND " + name + " -> " + binder.types.nodeKind(value.asType()));
            processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                    "STABLE " + name + " -> " + metadata.stableCodecRawType(value.asType(), null));
            ExternalNodeMetadata adapter = metadata.externalNode(value.asType());
            if (adapter != null) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                        "ADAPTER " + name + " -> " + adapter.nodeType + ", "
                                + adapter.childType + ", " + adapter.reference());
            }
            ValueCodecMetadata defaultInfo = metadata.valueCodec(value.asType(), null);
            if (defaultInfo != null) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                        "DEFAULT " + name + " -> " + defaultInfo.rawType);
            }
            for (String format : new String[]{"", "standard", "iso", "epochMillis", "compact", "alpha", "beta"}) {
                ValueCodecMetadata info = metadata.valueCodec(value.asType(), format);
                if (info != null) {
                    processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                            "DISCOVER " + name + "/" + format + " -> "
                                    + info.rawType + " from " + info.declaration.getEnclosingElement());
                }
            }
        }
        TypeElement externalRoot = context.elements.getTypeElement(
                ClasspathRegistries.ExternalValue.class.getCanonicalName());
        if (externalRoot != null) {
            for (String name : new String[]{"fixture.Binder", "fixture.OtherBinder", "fixture.Mapper"}) {
                TypeElement compiled = context.elements.getTypeElement(name);
                if (compiled == null) continue;
                CompilationContext scope = context.forInterface(compiled);
                processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                        "EXTERNAL " + name + " " + scope.types.isExternalNode(externalRoot.asType()));
                ExternalNodeMetadata adapter = scope.metadata.externalNode(externalRoot.asType());
                processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                        "EXTERNAL METADATA " + name + " " + (adapter == null ? "none"
                                : adapter.childType + " " + adapter.reference()));
            }
        }

        TypeElement otherOwner = context.elements.getTypeElement("fixture.OtherBinder");
        if (otherOwner != null) {
            CompilationContext otherContext = context.forInterface(otherOwner);
            CompiledMetadata other = otherContext.metadata;
            TypeElement money = context.elements.getTypeElement("fixture.Money");
            if (money != null) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                        "OTHER KIND fixture.Money -> " + otherContext.types.nodeKind(money.asType()));
            }
            TypeElement instant = context.elements.getTypeElement(Instant.class.getName());
            for (String format : new String[]{"alpha", "beta"}) {
                ValueCodecMetadata info = other.valueCodec(instant.asType(), format);
                if (info != null) {
                    processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
                            "OTHER " + format + " -> " + info.rawType);
                }
            }
        }
        return false;
    }
}
