package org.sjf4j.binding.simple;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;

/**
 * Built-in provider for the Simple JSON binder.
 *
 * <p>It is used as the JSON fallback when no optional JSON backend is available.
 * It can also be selected explicitly through {@code Sjf4j.builder().jsonProvider(...)}.</p>
 */
public final class SimpleJsonBinderProvider implements BinderProvider {

    @Override
    public Format format() {
        return Format.JSON;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return new SimpleJsonBinder(config);
    }
}
