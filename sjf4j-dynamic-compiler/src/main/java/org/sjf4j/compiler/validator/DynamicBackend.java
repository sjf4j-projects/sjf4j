package org.sjf4j.compiler.validator;

import org.sjf4j.annotation.Backend;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Runtime backend marker used by generated DynamicStreamingValidator interfaces. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface DynamicBackend {
    Backend value();
}
