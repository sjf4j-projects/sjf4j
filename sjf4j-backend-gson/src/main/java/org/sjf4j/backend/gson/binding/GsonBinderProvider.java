package org.sjf4j.backend.gson.binding;

import com.google.gson.Gson;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;

/**
 * Service provider for Gson JSON binding, selected below Jackson and above
 * Fastjson2 by default. A custom {@link Gson} instance can be supplied to the overloaded constructor.
 */
public final class GsonBinderProvider implements BinderProvider {

    private static final String GSON_TYPE = "com.google.gson.Gson";
    private static final boolean AVAILABLE = BinderProvider.isClassAvailable(
            GSON_TYPE, GsonBinderProvider.class.getClassLoader());

    private final Gson gson;

    /** Creates a discoverable provider with default Gson settings. */
    public GsonBinderProvider() {
        this.gson = null;
    }

    /**
     * Creates a provider that uses the supplied Gson instance.
     * @param gson the shared Gson instance
     */
    public GsonBinderProvider(Gson gson) {
        this.gson = Asserts.notNull(gson, "gson");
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
        return 400;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return gson == null ? new GsonBinder(config) : new GsonBinder(gson, config);
    }
}
