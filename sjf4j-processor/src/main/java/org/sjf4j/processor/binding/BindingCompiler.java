package org.sjf4j.processor.binding;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.type.TypeCompiler;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Compiles binder methods and selects their backend-specific execution boundaries. */
final class BindingCompiler {

    private final CompilationContext context;
    private final TypeCompiler types;
    private final boolean directWrite;
    private final boolean bufferedWrite;
    private final NativeReadOperations nativeOperations;
    private final Set<TypePlan> nativeReads = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<TypePlan> writeHelpers = Collections.newSetFromMap(new IdentityHashMap<>());

    BindingCompiler(CompilationContext context, TypeNames names,
                    CompiledMetadata metadata, BindingBackendPlan backend) {
        this.context = context;
        this.directWrite = backend.directWrite();
        this.bufferedWrite = backend.bufferedWrite();
        this.nativeOperations = backend.readOperations() == null ? null : backend.readOperations().nativeOperations();
        this.types = new TypeCompiler(context, names, metadata, directWrite, bufferedWrite);
    }

    boolean nativeRead(TypePlan plan) {
        return nativeReads.contains(plan);
    }

    boolean writeHelper(TypePlan plan) {
        return writeHelpers.contains(plan);
    }

    Collection<TypePlan> helpers() {
        return types.helpers();
    }

    CompiledMethod compile(BindingPlan plan, GeneratedClass generated) {
        TypePlan value = types.compile(plan.direction(), plan.valueType(),
                plan.method().declaration(), generated);

        return value == null
                ? null
                : new CompiledMethod(plan, value);
    }

    /** Resolve execution boundaries after recursive value graphs are complete. */
    void planExecution(List<CompiledMethod> methods, boolean includeNulls) {
        Set<TypePlan> seen = Collections.newSetFromMap(new IdentityHashMap<TypePlan, Boolean>());
        for (CompiledMethod method : methods) planValueExecution(method.value(), seen);
        for (TypePlan helper : types.helpers()) planValueExecution(helper, seen);
        for (CompiledMethod method : methods) {
            TypePlan value = method.value();
            if (method.plan().direction() == TypePlan.Direction.READ_FROM) {
                if (nativeRead(value)) {
                    collectNativeCodecs(value, Collections.newSetFromMap(
                            new IdentityHashMap<TypePlan, Boolean>()), method.nativeCodecs);
                }
            } else {
                // Buffered native output has its own explicit runtime feature guard.
                method.writeRuntimeRoot = !bufferedWrite && !directWrite
                        && !value.isCodec() && (!includeNulls || !writeHelper(value));
            }
        }
    }

