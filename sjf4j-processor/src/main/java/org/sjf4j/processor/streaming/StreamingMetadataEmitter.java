package org.sjf4j.processor.streaming;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;
import org.sjf4j.processor.type.OneOfEmitter;

/** Registers reusable name matchers, codecs and runtime OneOf metadata for streaming type helpers. */
public final class StreamingMetadataEmitter {
    private final CompilationContext context;
    private final TypeNames names;

    public StreamingMetadataEmitter(CompilationContext context, TypeNames names) {
        this.context = context;
        this.names = names;
    }

    /** Prepared name metadata for known members. Dynamic maps do not need a matcher. */
    public void registerObjectMatcher(GeneratedClass generated, TypePlan value) {
        if (value.properties().isEmpty()) return;
        StringBuilder namesSource = new StringBuilder("new String[]{");
        StringBuilder aliasesSource = new StringBuilder("new String[][]{");
        boolean hasAliases = false;
        for (TypeProperty property : value.properties()) {
            if (namesSource.length() > "new String[]{".length()) {
                namesSource.append(", ");
                aliasesSource.append(", ");
            }
            namesSource.append(JavaWriter.stringLiteral(property.name()));
            aliasesSource.append('{');
            String[] aliases = property.aliases();
            if (aliases.length != 0) hasAliases = true;
            for (int i = 0; i < aliases.length; i++) {
                if (i != 0) aliasesSource.append(", ");
                aliasesSource.append(JavaWriter.stringLiteral(aliases[i]));
            }
            aliasesSource.append('}');
        }
        namesSource.append('}');
        aliasesSource.append('}');
        registerMatcher(generated, value, false, namesSource.toString(),
                hasAliases ? aliasesSource.toString() : "null");
    }

    public void registerDiscriminatorMatcher(GeneratedClass generated, TypePlan value) {
        registerMatcher(generated, value, true,
                "new String[]{" + JavaWriter.stringLiteral(value.oneOfKey()) + "}", "null");
    }

    private String matcherField(TypePlan value, boolean discriminator) {
        return names.field(value, discriminator ? "portableDiscriminator" : "portableMatcher",
                TypeNames.fieldType(value.type()) + (discriminator ? "_DISCRIMINATOR_MATCHER" : "_NAME_MATCHER"));
    }

    private String matcherInit(TypePlan value, boolean discriminator) {
        return names.helper(value, discriminator ? "initPortableDiscriminator" : "initPortableMatcher",
                "init" + TypeNames.simpleType(value.type())
                        + (discriminator ? "DiscriminatorMatcher" : "NameMatcher"));
    }

    private void registerMatcher(GeneratedClass generated, TypePlan value, boolean discriminator,
                                 String namesSource, String aliasesSource) {
        String field = matcherField(value, discriminator);
        String init = matcherInit(value, discriminator);
        String type = "org.sjf4j.binding.NameMatcher";
        generated.addHelper(field, out -> out.line("private volatile " + type + " " + field + ";"));
        generated.addHelper(init, out -> {
            out.beginBlock("private synchronized " + type + " " + init
                    + "(org.sjf4j.binding.StreamingParser parser)");
            out.beginBlock("if (this." + field + " == null)");
            out.line("this." + field + " = parser.createNameMatcher(" + namesSource + ", " + aliasesSource + ");");
            out.endBlock();
            out.line("return this." + field + ";");
            out.endBlock();
        });
    }

    /** Load once before traversal; only first use enters the synchronized initializer. */
    public void emitMatcherLocal(JavaWriter out, TypePlan value, boolean discriminator) {
        out.line("org.sjf4j.binding.NameMatcher nameMatcher = this." + matcherField(value, discriminator) + ";");
        out.beginBlock("if (nameMatcher == null)");
        out.line("nameMatcher = " + matcherInit(value, discriminator) + "(parser);");
        out.endBlock();
    }

    public void emitOneOfReadMetadata(TypePlan value, GeneratedClass generated) {
        String info = names.field(value, "oneOfInfo",
                TypeNames.fieldType(value.type()) + "_ONE_OF_INFO");
        generated.addField(out -> out.line(
                "private static final org.sjf4j.meta.OneOfInfo " + info
                        + " = " + OneOfEmitter.infoSource(context, value) + ";"));
    }

