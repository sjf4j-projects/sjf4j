package org.sjf4j.processor.schema;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.discovery.ValueCodecMetadata;

import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeKind;

/** A local codec selection and its logical raw shape, resolved before emission. */
final class SchemaCodec {
    final TypeMirror domain;
    final SchemaValue rawValue;
    final ValueCodecMetadata declaration;
    final String pattern;

    private SchemaCodec(TypeMirror domain, SchemaValue rawValue,
                        ValueCodecMetadata declaration, String pattern) {
        this.domain = domain;
        this.rawValue = rawValue;
        this.declaration = declaration;
        this.pattern = pattern;
    }

    static SchemaCodec resolve(CompilationContext context, CompiledMetadata metadata,
                               TypeMirror domain, String format, String pattern) {
        if (domain == null || metadata == null || domain.getKind() != TypeKind.DECLARED) return null;
        NodeKind kind = context.types.nodeKind(domain);
        if (kind != NodeKind.OBJECT_POJO
                && !(context.types.isNodeValue(domain) && (kind.isValueCodec() || kind == NodeKind.UNKNOWN))) {
            return null;
        }
        ValueCodecMetadata declaration = metadata.valueCodec(domain, pattern == null ? format : null);
        TypeMirror raw;
        if (declaration != null) {
            raw = declaration.rawType;
        } else if (context.types.isNodeValue(domain) && pattern == null
                && (format == null || format.isEmpty())) {
            raw = context.types.nodeValueRawType(domain);
        } else {
            return null;
        }
        if (raw == null) return null;
        SchemaValue value = SchemaValue.encoded(context, raw);
        return value == null ? null : new SchemaCodec(context.typeUtils.erasure(domain), value,
                declaration, pattern);
    }

    String reference() {
        return declaration.declaration.getEnclosingElement() + "." + declaration.declaration.getSimpleName();
    }

    String initializer() {
        if (declaration == null) {
            return "org.sjf4j.value.ValueRegistry.analyzeByAnnotation(" + domain + ".class)";
        }
        return "org.sjf4j.value.ValueInfo.ofCodec(" + JavaWriter.stringLiteral(declaration.format)
                + ", " + declaration.valueType + ".class, " + declaration.rawType + ".class, "
                + reference() + ").withPattern(" + JavaWriter.stringLiteral(pattern) + ")";
    }
}
