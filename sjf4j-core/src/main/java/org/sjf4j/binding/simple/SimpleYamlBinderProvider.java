package org.sjf4j.binding.simple;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;

/**
 * Built-in unavailable YAML provider used when no optional YAML backend is installed.
 *
 * <p>It can also be selected explicitly through {@code Sjf4j.builder().yamlProvider(...)}.</p>
 */
public final class SimpleYamlBinderProvider implements BinderProvider {

    @Override
    public Format format() {
        return Format.YAML;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return new SimpleYamlBinder(config);
    }
}