    public void emitCodecMetadata(TypePlan value, GeneratedClass generated) {
        ValueCodecMetadata selected = context.metadata.valueCodec(value.type(),
                value.valuePattern() == null ? value.valueFormat() : null);
        if (selected != null) {
            emitDeclaredCodecMetadata(value, selected, generated);
            return;
        }
        if (context.annotations.hasNodeValue(value.type()) && value.valuePattern() == null
                && (value.valueFormat() == null || value.valueFormat().isEmpty())) {
            emitAnnotatedCodecMetadata(value, generated);
            return;
        }
        // Explicit runtime-only formats retain runtime metadata resolution.
        // Unconstrained reads select a Codec according to the incoming JSON type.
        // Explicit valueFormat and valuePattern remain strict.
        boolean autoRead = value.direction() == TypePlan.Direction.READ_FROM
                && value.valueFormat() == null && value.valuePattern() == null;
        if (autoRead) {
            String set = names.field(value, "valueSet",
                    TypeNames.lowerType(value.type()) + "ValueSet");
            generated.addField(out -> out.line("private final org.sjf4j.value.ValueSet " + set + ";"));
            generated.addConstructorInitializer(out -> out.line(
                    "this." + set + " = org.sjf4j.meta.TypeRegistry.registerTypeInfo("
                            + value.type() + ".class).valueSet;"));
        }
        String info = names.field(value, "valueInfo",
                TypeNames.lowerType(value.type()) + "ValueInfo");
        generated.addField(out -> out.line(
                "private final org.sjf4j.value.ValueInfo " + info + ";"));
        if (autoRead) {
            generated.addConstructorInitializer(out -> out.line(
                    "this." + info + " = this."
                            + names.field(value, "valueSet", TypeNames.lowerType(value.type()) + "ValueSet")
                            + ".selectForRead(this."
                            + names.field(value, "valueSet", TypeNames.lowerType(value.type()) + "ValueSet")
                            + ".defaultInfo.rawJsonType, "
                            + "null);"));
        } else {
            generated.addConstructorInitializer(out -> out.line(
                    "this." + info + " = "
                            + "org.sjf4j.meta.TypeRegistry.requireRegisteredValueInfo("
                            + value.type() + ".class, "
                            + (value.valueFormat() == null
                                    ? "null"
                                    : JavaWriter.stringLiteral(value.valueFormat()))
                            + ", "
                            + (value.valuePattern() == null ? "null"
                                    : JavaWriter.stringLiteral(value.valuePattern()))
                            + ");"));
        }
    }

    private void emitAnnotatedCodecMetadata(TypePlan value, GeneratedClass generated) {
        String info = names.field(value, "valueInfo", TypeNames.lowerType(value.type()) + "ValueInfo");
        generated.addField(out -> out.line("private final org.sjf4j.value.ValueInfo " + info + ";"));
        generated.addConstructorInitializer(out -> out.line("this." + info
                + " = org.sjf4j.value.ValueRegistry.analyzeByAnnotation("
                + context.typeUtils.erasure(value.type()) + ".class);"));
        if (value.direction() == TypePlan.Direction.READ_FROM && value.valueFormat() == null) {
            String set = names.field(value, "valueSet", TypeNames.lowerType(value.type()) + "ValueSet");
            generated.addField(out -> out.line("private final org.sjf4j.value.ValueSet " + set + ";"));
            generated.addConstructorInitializer(out -> out.line("this." + set
                    + " = new org.sjf4j.value.ValueSet(this." + info + ");"));
        }
    }

    /** Keep the existing streaming execution path, but initialize its metadata
     * from the selected interface fields rather than TypeRegistry. */
    private void emitDeclaredCodecMetadata(TypePlan value, ValueCodecMetadata selected,
                                           GeneratedClass generated) {
        String info = names.field(value, "valueInfo", TypeNames.lowerType(value.type()) + "ValueInfo");
        generated.addField(out -> out.line("private final org.sjf4j.value.ValueInfo " + info + ";"));
        boolean autoRead = value.direction() == TypePlan.Direction.READ_FROM
                && value.valueFormat() == null && value.valuePattern() == null;
        if (autoRead) {
            String set = names.field(value, "valueSet", TypeNames.lowerType(value.type()) + "ValueSet");
            generated.addField(out -> out.line("private final org.sjf4j.value.ValueSet " + set + ";"));
            String expression = "new org.sjf4j.value.ValueSet(" + codecInfo(value, selected, null) + ")";
            for (ValueCodecMetadata codec : context.metadata.valueCodecs(value.type())) {
                if (codec == selected) continue;
                expression += ".append(" + codecInfo(value, codec, null) + ", false)";
            }
            String initializer = expression;
            generated.addConstructorInitializer(out -> {
                out.line("this." + set + " = " + initializer + ";");
                out.line("this." + info + " = this." + set + ".defaultInfo;");
            });
        } else {
            String initializer = codecInfo(value, selected, value.valuePattern());
            generated.addConstructorInitializer(out -> out.line("this." + info + " = " + initializer + ";"));
        }
    }

    private String codecInfo(TypePlan value, ValueCodecMetadata codec, String pattern) {
        String expression = "org.sjf4j.value.ValueInfo.ofCodec(" + JavaWriter.stringLiteral(codec.format)
                + ", " + codec.valueType + ".class, " + codec.rawType + ".class, "
                + codec.reference() + ")";
        if (pattern != null) expression += ".withPattern(" + JavaWriter.stringLiteral(pattern) + ")";
        if (!context.typeUtils.isSameType(context.typeUtils.erasure(value.type()),
                context.typeUtils.erasure(codec.valueType))) {
            expression = "new org.sjf4j.value.ValueInfo(" + context.typeUtils.erasure(value.type())
                    + ".class, " + expression + ")";
        }
        return expression;
    }

}
