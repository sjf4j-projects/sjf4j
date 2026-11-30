package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.NameHints;

import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeIgnore;
import org.sjf4j.annotation.node.NamingStrategy;
import org.sjf4j.annotation.node.PropertyStrategy;
import org.sjf4j.annotation.node.NodeObject;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.processor.creator.StandardCreatorResolver;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.property.PropertyAccess;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.MirroredTypeException;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles Java types into recursive direct-binding semantics before source
 * emission.
 *
 * <p>Runtime dispatch is explicit for unknown node kinds and OneOf boundaries.
 * Other unsupported statically known shapes remain compile-time errors.</p>
 */
final class BindingCompiler {

    private final CompilationContext context;
    private final BindingNames names;
    private final CompiledMetadata metadata;
    private final Backend backend;
    private final StandardCreatorResolver creators;

    private final TypeMirror stringType;
    private final TypeMirror arrayListType;
    private final TypeMirror linkedHashSetType;
    private final TypeMirror linkedHashMapType;

    private final Map<BindingKey, BindingValue> cache = new LinkedHashMap<>();
    private final List<BindingValue> helpers = new ArrayList<>();
    // A mapped OneOf subtype may inline a non-public compile-time String
    // constant; no field access is emitted for that special case.
    private final Set<String> inlineOneOfSubtypes = new HashSet<>();

    BindingCompiler(CompilationContext context, BindingNames names,
                    CompiledMetadata metadata, Backend backend) {
        this.context = context;
        this.names = names;
        this.metadata = metadata;
        this.backend = backend;
        this.creators = new StandardCreatorResolver(context);

        this.stringType = requiredType("java.lang.String");
        this.arrayListType = requiredType("java.util.ArrayList");
        this.linkedHashSetType = requiredType("java.util.LinkedHashSet");
        this.linkedHashMapType = requiredType("java.util.LinkedHashMap");
    }

    CompiledMethod compile(BindingPlan plan, GeneratedClass generated) {
        BindingValue value = compileValue(plan.direction(), plan.valueType(),
                plan.method().declaration(), generated);

        return value == null
                ? null
                : new CompiledMethod(plan, value);
    }

    Collection<BindingValue> helpers() {
        return Collections.unmodifiableList(helpers);
    }

    private BindingValue compileValue(BindingPlan.Direction direction, TypeMirror inputType,
                                      ExecutableElement method, GeneratedClass generated) {
        return compileValue(direction, inputType, method, generated, null, null);
    }

    /** Codec selection is part of the value plan, never a backend decision. */
    private BindingValue compileValue(BindingPlan.Direction direction, TypeMirror inputType,
                                      ExecutableElement method, GeneratedClass generated,
                                      String valueFormat, String valuePattern) {
        if (inputType == null) {
            error(method, generated, "Cannot resolve binding type");
            return null;
        }

        TypeMirror type = context.types.concrete(inputType);
        // Mapped OneOf constant-inlining plans must not be reused for direct
        // bindings of the same POJO. Interface-level options are fixed here.
        BindingKey key = new BindingKey(direction, type.toString(), valueFormat, valuePattern,
                inlineOneOfSubtypes.contains(type.toString()));
        BindingValue existing = cache.get(key);

        if (existing != null) return existing;

        boolean explicitCodec = valueFormat != null || valuePattern != null;
        if (explicitCodec && !context.types.isNodeValue(type)
                && cannotRegisterCodecFor(type)) {
            unsupported(method, generated, type,
                    "@NodeProperty valueFormat/valuePattern cannot be applied to native OBNT types");
            return null;
        }

        BindingValue.Kind kind = explicitCodec
                ? BindingValue.Kind.VALUE_CODEC
                : resolveKind(direction, type, method, generated);

        if (kind == null) return null;

        // A discovered codec declaration makes named formats statically
        // checkable. Runtime-only registrations remain dynamically resolved.
        // A valuePattern overrides valueFormat and is validated by the codec
        // instance when the generated binder initializes.
        if (kind == BindingValue.Kind.VALUE_CODEC && valueFormat != null
                && valuePattern == null && metadata.hasValueCodec(type)
                && metadata.valueCodec(type, valueFormat) == null) {
            error(method, generated, "Unknown @NodeProperty valueFormat '"
                    + valueFormat + "' for type " + type);
            return null;
        }

        BindingValue value = new BindingValue(direction, type, kind,
                type.getKind().isPrimitive());

        /*
         * Cache the placeholder before recursively compiling children so
         * recursive POJO/container graphs terminate correctly.
         */
        cache.put(key, value);
        if (kind == BindingValue.Kind.VALUE_CODEC) {
            value.codecSelection(valueFormat, valuePattern);
            // A format pattern can resolve a different runtime codec; use its
            // declared raw type only when the declared formats are uniform.
            TypeMirror rawType = metadata.stableCodecRawType(type,
                    valuePattern == null ? valueFormat : null);
            if (rawType == null && context.types.isNodeValue(type)) {
                rawType = context.types.nodeValueRawType(type);
            }
            value.codecRawType(rawType);
        }

        if (value.helperRequired() || kind == BindingValue.Kind.VALUE_CODEC
                || kind == BindingValue.Kind.ONE_OF) {
            // ValueCodecs contribute fields, not private read/write methods.
            // Avoid allocating a misleading helper name for their metadata.
            if ((value.helperRequired() || kind == BindingValue.Kind.ONE_OF)
                    && !(backend == Backend.FASTJSON2 && direction == BindingPlan.Direction.WRITE_TO)) {
                // Fastjson2 generates UTF-8/UTF-16-specific methods instead.
                names.primaryHelper(value, helperSuggestion(direction, type));
            }
            helpers.add(value);
        }

        switch (kind) {
            case EXTERNAL:
                NodeAccess access = context.access.resolveDynamicName(type);
                value.externalAdapter(access.externalAdapter());
                value.elementValue(compileValue(direction, access.readType(), method, generated));
                if (value.elementValue() == null) return null;
                break;

            case JOJO:
                TypeElement jojoType = context.types.typeElement(type);
                NodeObject options = jojoType == null ? null : jojoType.getAnnotation(NodeObject.class);
                value.dynamicOptions(options == null || options.readDynamic(),
                        options == null || options.writeDynamic());
                // JOJO declared members use the existing POJO property compiler.
            case POJO:
                if (!compilePojo(value, method, generated)) return null;
                break;

            case ONE_OF:
                TypeElement oneOfElement = context.types.typeElement(type);
                OneOf oneOfAnnotation = oneOfElement == null ? null
                        : oneOfElement.getAnnotation(OneOf.class);
                if (!validateOneOf(type, oneOfAnnotation, false, method, generated)) return null;
                if (direction == BindingPlan.Direction.WRITE_TO) {
                    if (!compileOneOfWrite(value, oneOfAnnotation, method, generated)) return null;
                } else {
                    if (!compileOneOfRead(value, oneOfAnnotation, method, generated)) return null;
                }
                break;

            case ARRAY:
                value.elementValue(compileValue(value.direction(),
                        ((ArrayType) value.type()).getComponentType(), method, generated));
                if (value.elementValue() == null) return null;
                break;

            case LIST:
            case SET:
                if (!compileElement(value, method, generated)) return null;
                break;

            case MAP:
                if (!compileMap(value, method, generated)) return null;
                break;

            default:
                break;
        }

        return value;
    }

