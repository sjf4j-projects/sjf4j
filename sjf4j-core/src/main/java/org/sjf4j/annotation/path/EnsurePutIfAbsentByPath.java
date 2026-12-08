package org.sjf4j.annotation.path;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a direct single-path write-if-absent method that creates missing
 * intermediate containers before checking the final value.
 *
 * <p>
 * Method parameters follow {@link PutByPath}. The final value is written only
 * when the current target is absent, Java {@code null}, or an empty Optional.
 * An existing value, including native JSON null, is returned unchanged.
 * Append targets always append and return {@code null}.
 * Because absent writes return {@code null}, primitive method return types are
 * not supported.</p>
 *
 * <p>Intermediate creation rules are the same as {@link EnsurePutByPath}. The
 * root parameter is required; only children below the root are created.</p>
 *
 * <pre>{@code
 * @CompiledNavigator
 * interface Users {
 *     @EnsurePutIfAbsentByPath("$.settings.theme")
 *     String defaultTheme(User root, String value);
 * }
 * }</pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface EnsurePutIfAbsentByPath {
    /**
     * Single-target JSONPath expression to create as needed and write only when absent.
     */
    String value();
}
