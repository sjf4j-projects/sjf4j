package org.sjf4j.annotation.binding;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface whose structural binding operations are generated at
 * compile time.
 *
 * <p>The format, backend, and binding policies are fixed for one generated binder interface.
 * Binding operations are declared with {@link Read} and {@link Write}.
 * Each abstract method must have exactly one of these annotations.
 * Binding failures, including I/O errors, are reported as unchecked
 * {@link org.sjf4j.exception.BindingException}. The interface itself cannot be
 * generic; inherited abstract methods must resolve to concrete types.</p>
 *
 * <pre>{@code
 * @CompiledBinder
 * interface UserJson {
 *     @Read User read(String json);
 *     @Write String write(User user);
 * }
 * }</pre>
 *
 * <p>Generated implementations have the {@code _Impl} suffix and can be
 * created through {@link org.sjf4j.CompiledInstances#create(Class)}.
 * A concrete backend Binder can still be injected using
 * {@code CompiledInstances.create(UserJson.class, jackson2Binder)} to customize
 * native parser and generator settings, not compiled binding semantics.</p>
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface CompiledBinder {

    /**
     * Structured format handled by this binder.
     */
    Format format() default Format.JSON;

    /**
     * Backend used by generated code.
     *
     * <p>For JSON, {@link Backend#AUTO} prefers Jackson 3, Jackson 2,
     * Gson, Fastjson2, JSON-P, then the built-in simple backend, selecting the
     * first usable backend visible on the compilation classpath.</p>
     */
    Backend backend() default Backend.AUTO;

    /** Compile-time read and write implementation policy; does not change binding semantics. */
    Implementation implementation() default Implementation.NATIVE_FIRST;

    /**
     * Whether generated writes include null-valued object members, including runtime fallback.
     * Null array elements and root nulls are always written.
     */
    boolean includeNulls() default true;

    /** Preserve generic decimal and exponent literals as BigDecimal in all reads, including runtime fallback. */
    boolean exactNumbers() default false;

    /** Allow unmapped input properties not retained as dynamic members. */
    boolean allowUnknownProperties() default true;

    /** Allow explicit null for declared input properties, independent of missing properties. */
    boolean allowNullProperties() default true;

}
