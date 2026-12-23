package org.sjf4j.backend.jackson3.binding;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;
import tools.jackson.core.json.JsonFactory;

/**
 * Service provider for Jackson 3 JSON binding, the highest-priority built-in
 * JSON backend. A custom {@link JsonFactory} can be supplied to the overloaded constructor.
 */
public final class Jackson3BinderProvider implements BinderProvider {

    private static final String JSON_FACTORY_TYPE = "tools.jackson.core.json.JsonFactory";
    private static final boolean AVAILABLE = BinderProvider.isClassAvailable(
            JSON_FACTORY_TYPE, Jackson3BinderProvider.class.getClassLoader());

    private final JsonFactory factory;

    /** Creates a discoverable provider with a default Jackson 3 factory. */
    public Jackson3BinderProvider() {
        this.factory = null;
    }

    /**
     * Creates a provider that uses the supplied Jackson 3 factory.
     * @param factory the Jackson 3 factory rebuilt for each binder
     */
    public Jackson3BinderProvider(JsonFactory factory) {
        this.factory = Asserts.notNull(factory, "factory");
    }

    @Override
    public Format format() {
        return Format.JSON;
    }

    @Override
    public boolean isAvailable() {
        return AVAILABLE;
    }

    @Override
    public int priority() {
        return 600;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return factory == null ? new Jackson3Binder(config) : new Jackson3Binder(factory, config);
    }

}
