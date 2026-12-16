package org.sjf4j.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a serialized document input rather than an already materialized node.
 * Required for String and byte[] in compiled navigation and validation; optional for
 * Reader and InputStream (including their subtypes).
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.SOURCE)
public @interface Input {
}
