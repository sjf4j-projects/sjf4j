package org.sjf4j.annotation.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface for compile-time JSON path implementation generation.
 *
 * <p>Abstract methods in the interface are implemented by the SJF4J annotation
 * processor when they are annotated with one path operation annotation such as
 * {@link GetByPath}, {@link FindByPath}, {@link PutByPath},
 * {@link PutIfParentPresentByPath}, {@link EnsurePutByPath}, or
 * {@link EnsurePutIfAbsentByPath}. Default methods remain inherited by the
 * generated implementation; static interface methods stay on the interface.
 * Neither kind needs a generated implementation. The annotated interface and
 * generated methods cannot declare type parameters.</p>
 *
 * <p>The generated class is named after the interface with the {@code _Impl}
 * suffix. Runtime instantiation is done through
 * {@code org.sjf4j.CompiledInstances.create(...)}.</p>
 *
 * <pre>{@code
 * @CompiledNavigator
 * interface UserPaths {
 *     @GetByPath("$.profile.name")
 *     String name(User user);
 *
 *     @PutByPath("$.tags[{idx}]")
 *     String tag(User user, int idx, String value);
 * }
 * }</pre>
 *
 * <p>Declare a single {@link org.sjf4j.regex.RegexEngine} field on the
 * interface or a superinterface to configure all regex predicates, including runtime fallback.
 * With no such field, the guarded {@link org.sjf4j.regex.RegexEngine#DEFAULT}
 * engine is used. Explicitly select {@code RegexEngine.JDK_ENGINE} to disable
 * the guard. Multiple declarations are
 * rejected during compilation.</p>
 *
 * <p>This annotation is retained only in source because it is consumed by the
 * annotation processor.</p>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface CompiledNavigator {
    /** Structured format for serialized input navigation only, not node navigation. */
    Format format() default Format.JSON;

    /** Backend for serialized input navigation, resolved against the selected format. */
    Backend backend() default Backend.AUTO;

    /**
     * Scan the entire serialized document instead of stopping when the query
     * is decided. Both modes select the first occurrence of named members in
     * the streaming prefix; materialized subtrees follow raw OBNT semantics.
     * Full scanning checks document termination; the default does not check
     * unconsumed suffixes. Both may read ahead from caller-owned inputs.
     * Does not affect node navigation.
     */
    boolean fullScan() default false;

    /**
     * Allows serialized input navigation to materialize a subtree for selectors
     * that cannot be executed directly by streaming. For node Find, also allows
     * unsupported predicates to use a cached runtime FilterExpr.
     */
    boolean fallback() default false;
}