    private void planValueExecution(TypePlan value, Set<TypePlan> seen) {
        if (value == null || !seen.add(value)) return;
        if (value.direction() == TypePlan.Direction.READ_FROM) {
            if (supportsNative(value)) nativeReads.add(value);
        } else {
            if (requiresWriteHelper(value)) writeHelpers.add(value);
        }
        for (TypeProperty property : value.properties()) planValueExecution(property.value(), seen);
        planValueExecution(value.elementValue(), seen);
        planValueExecution(value.mapValue(), seen);
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) planValueExecution(subtype.compiled, seen);
    }

    /** The emitter renders the selected codec guards without rediscovering the graph. */
    private void collectNativeCodecs(TypePlan value, Set<TypePlan> seen, List<TypePlan> codecs) {
        if (value == null || !seen.add(value)) return;
        if (value.kind() == TypePlan.Kind.VALUE_CODEC) codecs.add(value);
        for (TypeProperty property : value.properties()) collectNativeCodecs(property.value(), seen, codecs);
        collectNativeCodecs(value.elementValue(), seen, codecs);
        collectNativeCodecs(value.mapValue(), seen, codecs);
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) collectNativeCodecs(subtype.compiled, seen, codecs);
    }

    /** Native cursor ownership must be supported by the entire recursive plan. */
    private boolean supportsNative(TypePlan value) {
        if (nativeOperations == null) return false;
        Set<TypePlan> visiting = Collections.newSetFromMap(new IdentityHashMap<TypePlan, Boolean>());
        return supportsNative(value, visiting);
    }

    private boolean supportsNative(TypePlan value, Set<TypePlan> visiting) {
        if (value == null) return false;
        // A recursive reference has already been checked on this traversal path.
        if (!visiting.add(value)) return true;
        try {
            if (value.scalar() != null) return true;
            switch (value.kind()) {
                case OPTIONAL:
                case LIST:
                case ARRAY:
                case SET:
                case EXTERNAL:
                    return supportsNative(value.elementValue(), visiting);
                case MAP:
                    return supportsNative(value.mapValue(), visiting);
                case JSON_OBJECT:
                case JSON_ARRAY:
                case RAW_MAP:
                case RAW_LIST:
                case ENUM:
                    return true;
                case RUNTIME:
                    return context.types.isObject(value.type());
                case VALUE_CODEC:
                    return nativeOperations.nativeCodecConstant(value) != null
                            || value.codecRawScalar() != null || value.codecRawContainer(context.typeUtils) != null;
                case ONE_OF:
                    if (!value.oneOfByJsonType() && value.oneOfKey() == null) return false;
                    for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
                        if (!supportsNative(subtype.compiled, visiting)) return false;
                    }
                    return true;
                case JOJO:
                    // Declared JOJO properties use the ordinary POJO plan.
                case POJO:
                    if (value.creator() == null) return false;
                    for (TypeProperty property : value.properties()) {
                        if (!supportsNative(property.value(), visiting)) return false;
                    }
                    return true;
                default:
                    return false;
            }
        } finally {
            visiting.remove(value);
        }
    }

    /** Preserves logical-wrapper helper eligibility and whole-root fallback. */
    private boolean requiresWriteHelper(TypePlan value) {
        return directWrite || fullyConcreteGraph(value, new HashSet<>())
                || containsAdaptedValue(value, new HashSet<>());
    }

    /** Logical wrappers may need helpers for adapted descendants. */
    private boolean containsAdaptedValue(TypePlan value, Set<TypePlan> visited) {
        if (!visited.add(value)) return false;
        switch (value.kind()) {
            case OPTIONAL:
            case VALUE_CODEC:
            case WIRE_VALUE:
            case ONE_OF:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return true;
            case POJO:
                for (TypeProperty property : value.properties()) {
                    if (containsAdaptedValue(property.value(), visited)) return true;
                }
                return false;
            case LIST:
            case SET:
                return containsAdaptedValue(value.elementValue(), visited);
            case MAP:
                return containsAdaptedValue(value.mapValue(), visited);
            default:
                return false;
        }
    }

    private boolean fullyConcreteGraph(TypePlan value, Set<TypePlan> visited) {
        if (!visited.add(value)) return true;
        switch (value.kind()) {
            case RUNTIME:
            case ONE_OF:
            case NUMBER:
            case VALUE_CODEC:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return false;
            case POJO:
                for (TypeProperty p : value.properties()) {
                    if (!fullyConcreteGraph(p.value(), visited)) return false;
                }
                return true;
            case OPTIONAL:
            case LIST:
            case SET:
                return fullyConcreteGraph(value.elementValue(), visited);
            case MAP:
                return fullyConcreteGraph(value.mapValue(), visited);
            default:
                return true;
        }
    }

    static final class CompiledMethod {

        private final BindingPlan plan;
        private final TypePlan value;
        private final List<TypePlan> nativeCodecs = new ArrayList<>();
        private boolean writeRuntimeRoot;

        CompiledMethod(BindingPlan plan, TypePlan value) {
            this.plan = plan;
            this.value = value;
        }

        BindingPlan plan() {
            return plan;
        }

        TypePlan value() {
            return value;
        }

        List<TypePlan> nativeCodecs() {
            return nativeCodecs;
        }

        boolean writeRuntimeRoot() {
            return writeRuntimeRoot;
        }
    }
}
