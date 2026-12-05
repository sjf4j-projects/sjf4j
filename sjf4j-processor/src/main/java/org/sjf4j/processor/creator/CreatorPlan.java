package org.sjf4j.processor.creator;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Compile-time Java object construction metadata, independent of the source
 * supplying constructor arguments (JSON, Java objects, or JDBC columns).
 */
public final class CreatorPlan {

    public enum Kind {
        NO_ARGS,
        CONSTRUCTOR,
        FACTORY
    }

    private final Kind kind;
    private final TypeMirror targetType;
    private final ExecutableElement executable;
    private final List<? extends TypeMirror> parameterTypes;

    private CreatorPlan(Kind kind, TypeMirror targetType,
                        ExecutableElement executable, List<? extends TypeMirror> parameterTypes) {
        this.kind = kind;
        this.targetType = targetType;
        this.executable = executable;
        this.parameterTypes = parameterTypes == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<TypeMirror>(parameterTypes));
    }

    public static CreatorPlan noArgs(TypeMirror targetType, ExecutableElement constructor) {
        return new CreatorPlan(Kind.NO_ARGS, targetType, constructor, null);
    }

    public static CreatorPlan constructor(TypeMirror targetType,
                                          ExecutableElement constructor, List<? extends TypeMirror> parameterTypes) {
        return new CreatorPlan(Kind.CONSTRUCTOR, targetType, constructor, parameterTypes);
    }

    public static CreatorPlan factory(TypeMirror targetType,
                                            ExecutableElement factory, List<? extends TypeMirror> parameterTypes) {
        return new CreatorPlan(Kind.FACTORY, targetType, factory, parameterTypes);
    }

    public Kind kind() {
        return kind;
    }

    public TypeMirror targetType() {
        return targetType;
    }

    public ExecutableElement executable() {
        return executable;
    }

    public List<? extends TypeMirror> parameterTypes() {
        return parameterTypes;
    }
}
