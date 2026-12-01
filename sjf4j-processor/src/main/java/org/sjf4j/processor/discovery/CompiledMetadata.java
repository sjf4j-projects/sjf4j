package org.sjf4j.processor.discovery;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;

/** Metadata visible to one generated interface, independent of runtime registries. */
public final class CompiledMetadata {
    private final TypeSystem types;
    private final ValueCodecResolver valueCodecs;

    public CompiledMetadata(CompilationContext context, List<TypeElement> interfaces) {
        this.types = context.types;
        this.valueCodecs = new ValueCodecResolver(context, interfaces);
    }

    /**
     * Whether the declared type is a logical codec value in this interface.
     * Native scalars and containers keep their own semantics. This is not a
     * claim that any particular operation can encode or decode the value.
     */
    public boolean isCodecType(TypeMirror type) {
        NodeKind kind = types.nodeKind(type);
        if (kind == NodeKind.OBJECT_POJO) {
            return types.isNodeValue(type) || hasValueCodec(type);
        }
        return kind.isValueCodec() || (kind == NodeKind.UNKNOWN && types.isNodeValue(type));
    }

    /**
     * Default (null format) or explicitly selected raw type. Unlike the
     * stable raw type query, this describes one selected codec.
     */
    public TypeMirror codecRawType(TypeMirror type, String format) {
        ValueCodecMetadata selected = valueCodec(type, format);
        if (selected != null) return selected.rawType;
        if (types.isNodeValue(type) && (format == null || format.isEmpty())) {
            return types.nodeValueRawType(type);
        }
        return null;
    }

    /**
     * Logical kind using this interface's default codec, when known.
     * TypeSystem.nodeKind remains the declaration-only classification;
     * callers reasoning about Java representation should keep using it.
     */
    public NodeKind nodeKind(TypeMirror type) {
        NodeKind kind = types.nodeKind(type);
        if (!isCodecType(type)) return kind;
        NodeKind logical = types.codecKind(codecRawType(type, null));
        return logical == NodeKind.UNKNOWN ? kind : logical;
    }

    public boolean hasValueCodec(TypeMirror type) {
        return valueCodecs.contains(type);
    }

    public ValueCodecMetadata valueCodec(TypeMirror type, String format) {
        return valueCodecs.resolve(type, format);
    }

    public List<ValueCodecMetadata> valueCodecs(TypeMirror type) {
        return valueCodecs.all(type);
    }

    /** Uniform raw type of visible registry formats, or null if not known.
     * Class-level annotation analysis and operation-specific Runtime formats
     * are deliberately not inferred by this query.
     */
    public TypeMirror stableCodecRawType(TypeMirror type, String format) {
        return valueCodecs.stableRawType(type, format);
    }
}
