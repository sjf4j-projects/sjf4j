package org.sjf4j.annotation.node;

import org.sjf4j.value.ValueCodec;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;


/**
 * Marks a type as a logical value node or a registry codec field.
 * <p>
 * In SJF4J's OBNT model, a {@code @NodeValue} type is a logical value node rather
 * than a POJO, JOJO, or JAJO. A {@link ValueCodec} or methods annotated with
 * {@link ValueToRaw} and {@link RawToValue} encode the domain instance to a raw
 * OBNT representation and decode that representation back to the instance. The
 * configured value binding owns its raw shape and is responsible for making it
 * suitable for the consuming binder or schema.
 * Null is handled by the framework without invoking the encoder or decoder.
 * Both conversion directions accept and return non-null values only.
 *
 * <p>If a value binding uses an object node representation, it should use
 * {@code Map<String, Object>}. Binding inputs and outputs are passed at the
 * binding boundary; SJF4J does not recursively bind or copy typed map values
 * such as {@code Map<String, SomePojo>} on behalf of the binding.
 *
 * <p>
 * Use this for domain-specific values such as IDs, wrappers, or small
 * immutable types that should serialize as one logical value node rather than a
 * POJO with declared properties.
 *
 * <p>On a {@code public static final ValueCodec<V, R>} field in a
 * compiled interface or its superinterface, this optional annotation declares a named
 * format or explicit default for {@code V}. Without it, the codec is a
 * default-format declaration. The empty format name denotes the default.
 * For runtime codec lookup, call
 * {@link org.sjf4j.value.ValueRegistry#register(ValueCodec, String, boolean)} with the codec and format during
 * application initialization, before type metadata is cached. Compile-time
 * discovery alone does not register codecs at runtime; generated JDBC mappers
 * can instead invoke discovered codec fields directly. The type-level
 * annotation uses conversion methods and does not require a codec field.
 */
@Inherited
@Target({ElementType.TYPE, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface NodeValue {
    /** Unique format name for an annotated codec field. */
    String format() default "";

    /** Designates this codec as the default output representation. */
    boolean defaultCodec() default false;
}