    private BindingValue.Kind resolveKind(BindingPlan.Direction direction, TypeMirror type,
                                          ExecutableElement method, GeneratedClass generated) {
        TypeKind javaKind = type.getKind();

        if (javaKind == TypeKind.ARRAY) {
            // Native JSON backends emit typed array elements directly. Keep
            // streaming-only backends on their existing runtime array path.
            if (direction == BindingPlan.Direction.READ_FROM
                    || backend == Backend.JACKSON2 || backend == Backend.JACKSON3
                    || backend == Backend.FASTJSON2 || backend == Backend.GSON
                    || backend == Backend.JSONP) {
                return BindingValue.Kind.ARRAY;
            }
            return BindingValue.Kind.RUNTIME;
        }

        if (javaKind.isPrimitive()) {
            switch (javaKind) {
                case BOOLEAN:
                    return BindingValue.Kind.BOOLEAN;
                case BYTE:
                    return BindingValue.Kind.BYTE;
                case SHORT:
                    return BindingValue.Kind.SHORT;
                case INT:
                    return BindingValue.Kind.INT;
                case LONG:
                    return BindingValue.Kind.LONG;
                case FLOAT:
                    return BindingValue.Kind.FLOAT;
                case DOUBLE:
                    return BindingValue.Kind.DOUBLE;
                case CHAR:
                    return BindingValue.Kind.CHARACTER;
                default:
                    return unsupported(
                            method,
                            generated,
                            type,
                            "primitive kind " + javaKind);
            }
        }

        String erased = context.typeUtils.erasure(type).toString();

        if ("java.lang.String".equals(erased)) return BindingValue.Kind.STRING;
        if ("java.lang.Character".equals(erased)) return BindingValue.Kind.CHARACTER;
        if ("java.lang.Boolean".equals(erased)) return BindingValue.Kind.BOOLEAN;
        if ("java.lang.Byte".equals(erased)) return BindingValue.Kind.BYTE;
        if ("java.lang.Short".equals(erased)) return BindingValue.Kind.SHORT;
        if ("java.lang.Integer".equals(erased)) return BindingValue.Kind.INT;
        if ("java.lang.Long".equals(erased)) return BindingValue.Kind.LONG;
        if ("java.lang.Float".equals(erased)) return BindingValue.Kind.FLOAT;
        if ("java.lang.Double".equals(erased)) return BindingValue.Kind.DOUBLE;
        if ("java.lang.Number".equals(erased)) return BindingValue.Kind.NUMBER;
        if ("java.math.BigInteger".equals(erased)) return BindingValue.Kind.BIG_INTEGER;
        if ("java.math.BigDecimal".equals(erased)) return BindingValue.Kind.BIG_DECIMAL;

        TypeElement element = context.types.typeElement(type);

        if (element != null &&
                element.getKind() == ElementKind.ENUM) {
            return BindingValue.Kind.ENUM;
        }

        // Native containers and external trees precede codecs in the runtime
        // classification contract. Never override their structural semantics.
        NodeKind nodeKind = context.types.nodeKind(type);
        if ((nodeKind == NodeKind.OBJECT_POJO || nodeKind == NodeKind.UNKNOWN
                || nodeKind.isValue())
                && (context.types.isNodeValue(type) || metadata.hasValueCodec(type))) {
            return BindingValue.Kind.VALUE_CODEC;
        }

        if (context.annotations.hasOneOf(type)) return BindingValue.Kind.ONE_OF;

        // PARENT discriminators require the containing POJO's field order and
        // deferred state. Delegate only this POJO subtree, not its ancestors.
        if (direction == BindingPlan.Direction.READ_FROM
                && (nodeKind == NodeKind.OBJECT_POJO || nodeKind == NodeKind.OBJECT_JOJO)
                && hasParentOneOf(type)) {
            // Validate declarations even when the containing POJO uses Runtime.
            for (Property property : context.properties.resolveForBinding(type).values()) {
                PropertyAccess access = property.read();
                OneOf annotation = memberOneOf(access);
                if (annotation == null) {
                    access = property.write();
                    annotation = memberOneOf(access);
                }
                if (annotation != null && !validateOneOf(access.type(), annotation, true, method, generated)) {
                    return null;
                }
            }
            CreatorPlan creator = creators.resolveBinding(type, method, ignored -> {});
            if (creator != null && creator.kind() != CreatorPlan.Kind.NO_ARGS) {
                List<? extends VariableElement> parameters = creator.executable().getParameters();
                for (int i = 0; i < parameters.size(); i++) {
                    VariableElement arg = parameters.get(i);
                    String name = context.annotations.propertyName(arg, arg.getSimpleName().toString());
                    if (!validateCreatorOneOf(type, arg, name, creator.parameterTypes().get(i),
                            method, generated)) return null;
                }
            }
            return BindingValue.Kind.RUNTIME;
        }

        switch (nodeKind) {
            case COMPILE_TIME_UNKNOWN:
                return direction == BindingPlan.Direction.READ_FROM && context.externalNode(type) != null
                        ? BindingValue.Kind.EXTERNAL : BindingValue.Kind.RUNTIME;

            case OBJECT_JSON_OBJECT:
                return BindingValue.Kind.JSON_OBJECT;

            case ARRAY_JSON_ARRAY:
                return BindingValue.Kind.JSON_ARRAY;

            case OBJECT_JOJO:
            case OBJECT_POJO:
                if (direction == BindingPlan.Direction.WRITE_TO) {
                    return nodeKind == NodeKind.OBJECT_JOJO
                            ? BindingValue.Kind.JOJO : BindingValue.Kind.POJO;
                }

                // Creator selection is resolved once for the POJO, at compile time.
                return nodeKind == NodeKind.OBJECT_JOJO
                        ? BindingValue.Kind.JOJO : BindingValue.Kind.POJO;

            case ARRAY_LIST:
                if (directList(direction, type)) {
                    if (direction == BindingPlan.Direction.READ_FROM
                            && context.types.isObject(context.types.listWriteElementType(type))
                            && ("java.util.List".equals(erased)
                                || "java.util.ArrayList".equals(erased))) {
                        return BindingValue.Kind.RAW_LIST;
                    }
                    return BindingValue.Kind.LIST;
                }
                return unsupported(
                        method,
                        generated,
                        type,
                        "List type cannot be bound directly with the declared generic/write constraints");

            case ARRAY_SET:
                if (directSet(direction, type)) return BindingValue.Kind.SET;
                return unsupported(
                        method,
                        generated,
                        type,
                        "Set type cannot be bound directly with the declared generic/write constraints");

            case OBJECT_MAP:
                if (directMap(direction, type)) {
                    // Raw Map parsing is decided during compilation, not in
                    // the generated hot loop or through StreamingIO.
                    if (direction == BindingPlan.Direction.READ_FROM
                            && context.types.isObject(context.types.mapWriteValueType(type))
                            && ("java.util.Map".equals(erased)
                                || "java.util.LinkedHashMap".equals(erased))) {
                        return BindingValue.Kind.RAW_MAP;
                    }
                    return BindingValue.Kind.MAP;
                }
                return unsupported(
                        method,
                        generated,
                        type,
                        "Map direct binding requires a String key and a directly writable/readable value type");

            case UNKNOWN:
                return unsupported(
                        method,
                        generated,
                        type,
                        "compile-time node kind is UNKNOWN");

            default:
                return unsupported(
                        method,
                        generated,
                        type,
                        "node kind " + nodeKind +
                                " is not yet supported by V2 direct binding");
        }
    }

