package org.sjf4j.annotation.mapping;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures one {@link CompiledMapper} method.
 *
 * <p>Options are source-retained because they affect only generation of the
 * method currently being compiled. They are not inherited across already
 * compiled mapper interfaces. For target construction rules that can be
 * inherited across compiled mapper interfaces, use {@link MappingCreator}.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
public @interface MappingOptions {

    /**
     * An ordered list of candidate converter methods for this mapper method.
     *
     * <p>References use the form {@code "Mapper::method"}. Use
     * {@code "this::method"} for a method declared by the current mapper, or
     * the simple or qualified name of an imported mapper.
     * The methods are preferred candidates, not a whitelist or forced conversions. If a source value is already
     * assignable to the target type, it is assigned directly. Otherwise the
     * processor tries these references in array order before normal automatic
     * local/imported mapper lookup and built-in strict conversions. References
     * that exist but are incompatible with a given conversion point are skipped;
     * references that cannot be resolved are errors.</p>
     */
    String[] converters() default {};

    /**
     * Policy for reusing already-assignable source values. This is an
     * extension point; the current policy preserves existing direct-assignment
     * semantics without copying.
     */
    ReusePolicy reuse() default ReusePolicy.ASSIGNABLE;

    /**
     * Null handling for mutable create targets and update targets.
     *
     * <p>{@link NullValuePolicy#IGNORE} skips null source values when assigning
     * mutable properties. Constructor and record create targets cannot use
     * {@code IGNORE} because constructor arguments must be supplied.</p>
     */
    NullValuePolicy nulls() default NullValuePolicy.SET_TO_NULL;

    /** Default array-like update behavior for target properties and nested containers. */
    ArrayPolicy arrays() default ArrayPolicy.SET;

    /**
     * Conversion behavior for a value whose source node kind cannot be
     * determined at compile time (for example, an Object property, a Map
     * value of type Object, or an external JSON node).
     *
     * <p>Applies to scalar, enum, object and container targets, including
     * nested dynamically typed reads. In {@link DynamicPolicy#CAST} mode a typed object or
     * generic container is cast directly without inspecting its members.
     * Explicit converter methods and statically assignable values retain
     * their usual precedence. {@link DynamicPolicy#STRICT} is the default to
     * preserve existing mapper behavior.</p>
     *
     * @see DynamicPolicy
     */
    DynamicPolicy dynamics() default DynamicPolicy.STRICT;

    /** Default object-like update behavior for target properties and nested containers. */
    ObjectPolicy objects() default ObjectPolicy.PUT;

}
