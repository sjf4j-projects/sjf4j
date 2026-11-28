package org.sjf4j.processor.discovery;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

/** Resolves the single engine declared directly on a compiled interface. */
public final class RegexEngineResolver {
    private RegexEngineResolver() {}

    private static final String DEFAULT_ENGINE = "org.sjf4j.regex.RegexEngine.JDK_ENGINE";

    /** Resolves a Java field reference without loading or initializing user classes. */
    public static String resolve(CompilationContext context, TypeElement owner) {
        TypeElement engine = context.elements.getTypeElement(RegexEngine.class.getName());
        Element selected = null;
        for (Element member : owner.getEnclosedElements()) {
            if (member.getKind() != ElementKind.FIELD ||
                    !member.getModifiers().contains(Modifier.STATIC) ||
                    !context.typeUtils.isAssignable(member.asType(), engine.asType())) continue;
            if (selected != null) {
                context.error(member, "multiple RegexEngine fields on " + owner.getQualifiedName());
                return null;
            }
            selected = member;
        }
        return selected == null ? DEFAULT_ENGINE
                : owner.getQualifiedName() + "." + selected.getSimpleName();
    }

    // Custom engines are unavailable to APT. Parse metadata without compiling
    // through a different engine; actual compilation occurs in generated code.
    private static final Regex METADATA_REGEX = new Regex() {
        @Override public boolean matches(String input) { throw new UnsupportedOperationException(); }
        @Override public boolean find(String input) { throw new UnsupportedOperationException(); }
    };

    public static RegexEngine parsingEngine(String reference) {
        return DEFAULT_ENGINE.equals(reference) ? RegexEngine.JDK_ENGINE
                : (expression, flags) -> METADATA_REGEX;
    }
}
