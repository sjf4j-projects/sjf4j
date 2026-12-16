package org.sjf4j.annotation.path;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a multi-target find method inside a {@link CompiledNavigator}
 * interface implementation.
 *
 * <p>For node navigation the first method parameter is the root object. The method return type
 * must be {@code List<T>} where {@code T} is the element type resolved from
 * the path expression.</p>
 *
 * <p>Direct code generation supports statically typed name/index accesses and
 * composable wildcard ({@code [*]}), slice, and union selectors, including
 * nested combinations and unions of POJO properties. Dynamically typed OBNT
 * nodes are traversed through NodeWalker, and descendant selection uses
 * generated recursive helpers. Filter traversal and supported predicates
 * (including singular member/index paths, comparisons, regex, membership and
 * function calls) are generated;
 * function calls retain FunctionRegistry dispatch. Unsupported predicates
 * may use cached runtime expressions only when
 * {@link CompiledNavigator#fallback()} is enabled. There is no whole-path
 * runtime fallback; unsupported operations fail at compile time.</p>
 *
 * <p>For serialized input navigation, String and byte[] require
 * {@link org.sjf4j.annotation.Input}; Reader and InputStream are recognized
 * automatically. JSONPath root ($) selects the entire document as one element.
 * Non-root JSON Pointer is supported for single-target lists.
 * JSONPath Name, nonnegative Index, Wildcard and forward Slice with
 * nonnegative bounds use direct streaming. The first Descendant, Union,
 * Filter, negative Index or other Slice materializes the current subtree
 * as raw OBNT and executes the remaining path with generated Node navigation.
 * These materialization boundaries require {@link CompiledNavigator#fallback()}
 * to be enabled. Filters referencing the document root require root materialization.
 * Only predicates supported by compiled Node navigation without runtime
 * predicate fallback are supported here.
 * Matches are bound to the List element type; missing branches contribute
 * no element and explicit null is decoded according to the target type.
 * Direct streaming wildcards visit every member occurrence and named
 * selection uses the first occurrence. Within a materialized subtree,
 * selection follows raw OBNT duplicate-key semantics. Both policies retain
 * the same selection semantics regardless of {@link CompiledNavigator#earlyTerminate()}.
 * Unsupported selectors fail at compile time regardless of fallback.</p>
 *
 * <pre>{@code
 * @CompiledNavigator
 * interface Users {
 *     @FindByPath("$.users[*].name")
 *     List<String> names(Model root);
 * }
 * }</pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface FindByPath {
    /**
     * JSONPath or JSON Pointer expression selecting target locations.
     */
    String value();

}
