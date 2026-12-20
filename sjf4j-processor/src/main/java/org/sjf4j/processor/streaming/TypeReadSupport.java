package org.sjf4j.processor.streaming;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeWriteEmitter;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.creator.CreatorEmitter;
import org.sjf4j.processor.type.OneOfEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;

import javax.lang.model.type.TypeMirror;

/** Shared object construction and buffered OneOf replay emission, independent of the physical parser. */
public final class TypeReadSupport {

    private final CompilationContext context;
    private final TypeNames names;
    private final String readConfig;
    private final boolean allowUnknownProperties;
    private final boolean allowNullProperties;

    public TypeReadSupport(CompilationContext context, TypeNames names, boolean exactNumbers) {
        this(context, names, true, true, exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "org.sjf4j.NodeConfig.DEFAULT");
    }

    public TypeReadSupport(CompilationContext context, TypeNames names,
                           boolean allowUnknownProperties, boolean allowNullProperties, String readConfig) {
        this.context = context;
        this.names = names;
        this.allowUnknownProperties = allowUnknownProperties;
        this.allowNullProperties = allowNullProperties;
        this.readConfig = readConfig;
    }

    /** Shared property assignment used by both Portable and Native POJO readers. */
    public void emitPropertyReadExpression(JavaWriter out, TypeProperty property,
                                           String owner, String expression) {
        int index = property.creatorIndex();
        if (index < 0) {
            int pending = property.pendingIndex();
            if (pending >= 0) {
                out.line(names.creatorLocal(property) + " = " + expression + ";");
                out.line(names.pendingFlag(property) + " = true;");
            } else {
                out.line(NodeWriteEmitter.property(property.access(), owner, expression) + ";");
            }
            return;
        }
        boolean wide = property.creatorCount() > 64;
        String flag = wide ? "seen[" + index + "]" : "seen";
        String condition = wide ? flag : "(seen & (1L << " + index + ")) != 0L";
        out.beginBlock("if (" + condition + ")");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("duplicate creator argument assignment for '" + property.name() + "'")
                + ");");
        out.endBlock();
        out.line(wide ? flag + " = true;" : "seen |= (1L << " + index + ");");
        out.line(names.creatorLocal(property) + " = " + expression + ";");
    }

    public void emitOneOfPrefixReplay(JavaWriter out, TypePlan subtype) {
        out.beginBlock("for (int prefixIndex = 0; prefixIndex < prefixSize; prefixIndex++)");
        out.line("Object prefixRaw = prefixValues[prefixIndex];");
        out.beginBlock("switch (prefixNames[prefixIndex])");
        for (TypeProperty property : subtype.properties()) {
            out.line("case " + JavaWriter.stringLiteral(property.name()) + ":");
            for (String alias : property.aliases()) {
                out.line("case " + JavaWriter.stringLiteral(alias) + ":");
            }
            out.indent();
            out.beginBlock("");
            if (!allowNullProperties) {
                out.beginBlock("if (prefixRaw == null)");
                out.line(nullPropertyFailure(property));
                out.endBlock();
            }
            emitPropertyReadExpression(out, property, "value",
                    readRawValue(out, property.value(), "prefixRaw"));
            out.endBlock();
            out.line("break;");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        if (allowUnknownProperties || (subtype.kind() == TypePlan.Kind.JOJO && subtype.readDynamic())
                || emitUnknownPropertyCheck(out, subtype, "prefixNames[prefixIndex]")) {
            out.line("break;");
        }
        out.dedent();
        out.endBlock();
        out.endBlock();
    }

    public static String nullPropertyFailure(TypeProperty property) {
        return "throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("null property '" + property.name() + "'") + ");";
    }

    /** Emits rejection for unmapped names, returning whether ignored names can fall through. */
    public static boolean emitUnknownPropertyCheck(JavaWriter out, TypePlan value, String name) {
        StringBuilder condition = new StringBuilder();
        for (String ignored : value.ignoredNames()) {
            if (condition.length() != 0) condition.append(" && ");
            condition.append("!").append(JavaWriter.stringLiteral(ignored)).append(".equals(").append(name).append(")");
        }
        if (condition.length() != 0) out.beginBlock("if (" + condition + ")");
        out.line("throw new org.sjf4j.exception.BindingException(\"unknown property '\" + " + name + " + \"'\");");
        if (condition.length() != 0) out.endBlock();
        return condition.length() != 0;
    }

    public void emitDuplicateOneOfCheck(JavaWriter out, String discriminator, String name) {
        if (discriminator == null) return;
        out.beginBlock("if (" + JavaWriter.stringLiteral(discriminator) + ".equals(" + name + "))");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("duplicate oneOf discriminator key '" + discriminator + "'")
                + ");");
        out.endBlock();
    }

    public static String primitiveDefault(TypePlan value) {
        switch (value.kind()) {
            case BOOLEAN: return "false";
            case LONG: return "0L";
            case FLOAT: return "0f";
            case DOUBLE: return "0d";
            default: return "0";
        }
    }

    public String readRawValue(JavaWriter out, TypePlan value, String raw) {
        String numeric = "org.sjf4j.util.Numbers.";
        String decoded = null;
        switch (value.kind()) {
            case STRING: return "(String) " + raw;
            case BOOLEAN: return "(Boolean) " + raw;
            case NUMBER: return "(Number) " + raw;
            case BYTE: decoded = numeric + "toByte((Number) " + raw + ")"; break;
            case SHORT: decoded = numeric + "toShort((Number) " + raw + ")"; break;
            case INT: decoded = numeric + "toInt((Number) " + raw + ")"; break;
            case LONG: decoded = numeric + "toLong((Number) " + raw + ")"; break;
            case FLOAT: decoded = numeric + "toFloat((Number) " + raw + ")"; break;
            case DOUBLE: decoded = numeric + "toDouble((Number) " + raw + ")"; break;
            case BIG_INTEGER: decoded = numeric + "toBigInteger((Number) " + raw + ")"; break;
            case BIG_DECIMAL: decoded = numeric + "toBigDecimal((Number) " + raw + ")"; break;
            case OPTIONAL:
                String optionalValue = readRawValue(out, value.elementValue(), raw);
                return "(" + raw + " == null ? " + OptionalEmitter.empty(value.optionalKind())
                        + " : " + OptionalEmitter.wrap(value.optionalKind(), optionalValue,
                        value.optionalKind() != CompiledNodeKind.OPTIONAL) + ")";
            case VALUE_CODEC:
                String codec = names.field(value, "valueInfo",
                        TypeNames.lowerType(value.type()) + "ValueInfo");
                if (value.valueFormat() == null && value.valuePattern() == null
                        && context.metadata.stableCodecRawType(value.type(), null) == null) {
                    String set = names.field(value, "valueSet",
                            TypeNames.lowerType(value.type()) + "ValueSet");
                    out.line("org.sjf4j.value.ValueInfo prefixCodec = " + raw + " != null && "
                            + set + ".multiples ? " + set
                            + ".selectForRead(org.sjf4j.JsonType.of(" + raw + "), null) : " + codec + ";");
                    codec = "prefixCodec";
                }
                return "(" + value.type() + ") " + codec + ".rawToValue("
                        + raw + " instanceof Number && Number.class.isAssignableFrom(" + codec + ".rawClazz)"
                        + " ? " + numeric + "to((Number) " + raw + ", " + codec + ".rawClazz)"
                        + " : " + raw + ")";
            case ONE_OF:
                if (value.oneOfOwner() != null) {
                    return "(" + raw + " == null ? null : (" + value.type()
                            + ") org.sjf4j.binding.OneOfIO.convertRawOneOf("
                            + raw + ", " + OneOfEmitter.infoSource(context, value)
                            + ", " + readConfig() + "))";
                }
                break;
            case RUNTIME:
                if (context.types.isObject(value.type())) return raw;
                break;
            default:
                break;
        }
        if (decoded != null) {
            return value.primitive() ? decoded : "(" + raw + " == null ? null : " + decoded + ")";
        }
        TypeMirror erased = context.typeUtils.erasure(value.type());
        if (context.typeUtils.isSameType(value.type(), erased)) {
            return "(" + value.type() + ") org.sjf4j.node.NodeMapper.convert("
                    + raw + ", " + erased + ".class, false, " + readConfig() + ")";
        }
        out.line("@SuppressWarnings(\"unchecked\")");
        out.line(value.type() + " prefixValue = (" + value.type()
                + ") org.sjf4j.node.NodeMapper.convert(" + raw
                + ", new org.sjf4j.TypeReference<" + value.type() + ">() {}.getType(), false, "
                + readConfig() + ");");
        return "prefixValue";
    }

    public String[] emitCreatorLocals(JavaWriter out, TypePlan value, String consumedDiscriminator) {
        names.prepareCreatorLocals(value);
        int argCount = value.creator().parameterTypes().size();
        String[] argumentNames = new String[argCount];
        for (TypeProperty property : value.properties()) {
            if (property.creatorIndex() >= 0) {
                String local = names.creatorLocal(property);
                argumentNames[property.creatorIndex()] = local;
                out.line(property.value().type() + " " + local + " = "
                        + (property.value().primitive() ? primitiveDefault(property.value()) : "null") + ";");
            } else if (property.pendingIndex() >= 0) {
                out.line(property.value().type() + " " + names.creatorLocal(property) + " = "
                        + (property.value().primitive() ? primitiveDefault(property.value()) : "null") + ";");
                out.line("boolean " + names.pendingFlag(property) + " = false;");
            }
        }
        if (argCount != 0) {
            out.line(argCount <= 64 ? "long seen = 0L;"
                    : "boolean[] seen = new boolean[" + argCount + "];");
        }
        if (consumedDiscriminator != null) {
            for (TypeProperty property : value.properties()) {
                int index = property.creatorIndex();
                if (index < 0) continue;
                boolean matches = consumedDiscriminator.equals(property.name());
                if (!matches) {
                    for (String alias : property.aliases()) {
                        if (consumedDiscriminator.equals(alias)) {
                            matches = true;
                            break;
                        }
                    }
                }
                if (!matches) continue;
                if (property.value().kind() != TypePlan.Kind.STRING) {
                    throw new AssertionError("Compiled discriminator creator argument must be String");
                }
                out.line(names.creatorLocal(property) + " = String.valueOf(discriminator);");
                out.line(argCount <= 64 ? "seen |= (1L << " + index + ");"
                        : "seen[" + index + "] = true;");
            }
            emitOneOfPrefixReplay(out, value);
        }

        return argumentNames;
    }

    public void emitCreatorResult(JavaWriter out, TypePlan value, String[] argumentNames) {
        String creation = CreatorEmitter.expression(value.creator(), java.util.Arrays.asList(argumentNames), false);
        if (value.properties().stream().noneMatch(property -> property.pendingIndex() >= 0)) {
            out.line("return " + creation + ";");
            return;
        }
        out.line(value.type() + " value = " + creation + ";");
        for (TypeProperty property : value.properties()) {
            if (property.pendingIndex() < 0) continue;
            out.beginBlock("if (" + names.pendingFlag(property) + ")");
            out.line(NodeWriteEmitter.property(property.access(), "value", names.creatorLocal(property)) + ";");
            out.endBlock();
        }
        out.line("return value;");
    }

    private String readConfig() {
        return readConfig;
    }
}