    private boolean cannotRegisterCodecFor(TypeMirror type) {
        switch (context.types.nodeKind(type)) {
            case COMPILE_TIME_UNKNOWN:
                return context.externalNode(type) != null;
            case VALUE_STRING:
            case VALUE_STRING_CHARACTER:
            case VALUE_STRING_ENUM:
            case VALUE_NUMBER:
            case VALUE_BOOLEAN:
            case OBJECT_MAP:
            case OBJECT_JSON_OBJECT:
            case OBJECT_JOJO:
            case ARRAY_LIST:
            case ARRAY_SET:
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
            case ARRAY_ARRAY:
                return true;
            default:
                return type.getKind().isPrimitive();
        }
    }

    private boolean hasParentOneOf(TypeMirror type) {
        for (Property property : context.properties.resolveForBinding(type).values()) {
            OneOf read = memberOneOf(property.read());
            OneOf write = memberOneOf(property.write());
            if ((read != null && read.scope() == OneOf.Scope.PARENT)
                    || (write != null && write.scope() == OneOf.Scope.PARENT)) {
                return true;
            }
        }
        return false;
    }

    private static OneOf memberOneOf(PropertyAccess access) {
        return access == null ? null : access.member().getAnnotation(OneOf.class);
    }

    /** Validate the OneOf declaration independently of backend and read/write eligibility. */
    private boolean validateOneOf(TypeMirror declared, OneOf annotation, boolean parentAllowed,
                                  ExecutableElement method, GeneratedClass generated) {
        if (annotation == null) return true;
        boolean key = !annotation.discriminatorKey().isEmpty();
        boolean path = !annotation.discriminatorPath().isEmpty();
        if (annotation.cases().length == 0) {
            return oneOfError(method, generated, declared, "empty cases");
        }
        if (key && path) {
            return oneOfError(method, generated, declared, "discriminatorKey and discriminatorPath are mutually exclusive");
        }
        if (annotation.scope() == OneOf.Scope.ROOT
                || (annotation.scope() == OneOf.Scope.PARENT && (!parentAllowed || !key))) {
            return oneOfError(method, generated, declared, "PARENT requires a property with discriminatorKey; ROOT is unsupported");
        }
        Set<String> whenValues = new HashSet<>();
        Set<JsonType> shapes = new HashSet<>();
        for (OneOfCase candidate : annotation.cases()) {
            TypeMirror subtype = oneOfCaseType(candidate);
            if (subtype == null) {
                return oneOfError(method, generated, declared, "cannot resolve case type");
            }
            if (context.types.isSameErasure(subtype, declared)) {
                return oneOfError(method, generated, declared, "case type must differ from declared type: " + subtype);
            }
            if (subtype.getKind().isPrimitive() || subtype.getKind() == TypeKind.VOID
                    || !context.types.isAssignableBoxed(subtype, declared)) {
                return oneOfError(method, generated, declared, "case type is not assignable: " + subtype);
            }
            if (context.annotations.hasOneOf(subtype)) {
                return oneOfError(method, generated, declared, "case type declares @OneOf: " + subtype);
            }
            if (hasDirectParentOneOfField(subtype)) {
                return oneOfError(method, generated, declared, "case type contains a PARENT @OneOf property: " + subtype);
            }
            if (key) {
                NodeKind plain = context.types.plainOf(subtype);
                TypeElement element = context.types.typeElement(subtype);
                if (element == null || element.getKind() == ElementKind.INTERFACE
                        || (plain != NodeKind.UNKNOWN && plain != NodeKind.OBJECT_JOJO)
                        || context.types.isObject(subtype) || context.types.isNodeValue(subtype)
                        || context.types.isExternalNode(subtype) || metadata.hasValueCodec(subtype)) {
                    return oneOfError(method, generated, declared, "key discriminator requires a POJO case: " + subtype);
                }
            }
            if (key || path) {
                if (candidate.when().length == 0) {
                    return oneOfError(method, generated, declared, "empty when for case " + subtype);
                }
                for (String when : candidate.when()) {
                    if (!whenValues.add(when)) {
                        return oneOfError(method, generated, declared, "duplicate discriminator value '" + when + "'");
                    }
                }
            } else {
                JsonType shape = staticOneOfRawShape(subtype);
                if (shape != JsonType.UNKNOWN && !shapes.add(shape)) {
                    return oneOfError(method, generated, declared, "duplicate raw JsonType " + shape);
                }
            }
        }
        return true;
    }

    private TypeMirror oneOfCaseType(OneOfCase candidate) {
        try {
            Class<?> mapped = candidate.type();
            TypeElement element = context.elements.getTypeElement(mapped.getCanonicalName());
            return element == null ? null : element.asType();
        } catch (MirroredTypeException e) {
            return e.getTypeMirror();
        }
    }

    private JsonType staticOneOfRawShape(TypeMirror type) {
        NodeKind plain = context.types.plainOf(type);
        if (plain != NodeKind.UNKNOWN) return JsonType.of(plain);
        if (context.types.isExternalNode(type)) return JsonType.UNKNOWN;
        if (context.types.isNodeValue(type) || metadata.hasValueCodec(type)) {
            TypeMirror raw = metadata.stableCodecRawType(type, null);
            if (raw == null && !metadata.hasValueCodec(type)) raw = context.types.nodeValueRawType(type);
            return raw == null ? JsonType.UNKNOWN : JsonType.of(context.types.plainOf(raw));
        }
        // Ordinary POJOs have object shape; unknown representations keep Runtime resolution.
        TypeElement element = context.types.typeElement(type);
        return element != null && element.getKind() != ElementKind.INTERFACE
                ? context.types.jsonType(type) : JsonType.UNKNOWN;
    }

