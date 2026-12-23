package org.sjf4j.backend.jsonp.binding;

import jakarta.json.JsonException;
import jakarta.json.spi.JsonProvider;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;

/**
 * Service provider for JSON-P binding. Availability requires a JSON-P
 * implementation, not just the Jakarta API; this is the lowest-priority
 * optional JSON backend. A custom {@link JsonProvider} can be supplied to the overloaded constructor.
 */
public final class JsonpBinderProvider implements BinderProvider {

    private static final String JSON_PROVIDER_TYPE = "jakarta.json.spi.JsonProvider";
    private static final boolean AVAILABLE = detectAvailability();

    private final JsonProvider provider;

    /** Creates a discoverable provider for the installed JSON-P implementation. */
    public JsonpBinderProvider() {
        this.provider = null;
    }

    /**
     * Creates a provider that uses the supplied JSON-P implementation.
     * @param provider the JSON-P implementation
     */
    public JsonpBinderProvider(JsonProvider provider) {
        this.provider = Asserts.notNull(provider, "provider");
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
        return 200;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        if (provider == null && !AVAILABLE) {
            throw new IllegalStateException("no Jakarta JSON-P implementation available; add a JSON-P provider");
        }
        return provider == null
                ? new JsonpBinder(config)
                : new JsonpBinder(provider, config);
    }

    private static boolean detectAvailability() {
        if (!BinderProvider.isClassAvailable(
                JSON_PROVIDER_TYPE, JsonpBinderProvider.class.getClassLoader())) {
            return false;
        }
        try {
            JsonProvider.provider();
            return true;
        } catch (JsonException e) {
            // JSON-P 2.1 falls back to its default provider class when no service
            // is present. Only a missing default implementation is optional;
            // an explicitly configured provider failure must remain visible.
            if (e.getCause() instanceof ClassNotFoundException
                    && System.getProperty(JsonProvider.JSONP_PROVIDER_FACTORY) == null) {
                return false;
            }
            throw e;
        }
    }
}
