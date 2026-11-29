package org.sjf4j.processor.path;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.ValueCodecMetadata;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** Resolves navigator logical values using the shared per-interface codec metadata. */
final class NavigatorCodec {
    final TypeMirror domain;
    final ValueCodecMetadata declaration;
    final NodeKind kind;

    private NavigatorCodec(TypeMirror domain, ValueCodecMetadata declaration, NodeKind kind) {
        this.domain = domain;
        this.declaration = declaration;
        this.kind = kind;
    }

    static NodeKind kind(CompilationContext context, TypeMirror type) {
        NavigatorCodec codec = resolve(context, type);
        return codec == null ? context.types.nodeKind(type) : codec.kind;
    }

    static NavigatorCodec resolve(CompilationContext context, TypeMirror type) {
        type = context.types.concrete(type);
        if (type == null || type.getKind() != TypeKind.DECLARED) return null;
        NodeKind kind = context.types.nodeKind(type);
        if (kind != NodeKind.OBJECT_POJO && !kind.isValueCodec()) return null;
        ValueCodecMetadata declaration = context.metadata.valueCodec(type, null);
        if (declaration != null) {
            switch (context.types.nodeKind(declaration.rawType)) {
                case VALUE_STRING: kind = NodeKind.VALUE_CODEC_STRING; break;
                case VALUE_NUMBER: kind = NodeKind.VALUE_CODEC_NUMBER; break;
                case VALUE_BOOLEAN: kind = NodeKind.VALUE_CODEC_BOOLEAN; break;
                case OBJECT_MAP: kind = NodeKind.VALUE_CODEC_MAP; break;
                case ARRAY_LIST: kind = NodeKind.VALUE_CODEC_LIST; break;
                default: return null;
            }
        } else if (!kind.isValueCodec()) return null;
        return new NavigatorCodec(context.typeUtils.erasure(type), declaration, kind);
    }

    boolean scalar() {
        return kind == NodeKind.VALUE_CODEC_STRING || kind == NodeKind.VALUE_CODEC_NUMBER
                || kind == NodeKind.VALUE_CODEC_BOOLEAN;
    }

    String shape() {
        switch (kind) {
            case VALUE_CODEC_STRING: return "STRING";
            case VALUE_CODEC_NUMBER: return "NUMBER";
            case VALUE_CODEC_BOOLEAN: return "BOOLEAN";
            default: throw new AssertionError(kind);
        }
    }

    String reference() {
        return declaration.declaration.getEnclosingElement() + "." + declaration.declaration.getSimpleName();
    }
}