    /** Mirror Runtime's restriction, including non-public and inherited fields. */
    private boolean hasDirectParentOneOfField(TypeMirror subtype) {
        TypeElement current = context.types.typeElement(subtype);
        while (current != null) {
            for (Element member : current.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD
                        || member.getModifiers().contains(Modifier.STATIC)
                        || member.getModifiers().contains(Modifier.TRANSIENT)
                        || member.getAnnotation(NodeIgnore.class) != null) continue;
                OneOf nested = member.getAnnotation(OneOf.class);
                if (nested != null && nested.scope() == OneOf.Scope.PARENT) return true;
            }
            current = context.types.typeElement(current.getSuperclass());
        }
        return false;
    }

    private boolean oneOfError(ExecutableElement method, GeneratedClass generated, TypeMirror declared, String message) {
        error(method, generated, "Invalid @OneOf on " + declared + ": " + message);
        return false;
    }

    /**
     * JSON-type dispatch is independent of backend. Key dispatch currently
     * supports the inexpensive Jackson2 subset; other cases retain OneOfIO.
     */
    private boolean compileOneOfRead(BindingValue value, OneOf annotation,
                                     ExecutableElement method, GeneratedClass generated) {
        if (annotation == null || annotation.scope() != OneOf.Scope.CURRENT
                || !annotation.discriminatorPath().isEmpty()) return true;
        if (annotation.discriminatorKey().isEmpty()) {
            return compileOneOfJsonTypeRead(value, annotation, method, generated);
        }
        if (backend != Backend.JACKSON2) return true;

        List<TypeMirror> types = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        // Preflight the complete set before compiling children: a fallback
        // must not accidentally introduce compiler diagnostics.
        for (OneOfCase candidate : annotation.cases()) {
            TypeMirror subtype = oneOfCaseType(candidate);
            if (!canCompileOneOfReadSubtype(subtype, annotation.discriminatorKey(), method)
                    || candidate.when().length == 0) return true;
            for (String when : candidate.when()) {
                if (!keys.add(when)) return true;
            }
            types.add(subtype);
        }

        List<BindingValue.OneOfSubtype> subtypes = new ArrayList<>();
        for (int i = 0; i < types.size(); i++) {
            TypeMirror subtype = types.get(i);
            BindingValue child = compileValue(BindingPlan.Direction.READ_FROM,
                    subtype, method, generated);
            if (child == null) return false;
            subtypes.add(new BindingValue.OneOfSubtype(subtype, child, false,
                    annotation.cases()[i].when()));
        }
        value.oneOfKey(annotation.discriminatorKey());
        value.oneOfSubtypes(subtypes);
        return true;
    }

    private boolean compileOneOfJsonTypeRead(BindingValue value, OneOf annotation,
                                             ExecutableElement method, GeneratedClass generated) {
        List<TypeMirror> types = new ArrayList<>();
        List<JsonType> shapes = new ArrayList<>();
        for (OneOfCase candidate : annotation.cases()) {
            TypeMirror subtype = oneOfCaseType(candidate);
            JsonType shape = staticOneOfRawShape(subtype);
            // A dynamic shape cannot participate in static dispatch. Keep the
            // complete Runtime mapping rather than guess the remaining cases.
            if (shape == JsonType.UNKNOWN) return true;
            if (shape == JsonType.NULL) continue; // JSON null always returns null.
            types.add(subtype);
            shapes.add(shape);
        }

        List<BindingValue.OneOfSubtype> subtypes = new ArrayList<>();
        for (int i = 0; i < types.size(); i++) {
            TypeMirror subtype = types.get(i);
            BindingValue child = compileValue(BindingPlan.Direction.READ_FROM, subtype, method, generated);
            if (child == null) return false;
            subtypes.add(new BindingValue.OneOfSubtype(subtype, child, shapes.get(i)));
        }
        value.oneOfByJsonType(annotation.onNoMatch() == OneOf.OnNoMatch.RETURN_NULL);
        value.oneOfSubtypes(subtypes);
        return true;
    }

    private boolean canCompileOneOfReadSubtype(TypeMirror subtype, String key,
                                               ExecutableElement origin) {
        TypeElement type = context.types.typeElement(subtype);
        if (type == null
                || (type.getKind() != ElementKind.CLASS
                && !"RECORD".equals(type.getKind().name()))
                || !creators.isTypeAccessible(type, context.elements.getPackageOf(origin))
                || context.types.nodeKind(subtype) != NodeKind.OBJECT_POJO
                || context.annotations.hasOneOf(subtype) || hasParentOneOf(subtype)) return false;

        // Resolve exactly the constructor or annotated factory that compilePojo
        // will use. Checking only constructors misses @NodeCreator factory aliases
        // that consume the OneOf discriminator.
        // Preflight is optional: invalid/unsupported plans fall back to runtime
        // instead of emitting diagnostics or partially compiling subtype helpers.
        CreatorPlan creator = creators.resolveBinding(subtype, origin, ignored -> {});
        if (creator == null) return false;
        if (creator.kind() != CreatorPlan.Kind.NO_ARGS) {
            List<? extends VariableElement> parameters = creator.executable().getParameters();
            for (int i = 0; i < parameters.size(); i++) {
                VariableElement arg = parameters.get(i);
                boolean isDiscriminator = key.equals(context.annotations.propertyName(
                        arg, arg.getSimpleName().toString()))
                        || Arrays.asList(context.annotations.propertyAliases(arg)).contains(key);
                // A consumed String creator argument can be initialized directly
                // from the discriminator without buffering the whole object.
                if (isDiscriminator
                        ? !context.types.isSameErasure(creator.parameterTypes().get(i), stringType)
                        : !simpleOneOfReadValue(creator.parameterTypes().get(i))) return false;
            }
        }
        for (Property property : context.properties.resolveForBinding(subtype).values()) {
            PropertyAccess writable = property.write();
            if (writable == null) continue;
            if (key.equals(property.name()) || !simpleOneOfReadValue(writable.type())
                    || hasMemberOneOf(property.read()) || hasMemberOneOf(property.write())) return false;
            // Mirror the POJO/Creator property alias precedence before creating
            // compiled subtype helpers. An alias overlapping the discriminator
            // must select the ordinary runtime OneOf path.
            NodeProperty writerAnnotation = writable.member().getAnnotation(NodeProperty.class);
            NodeProperty readerAnnotation = property.read() == null ? null
                    : property.read().member().getAnnotation(NodeProperty.class);
            String[] aliases = writerAnnotation != null && writerAnnotation.aliases().length != 0
                    ? writerAnnotation.aliases()
                    : readerAnnotation == null ? new String[0] : readerAnnotation.aliases();
            if (Arrays.asList(aliases).contains(key)) return false;
        }
        return true;
    }

    private boolean simpleOneOfReadValue(TypeMirror type) {
        if (type.getKind().isPrimitive()) return type.getKind() != TypeKind.CHAR;
        TypeElement element = context.types.typeElement(type);
        if (element != null && element.getKind() == ElementKind.ENUM) return false;
        String name = context.typeUtils.erasure(type).toString();
        switch (name) {
            case "java.lang.String":
            case "java.lang.Boolean":
            case "java.lang.Byte":
            case "java.lang.Short":
            case "java.lang.Integer":
            case "java.lang.Long":
            case "java.lang.Float":
            case "java.lang.Double":
            case "java.lang.Number":
            case "java.math.BigInteger":
            case "java.math.BigDecimal":
                return true;
            default:
                // Only codecs with a known raw shape may replay buffered
                // fields without a generic NodeMapper conversion.
                return (context.types.isNodeValue(type) || metadata.hasValueCodec(type))
                        && metadata.stableCodecRawType(type, null) != null;
        }
    }

    private boolean compileOneOfWrite(BindingValue value, OneOf annotation,
                                      ExecutableElement method, GeneratedClass generated) {
        if (annotation == null) return true;
        List<BindingValue.OneOfSubtype> subtypes = new ArrayList<>();
        for (OneOfCase candidate : annotation.cases()) {
            TypeMirror subtype;
            try {
                Class<?> target = candidate.type();
                TypeElement element = context.elements.getTypeElement(target.getCanonicalName());
                if (element == null) continue;
                subtype = element.asType();
            } catch (MirroredTypeException e) {
                subtype = e.getTypeMirror();
            }
            boolean visible = isVisibleOneOfSubtype(subtype);
            BindingValue compiled = null;
            if (visible && canCompileOneOfSubtype(subtype)) {
                inlineOneOfSubtypes.add(subtype.toString());
                try {
                    compiled = compileValue(BindingPlan.Direction.WRITE_TO, subtype, method, generated);
                } finally {
                    inlineOneOfSubtypes.remove(subtype.toString());
                }
                if (compiled == null) return false;
            }
            boolean cachedPojo = visible && compiled == null
                    && context.types.nodeKind(subtype) == NodeKind.OBJECT_POJO;
            subtypes.add(new BindingValue.OneOfSubtype(subtype, compiled, cachedPojo));
        }
        value.oneOfSubtypes(subtypes);
        return true;
    }

    private boolean isVisibleOneOfSubtype(TypeMirror subtype) {
        TypeElement type = context.types.typeElement(subtype);
        if (type == null) return false;
        for (Element owner = type; owner instanceof TypeElement; owner = owner.getEnclosingElement()) {
            if (!owner.getModifiers().contains(Modifier.PUBLIC)) return false;
        }
        return true;
    }

    /**
     * Check the entire write graph before calling compileValue. An unsuccessful
     * compileValue has already reported an error and populated its helper cache;
     * it cannot safely be converted into an optional OneOf branch fallback.
     */
    private boolean canCompileOneOfSubtype(TypeMirror subtype) {
        return canCompileOneOfWriteGraph(subtype, new HashSet<>(), true);
    }

    private boolean canCompileOneOfWriteGraph(TypeMirror type, Set<String> visited,
                                              boolean mappedSubtype) {
        if (type == null) return false;
        type = context.types.concrete(type);
        if (!visited.add(type.toString())) return true;

        if (type.getKind().isPrimitive() || type.getKind() == TypeKind.ARRAY) return true;

        String erased = context.typeUtils.erasure(type).toString();
        switch (erased) {
            case "java.lang.String":
            case "java.lang.Character":
            case "java.lang.Boolean":
            case "java.lang.Byte":
            case "java.lang.Short":
            case "java.lang.Integer":
            case "java.lang.Long":
            case "java.lang.Float":
            case "java.lang.Double":
            case "java.lang.Number":
            case "java.math.BigInteger":
            case "java.math.BigDecimal":
                return true;
            default:
                break;
        }

        TypeElement element = context.types.typeElement(type);
        if (element != null && element.getKind() == ElementKind.ENUM) return true;
        NodeKind kind = context.types.nodeKind(type);
        if (context.types.isNodeValue(type) || metadata.hasValueCodec(type)) return true;
        // The nested OneOf writer performs its own branch eligibility checks.
        if (context.annotations.hasOneOf(type)) return true;

        switch (kind) {
            case COMPILE_TIME_UNKNOWN:
            case OBJECT_JSON_OBJECT:
            case ARRAY_JSON_ARRAY:
                return true;
            case ARRAY_LIST:
            case ARRAY_SET:
                if (kind == NodeKind.ARRAY_LIST ? !directList(BindingPlan.Direction.WRITE_TO, type)
                        : !directSet(BindingPlan.Direction.WRITE_TO, type)) return false;
                return canCompileOneOfWriteGraph(kind == NodeKind.ARRAY_LIST
                                ? context.types.listReadElementType(type)
                                : context.types.setReadElementType(type), visited, false);
            case OBJECT_MAP:
                return directMap(BindingPlan.Direction.WRITE_TO, type)
                        && canCompileOneOfWriteGraph(context.types.mapReadValueType(type), visited, false);
            case OBJECT_POJO:
            case OBJECT_JOJO:
                if (element == null || !hasCompatibleOneOfWriteMembers(element)) return false;
                for (Property property : context.properties.resolveForBinding(type).values()) {
                    PropertyAccess access = property.read();
                    if (access == null) continue;
                    if (!access.member().getModifiers().contains(Modifier.PUBLIC)) {
                        if (mappedSubtype && kind == NodeKind.OBJECT_POJO
                                && canInlineOneOfConstant(property)) continue;
                        return false;
                    }
                    if (memberOneOf(property.read()) != null || memberOneOf(property.write()) != null) {
                        continue; // Member OneOf has its own mapped subtype fallbacks.
                    }
                    if (!canCompileOneOfWriteGraph(access.type(), visited, false)) return false;
                }
                return true;
            default:
                return false;
        }
    }

    /**
     * Keep the existing conservative boundaries for member-level OneOf,
     * ignore annotations and non-default object strategies. Ordinary property
     * accessibility is checked on the selected Binding property, not on every
     * backing field: a private annotated field may have a public getter.
     */
    private boolean hasCompatibleOneOfWriteMembers(TypeElement type) {
        NodeObject options = type.getAnnotation(NodeObject.class);
        if (options != null
                && (options.propertyStrategy() != PropertyStrategy.BEAN_FIELD
                || options.naming() != NamingStrategy.IDENTITY)) return false;

        for (TypeElement current = type; current != null; ) {
            for (Element member : current.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD && member.getKind() != ElementKind.METHOD) continue;
                if (member.getModifiers().contains(Modifier.STATIC)) continue;
                if (member.getAnnotation(NodeIgnore.class) != null) return false;
                if (member.getKind() == ElementKind.FIELD
                        && isIgnoredOneOfFieldType((VariableElement) member)) return false;
                if (!member.getModifiers().contains(Modifier.PUBLIC)
                        && member.getAnnotation(OneOf.class) != null) return false;
            }
            TypeMirror parent = current.getSuperclass();
            current = parent.getKind() == TypeKind.NONE
                    ? null : context.types.typeElement(parent);
        }
        return true;
    }

    /** Only an inaccessible selected field may be replaced by a literal. */
    private boolean canInlineOneOfConstant(Property property) {
        PropertyAccess access = property.read();
        return access != null && access.isField()
                && !access.member().getModifiers().contains(Modifier.PUBLIC)
                && !property.explicitCodec()
                && memberOneOf(access) == null && memberOneOf(property.write()) == null
                && isInlineStringConstant((VariableElement) access.member());
    }

    /** A private annotated String constant can be serialized without accessing the instance. */
    private boolean isInlineStringConstant(VariableElement field) {
        NodeProperty property = field.getAnnotation(NodeProperty.class);
        return property != null && !property.value().isEmpty()
                && NodeProperty.VALUE_FORMAT_UNSET.equals(property.valueFormat())
                && property.valuePattern().isEmpty()
                && field.getModifiers().contains(Modifier.FINAL)
                && !field.getModifiers().contains(Modifier.TRANSIENT)
                && context.types.isSameErasure(field.asType(), stringType)
                && field.getConstantValue() instanceof String;
    }

    private boolean isIgnoredOneOfFieldType(VariableElement field) {
        TypeElement fieldType = context.types.typeElement(field.asType());
        return fieldType != null && fieldType.getAnnotation(NodeIgnore.class) != null;
    }

    /** Member annotations override their declared type's OneOf mapping. */
    private BindingValue compileMemberOneOf(BindingValue owner, String property,
                                            TypeMirror propertyType, OneOf annotation,
                                            ExecutableElement method, GeneratedClass generated) {
        TypeMirror type = context.types.concrete(propertyType);
        if (!validateOneOf(type, annotation, true, method, generated)) return null;
        BindingValue result = new BindingValue(owner.direction(), type, BindingValue.Kind.ONE_OF,
                false);
        names.primaryHelper(result, helperSuggestion(owner.direction(), type));
        if (owner.direction() == BindingPlan.Direction.READ_FROM) {
            result.oneOfMember(context.typeUtils.erasure(owner.type()).toString(), property);
            if (!compileOneOfRead(result, annotation, method, generated)) return null;
        } else if (!compileOneOfWrite(result, annotation, method, generated)) {
            return null;
        }
        helpers.add(result);
        return result;
    }

    /**
     * A generated Binder never accesses non-public members, even when its
     * package would technically permit it. Failing here is important: silently
     * dropping a Runtime property changes the JSON contract.
     */
    private boolean checkBindingAccess(Property property, PropertyAccess access,
                                       TypeMirror owner, BindingPlan.Direction direction,
                                       ExecutableElement method, GeneratedClass generated) {
        if (access.member().getModifiers().contains(Modifier.PUBLIC)) return true;
        PropertyStrategy strategy = context.properties.bindingStrategy(owner);
        String operation = direction == BindingPlan.Direction.READ_FROM
                ? "JSON deserialization" : "JSON serialization";
        error(method, generated, "@CompiledBinder cannot access non-public "
                + (access.isField() ? "field '" : "method '")
                + owner + "." + access.member().getSimpleName()
                + "' for " + operation + " (property '" + property.name()
                + "', propertyStrategy=" + strategy + "); expose a public "
                + (access.isField() ? "field" : "accessor")
                + " or choose a different property strategy");
        return false;
    }

    private boolean compilePojo(BindingValue value, ExecutableElement method,
                                GeneratedClass generated) {
        TypeElement element = context.types.typeElement(value.type());
        if (value.direction() == BindingPlan.Direction.READ_FROM
                && element != null && "RECORD".equals(element.getKind().name())) {
            return compileRecord(value, method, generated);
        }

        if (value.direction() == BindingPlan.Direction.READ_FROM) {
            CreatorPlan creator = creators.resolveBinding(value.type(), method,
                    message -> error(method, generated, message));
            if (creator == null) return false;
            if (creator.kind() != CreatorPlan.Kind.NO_ARGS) {
                if (value.kind() == BindingValue.Kind.JOJO) {
                    error(method, generated, "Compiled JOJO creators are not supported yet: " + value.type());
                    return false;
                }
                return compileCreatorPojo(value, creator, method, generated);
            }
        }

        Map<String, Property> properties = context.properties.resolveForBinding(value.type());
        List<BindingProperty> compiled = new ArrayList<BindingProperty>(properties.size());
        List<BindingProperty> constants = new ArrayList<>();

        Map<String, String> claimedNames = new LinkedHashMap<>();
        List<String> ignored = new ArrayList<>();

        for (Property property : properties.values()) {
            PropertyAccess access = value.direction() == BindingPlan.Direction.READ_FROM
                    ? property.write() : property.read();

            if (access == null) {
                if (value.kind() == BindingValue.Kind.JOJO
                        && value.direction() == BindingPlan.Direction.READ_FROM) {
                    ignored.add(property.name());
                    PropertyAccess readable = property.read();
                    if (readable != null) {
                        NodeProperty ann = readable.member().getAnnotation(NodeProperty.class);
                        if (ann != null) Collections.addAll(ignored, ann.aliases());
                    }
                }
                continue;
            }

            if (value.direction() == BindingPlan.Direction.WRITE_TO
                    && inlineOneOfSubtypes.contains(value.type().toString())
                    && value.kind() == BindingValue.Kind.POJO
                    && canInlineOneOfConstant(property)) {
                // Use the resolved property name and selected field. A public
                // getter takes precedence over an annotated backing constant.
                BindingValue stringValue = new BindingValue(BindingPlan.Direction.WRITE_TO,
                        stringType, BindingValue.Kind.STRING, false);
                constants.add(new BindingProperty(property.name(),
                        (String) ((VariableElement) access.member()).getConstantValue(), stringValue));
                continue;
            }
            if (!checkBindingAccess(property, access, value.type(), value.direction(),
                    method, generated)) return false;

            NodeProperty readAnnotation = property.read() == null ? null
                    : property.read().member().getAnnotation(NodeProperty.class);
            NodeProperty writeAnnotation = property.write() == null ? null
                    : property.write().member().getAnnotation(NodeProperty.class);

            boolean memberOneOf = hasMemberOneOf(property.read()) || hasMemberOneOf(property.write());

            String[] aliases = value.direction() == BindingPlan.Direction.READ_FROM
                    ? property.aliases() : new String[0];
            if (value.direction() == BindingPlan.Direction.READ_FROM) {
                for (String key : aliases) {
                    if (key.isEmpty()) {
                        error(method, generated, "Empty @NodeProperty alias on " + value.type()
                                + "." + property.name());
                        return false;
                    }
                }
                String[] keys = new String[aliases.length + 1];
                keys[0] = property.name();
                System.arraycopy(aliases, 0, keys, 1, aliases.length);
                for (String key : keys) {
                    String previous = claimedNames.putIfAbsent(key, property.name());
                    if (previous != null) {
                        error(method, generated, "Duplicate compiled property name '" + key
                                + "' for " + previous + " and " + property.name());
                        return false;
                    }
                }
            }

            if (conflictingCodecOptions(readAnnotation, writeAnnotation)) {
                error(method, generated, "Conflicting @NodeProperty valueFormat/valuePattern on "
                        + value.type() + "." + property.name());
                return false;
            }
            BindingValue propertyValue = memberOneOf
                    ? compileMemberOneOf(value, property.name(), access.type(),
                            memberOneOf(property.read()) != null ? memberOneOf(property.read())
                                    : memberOneOf(property.write()), method, generated)
                    : compileValue(value.direction(), access.type(), method, generated,
                            property.valueFormat(), property.valuePattern());

            if (propertyValue == null) return false;

            compiled.add(new BindingProperty(property.name(), aliases, access, propertyValue));
        }

        // Retain the discriminator-first ordering of inlined constants.
        if (!constants.isEmpty()) {
            constants.addAll(compiled);
            compiled = constants;
        }
        value.properties(compiled);
        value.ignoredNames(ignored);
        return true;
    }

    /**
     * Record parameters are read directly into typed locals. They are not
     * settable properties, so PropertyResolver's setter/field path cannot
     * describe them.
     */
    private boolean compileRecord(BindingValue value, ExecutableElement method,
                                  GeneratedClass generated) {
        CreatorPlan creator = creators.resolveBinding(value.type(), method,
                message -> error(method, generated, message));
        if (creator == null) return false;
        if (creator.kind() == CreatorPlan.Kind.STATIC_FACTORY) return compileCreatorPojo(value, creator, method, generated);
        if (creator.kind() != CreatorPlan.Kind.CONSTRUCTOR) {
            error(method, generated, "Record requires a constructor or @NodeCreator factory: " + value.type());
            return false;
        }

        List<? extends VariableElement> args = creator.executable().getParameters();
        List<BindingProperty> compiled = new ArrayList<>(args.size());
        Map<String, String> claimed = new LinkedHashMap<>();

        for (int i = 0; i < args.size(); i++) {
            VariableElement arg = args.get(i);
            NodeProperty annotation = arg.getAnnotation(NodeProperty.class);
            String name = context.annotations.propertyName(arg, arg.getSimpleName().toString());
            String[] aliases = context.annotations.propertyAliases(arg);
            if (name.isEmpty()) {
                error(method, generated, "Empty record creator property name in " + value.type());
                return false;
            }
            for (String key : recordNames(name, aliases)) {
                if (key.isEmpty()) {
                    error(method, generated, "Empty @NodeProperty alias on " + value.type() + "." + name);
                    return false;
                }
                String previous = claimed.putIfAbsent(key, name);
                if (previous != null) {
                    error(method, generated, "Duplicate compiled property name '" + key
                            + "' for " + previous + " and " + name);
                    return false;
                }
            }
            if (!validateCreatorOneOf(value.type(), arg, name, creator.parameterTypes().get(i),
                    method, generated)) return false;
            OneOf override = creatorOneOf(value.type(), arg, name);
            BindingValue child = override == null
                    ? compileValue(value.direction(), creator.parameterTypes().get(i),
                            method, generated,
                            annotation == null || NodeProperty.VALUE_FORMAT_UNSET.equals(annotation.valueFormat())
                                    ? null : annotation.valueFormat(),
                            annotation == null || annotation.valuePattern().isEmpty()
                                    ? null : annotation.valuePattern())
                    : compileCreatorOneOf(value, creator.parameterTypes().get(i), override,
                            i, method, generated);
            if (child == null) return false;
            compiled.add(new BindingProperty(name, aliases, child, i, args.size()));
        }

        value.creator(creator);
        value.properties(compiled);
        return true;
    }

    /** Resolve Creator OneOf from parameter or bound member, including inherited fields. */
    private OneOf creatorOneOf(TypeMirror ownerType, VariableElement parameter, String name) {
        OneOf onParameter = parameter.getAnnotation(OneOf.class);
        return onParameter != null ? onParameter : creatorMemberOneOf(ownerType, name);
    }

    private OneOf creatorMemberOneOf(TypeMirror ownerType, String name) {
        Property property = context.properties.resolveForBinding(ownerType).get(name);
        if (property != null) {
            OneOf declared = memberOneOf(property.read());
            if (declared == null) declared = memberOneOf(property.write());
            if (declared != null) return declared;
        }
        TypeElement owner = context.types.typeElement(ownerType);
        if (owner == null) return null;
        for (Element member : context.elements.getAllMembers(owner)) {
            if (member.getKind() != ElementKind.FIELD) continue;
            OneOf declared = member.getAnnotation(OneOf.class);
            if (declared == null) continue;
            String fieldName = context.annotations.propertyName(
                    member, member.getSimpleName().toString());
            if (name.equals(fieldName)) return declared;
        }
        return null;
    }

    private boolean validateCreatorOneOf(TypeMirror owner, VariableElement parameter, String name,
                                         TypeMirror argType, ExecutableElement method, GeneratedClass generated) {
        OneOf onParameter = parameter.getAnnotation(OneOf.class);
        OneOf onMember = creatorMemberOneOf(owner, name);
        if (onParameter == null && onMember == null) return true;
        if ((onParameter != null && onParameter.scope() != OneOf.Scope.CURRENT)
                || (onMember != null && onMember.scope() != OneOf.Scope.CURRENT)) {
            return oneOfError(method, generated, owner, "creator @OneOf supports only scope=CURRENT: " + name);
        }
        if (onParameter != null && onMember != null && !sameOneOf(onParameter, onMember)) {
            return oneOfError(method, generated, owner, "conflicting @OneOf on creator parameter and field '" + name + "'");
        }
        NodeProperty annotation = parameter.getAnnotation(NodeProperty.class);
        if (annotation != null && (!NodeProperty.VALUE_FORMAT_UNSET.equals(annotation.valueFormat())
                || !annotation.valuePattern().isEmpty())) {
            return oneOfError(method, generated, owner, "creator @OneOf cannot be combined with a value codec: " + name);
        }
        return validateOneOf(argType, onParameter != null ? onParameter : onMember, false, method, generated);
    }

    private boolean sameOneOf(OneOf left, OneOf right) {
        if (left.scope() != right.scope() || left.onNoMatch() != right.onNoMatch()
                || !left.discriminatorKey().equals(right.discriminatorKey())
                || !left.discriminatorPath().equals(right.discriminatorPath())
                || left.cases().length != right.cases().length) return false;
        for (int i = 0; i < left.cases().length; i++) {
            OneOfCase a = left.cases()[i];
            OneOfCase b = right.cases()[i];
            TypeMirror aType = oneOfCaseType(a);
            TypeMirror bType = oneOfCaseType(b);
            if (aType == null || bType == null || !context.types.isSameErasure(aType, bType)
                    || !Arrays.equals(a.when(), b.when())) return false;
        }
        return true;
    }

    /** Runtime metadata resolves and validates the effective annotation for this argument. */
    private BindingValue compileCreatorOneOf(BindingValue owner, TypeMirror argType,
                                              OneOf annotation, int index,
                                              ExecutableElement method, GeneratedClass generated) {
        TypeMirror type = context.types.concrete(argType);
        if (!validateOneOf(type, annotation, false, method, generated)) return null;
        BindingValue result = new BindingValue(owner.direction(), type, BindingValue.Kind.ONE_OF,
                false);
        names.primaryHelper(result, helperSuggestion(owner.direction(), type));
        result.oneOfCreator(context.typeUtils.erasure(owner.type()).toString(), index);
        if (!compileOneOfRead(result, annotation, method, generated)) return null;
        helpers.add(result);
        return result;
    }

    /** Constructor parameters first, then settable properties buffered until creation. */
    private boolean compileCreatorPojo(BindingValue value, CreatorPlan creator,
                                       ExecutableElement method, GeneratedClass generated) {
        List<? extends VariableElement> args = creator.executable().getParameters();
        Map<String, Property> properties = context.properties.resolveForBinding(value.type());
        List<BindingProperty> compiled = new ArrayList<>();
        Map<String, String> claimed = new LinkedHashMap<>();
        Map<String, Boolean> consumed = new LinkedHashMap<>();

        for (int i = 0; i < args.size(); i++) {
            VariableElement arg = args.get(i);
            NodeProperty annotation = arg.getAnnotation(NodeProperty.class);
            String name = context.annotations.propertyName(arg, arg.getSimpleName().toString());
            String[] aliases = context.annotations.propertyAliases(arg);
            if (name.isEmpty() || name.matches("arg[0-9]+")
                    && context.annotations.explicitPropertyName(arg) == null) {
                error(method, generated, "Missing creator parameter name for " + value.type()
                        + " argument " + i + "; use @NodeProperty or @JsonProperty");
                return false;
            }
            if (!claimCreatorNames(value, method, generated, claimed, name, aliases)) return false;
            if (!validateCreatorOneOf(value.type(), arg, name, creator.parameterTypes().get(i),
                    method, generated)) return false;
            OneOf override = creatorOneOf(value.type(), arg, name);
            BindingValue child = override == null
                    ? compileValue(value.direction(), creator.parameterTypes().get(i),
                            method, generated,
                            annotation == null || NodeProperty.VALUE_FORMAT_UNSET.equals(annotation.valueFormat())
                                    ? null : annotation.valueFormat(),
                            annotation == null || annotation.valuePattern().isEmpty()
                                    ? null : annotation.valuePattern())
                    : compileCreatorOneOf(value, creator.parameterTypes().get(i), override,
                            i, method, generated);
            if (child == null) return false;
            compiled.add(new BindingProperty(name, aliases, child, i, args.size()));
            consumed.put(name, true);
        }

        int pending = 0;
        for (Property property : properties.values()) {
            if (consumed.containsKey(property.name()) || property.write() == null) continue;
            if (!checkBindingAccess(property, property.write(), value.type(),
                    value.direction(), method, generated)) return false;
            NodeProperty getter = property.read() == null ? null
                    : property.read().member().getAnnotation(NodeProperty.class);
            NodeProperty setter = property.write().member().getAnnotation(NodeProperty.class);
            boolean memberOneOf = hasMemberOneOf(property.read()) || hasMemberOneOf(property.write());
            String[] aliases = property.aliases();
            if (!claimCreatorNames(value, method, generated, claimed, property.name(), aliases)) return false;
            if (conflictingCodecOptions(getter, setter)) {
                error(method, generated, "Conflicting @NodeProperty valueFormat/valuePattern on "
                        + value.type() + "." + property.name());
                return false;
            }
            BindingValue child = memberOneOf
                    ? compileMemberOneOf(value, property.name(), property.write().type(),
                            memberOneOf(property.read()) != null ? memberOneOf(property.read())
                                    : memberOneOf(property.write()), method, generated)
                    : compileValue(value.direction(), property.write().type(),
                            method, generated, property.valueFormat(),
                            property.valuePattern());
            if (child == null) return false;
            compiled.add(new BindingProperty(property.name(), aliases,
                    property.write(), child, pending++));
        }

        value.creator(creator);
        value.properties(compiled);
        return true;
    }

    private boolean claimCreatorNames(BindingValue value, ExecutableElement method,
                                      GeneratedClass generated, Map<String, String> claimed,
                                      String name, String[] aliases) {
        for (String key : recordNames(name, aliases)) {
            if (key.isEmpty()) {
                error(method, generated, "Empty creator property name/alias on " + value.type());
                return false;
            }
            String previous = claimed.putIfAbsent(key, name);
            if (previous != null) {
                error(method, generated, "Duplicate compiled property name '" + key
                        + "' for " + previous + " and " + name);
                return false;
            }
        }
        return true;
    }

    private static String[] recordNames(String name, String[] aliases) {
        String[] names = new String[aliases.length + 1];
        names[0] = name;
        System.arraycopy(aliases, 0, names, 1, aliases.length);
        return names;
    }

    private static boolean conflictingCodecOptions(NodeProperty getter, NodeProperty setter) {
        if (getter == null || setter == null) return false;
        String leftName = NodeProperty.VALUE_FORMAT_UNSET.equals(getter.valueFormat())
                ? null : getter.valueFormat();
        String rightName = NodeProperty.VALUE_FORMAT_UNSET.equals(setter.valueFormat())
                ? null : setter.valueFormat();
        if (leftName != null && rightName != null && !leftName.equals(rightName)) return true;
        String leftPattern = getter.valuePattern().isEmpty() ? null : getter.valuePattern();
        String rightPattern = setter.valuePattern().isEmpty() ? null : setter.valuePattern();
        return leftPattern != null && rightPattern != null && !leftPattern.equals(rightPattern);
    }

    private boolean hasMemberOneOf(PropertyAccess access) {
        return memberOneOf(access) != null;
    }

    private boolean compileElement(BindingValue value, ExecutableElement method,
                                   GeneratedClass generated) {
        TypeMirror elementType;

        if (value.kind() == BindingValue.Kind.LIST) {
            elementType = value.direction() == BindingPlan.Direction.READ_FROM
                    ? context.types.listWriteElementType(value.type())
                    : context.types.listReadElementType(value.type());
        } else {
            elementType = value.direction() == BindingPlan.Direction.READ_FROM
                    ? context.types.setWriteElementType(value.type())
                    : context.types.setReadElementType(value.type());
        }

        BindingValue elementValue = compileValue(value.direction(), elementType, method, generated);

        if (elementValue == null) return false;

        value.elementValue(elementValue);
        return true;
    }

    private boolean compileMap(BindingValue value, ExecutableElement method,
                               GeneratedClass generated) {
        TypeMirror mapValueType = value.direction() == BindingPlan.Direction.READ_FROM
                ? context.types.mapWriteValueType(value.type())
                : context.types.mapReadValueType(value.type());
        BindingValue mapValue = compileValue(value.direction(), mapValueType, method, generated);

        if (mapValue == null) return false;

        value.mapValue(mapValue);
        return true;
    }

    private boolean directList(BindingPlan.Direction direction, TypeMirror type) {
        if (direction == BindingPlan.Direction.READ_FROM) {
            TypeMirror elementType = context.types.listWriteElementType(type);
            return elementType != null && canAssignImplementation(arrayListType, type);
        }

        return context.types.listReadElementType(type) != null;
    }

    private boolean directSet(BindingPlan.Direction direction, TypeMirror type) {
        if (direction == BindingPlan.Direction.READ_FROM) {
            TypeMirror elementType = context.types.setWriteElementType(type);
            return elementType != null && canAssignImplementation(linkedHashSetType, type);
        }

        return context.types.setReadElementType(type) != null;
    }

    private boolean directMap(BindingPlan.Direction direction, TypeMirror type) {
        if (direction == BindingPlan.Direction.READ_FROM) {
            TypeMirror keyType = context.types.mapWriteKeyType(type);
            TypeMirror valueType = context.types.mapWriteValueType(type);
            return keyType != null && valueType != null &&
                    context.typeUtils.isAssignable(stringType, keyType) &&
                    canAssignImplementation(linkedHashMapType, type);
        }

        TypeMirror keyType = context.types.mapReadKeyType(type);
        TypeMirror valueType = context.types.mapReadValueType(type);
        return keyType != null && valueType != null &&
                context.types.isSameErasure(keyType, stringType);
    }

    private boolean canAssignImplementation(TypeMirror implementation, TypeMirror target) {
        return context.typeUtils.isAssignable(context.typeUtils.erasure(implementation),
                context.typeUtils.erasure(target));
    }

    private BindingValue.Kind unsupported(ExecutableElement method, GeneratedClass generated,
                                          TypeMirror type, String reason) {
        error(method, generated, "Cannot generate direct " +
                "binding for " + type + ": " + reason);

        return null;
    }

    private void error(ExecutableElement method, GeneratedClass generated, String message) {
        context.error(method, message);
        generated.invalidate();
    }

    private String helperSuggestion(BindingPlan.Direction direction, TypeMirror type) {
        return (direction == BindingPlan.Direction.READ_FROM ? "read" : "write") + NameHints.type(type);
    }

    private TypeMirror requiredType(String name) {
        TypeElement element = context.elements.getTypeElement(name);

        if (element == null) throw new IllegalStateException("Required type is not available: " + name);

        return element.asType();
    }

    static final class CompiledMethod {

        private final BindingPlan plan;
        private final BindingValue value;

        CompiledMethod(BindingPlan plan, BindingValue value) {
            this.plan = plan;
            this.value = value;
        }

        BindingPlan plan() {
            return plan;
        }

        BindingValue value() {
            return value;
        }
    }
}
