package org.sjf4j.annotation.path;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a direct single-path read method inside a {@link CompiledNavigator}
 * interface implementation.
 *
 * <p>
 * For node navigation the first method parameter is the root object. Additional parameters may be
 * referenced from the path as {@code {name}} placeholders: {@code String}
 * parameters address object keys and {@code int} parameters address array/list
 * indexes. The method return type must be assignable from the resolved path
 * value type. When the resolved value type is {@code Object}, generated code
 * may use strict {@code Nodes.toXxx}, {@code Nodes.to(..., Class)}, or a cached
 * {@code TypeReference} conversion to satisfy the declared return type.</p>
 *
 * <p>A first parameter of type {@link java.io.Reader} or
 * {@link java.io.InputStream} (including subtypes) selects serialized input
 * navigation automatically. String and byte[] require
 * {@link org.sjf4j.annotation.Input} to select that mode. Serialized input
 * navigation supports non-root JSON Pointer and JSONPath Name/nonnegative
 * Index and Param paths and binds the
 * selected value directly to the declared return type using compiled streaming
 * reads. Additional String key and int index parameters use the same placeholders
 * as node navigation. With {@link CompiledNavigator#fallback()} enabled, negative
 * indexes materialize the current subtree and execute the remaining path on raw
 * OBNT. Otherwise static negative indexes fail compilation and negative runtime
 * indexes fail at execution. A null key matches
 * no member. The format and backend are configured by {@link CompiledNavigator}.
 * Use {@link FindByPath} for multi-target selectors. By default the query
 * stops when decided by default; disabling {@link CompiledNavigator#earlyTerminate()} consumes the
 * complete document. Unselected subtrees are skipped; a missing or inapplicable path
 * returns null (or throws for a primitive result). A selected explicit null
 * is decoded according to the target type, e.g. an empty Optional.</p>
 *
 * <p>Missing object/array parents return {@code null} for reference return
 * types. Primitive return types cannot represent missing values, so generated
 * methods throw an SJF4J JSON exception when the path is missing.</p>
 *
 * <p>The path must identify one value. Root-only and multi-target JSONPath
 * expressions are rejected by the annotation processor.</p>
 *
 * <pre>{@code
 * @CompiledNavigator
 * interface Users {
 *     @GetByPath("$.users[{idx}].name")
 *     String name(Model root, int idx);
 * }
 * }</pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface GetByPath {
    /**
     * Single-target JSONPath or JSON Pointer expression to read from the root parameter.
     */
    String value();
}
