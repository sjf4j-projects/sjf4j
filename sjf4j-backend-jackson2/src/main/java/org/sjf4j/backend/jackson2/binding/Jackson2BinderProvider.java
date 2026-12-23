package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonFactory;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;

/**
 * Service provider for Jackson 2 JSON binding, selected below Jackson 3 by
 * default. A custom {@link JsonFactory} can be supplied to the overloaded constructor.
 */
public final class Jackson2BinderProvider implements BinderProvider {

    private static final String JSON_FACTORY_TYPE = "com.fasterxml.jackson.core.JsonFactory";
    private static final boolean AVAILABLE = BinderProvider.isClassAvailable(
            JSON_FACTORY_TYPE, Jackson2BinderProvider.class.getClassLoader());

    private final JsonFactory factory;

    /** Creates a discoverable provider with a default Jackson 2 factory. */
    public Jackson2BinderProvider() {
        this.factory = null;
    }

    /**
     * Creates a provider that uses the supplied Jackson 2 factory.
     * @param factory the shared Jackson 2 factory, configured in place
     */
    public Jackson2BinderProvider(JsonFactory factory) {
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
        return 500;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return factory == null ? new Jackson2Binder(config) : new Jackson2Binder(factory, config);
    }

}
