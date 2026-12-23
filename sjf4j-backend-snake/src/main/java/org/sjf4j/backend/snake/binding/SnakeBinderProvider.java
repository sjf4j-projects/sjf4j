package org.sjf4j.backend.snake.binding;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;

/**
 * Service provider for YAML binding when SnakeYAML is present. The supplied
 * loader and dumper options are shared across binders created by {@link #of}.
 */
public final class SnakeBinderProvider implements BinderProvider {

    private static final String YAML_TYPE = "org.yaml.snakeyaml.Yaml";
    private static final boolean AVAILABLE = BinderProvider.isClassAvailable(
            YAML_TYPE, SnakeBinderProvider.class.getClassLoader());

    private final LoaderOptions loaderOptions;
    private final DumperOptions dumperOptions;

    /** Creates a discoverable SnakeYAML provider. */
    public SnakeBinderProvider() {
        this.loaderOptions = null;
        this.dumperOptions = null;
    }

    /**
     * Creates a provider that uses the supplied SnakeYAML options.
     * @param loaderOptions the shared parser options
     * @param dumperOptions the shared emitter options
     */
    public SnakeBinderProvider(LoaderOptions loaderOptions, DumperOptions dumperOptions) {
        this.loaderOptions = Asserts.notNull(loaderOptions, "loaderOptions");
        this.dumperOptions = Asserts.notNull(dumperOptions, "dumperOptions");
    }

    @Override
    public Format format() {
        return Format.YAML;
    }

    @Override
    public boolean isAvailable() {
        return AVAILABLE;
    }

    @Override
    public int priority() {
        return 100;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return new SnakeBinder(
                loaderOptions == null ? new LoaderOptions() : loaderOptions,
                dumperOptions == null ? new DumperOptions() : dumperOptions, config);
    }
}
