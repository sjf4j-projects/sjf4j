package org.sjf4j.processor.discovery;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.schema.Ecma262RegexEngine;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

/** Resolves the single engine declared on a compiled interface or its superinterfaces. */
public final class RegexEngineResolver {
    private RegexEngineResolver() {}

    public static final String PATH_DEFAULT = "org.sjf4j.regex.RegexEngine.DEFAULT";
    public static final String SCHEMA_DEFAULT = "org.sjf4j.schema.Ecma262RegexEngine.DEFAULT";

    /** Resolves a Java field reference without loading or initializing user classes. */
    public static String resolve(CompilationContext context, TypeElement owner, String defaultEngine) {
        TypeElement engine = context.elements.getTypeElement(RegexEngine.class.getName());
        Element selected = null;
        for (TypeElement holder : context.extensionInterfaces) {
            for (Element member : holder.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD ||
                        !member.getModifiers().contains(Modifier.STATIC) ||
                        !context.typeUtils.isAssignable(member.asType(), engine.asType())) continue;
                if (selected != null) {
                    context.error(member, "multiple RegexEngine fields on " + owner.getQualifiedName());
                    return null;
                }
                selected = member;
            }
        }
        return selected == null ? defaultEngine
                : ((TypeElement) selected.getEnclosingElement()).getQualifiedName() + "." + selected.getSimpleName();
    }

    // Custom engines are unavailable to APT. Parse metadata without compiling
    // through a different engine; actual compilation occurs in generated code.
    private static final Regex METADATA_REGEX = new Regex() {
        @Override public boolean matches(String input) { throw new UnsupportedOperationException(); }
        @Override public boolean find(String input) { throw new UnsupportedOperationException(); }
    };

    public static RegexEngine parsingEngine(String reference) {
        if (PATH_DEFAULT.equals(reference)) return RegexEngine.DEFAULT;
        if (SCHEMA_DEFAULT.equals(reference)) return Ecma262RegexEngine.DEFAULT;
        return (expression, flags) -> METADATA_REGEX;
    }
}
