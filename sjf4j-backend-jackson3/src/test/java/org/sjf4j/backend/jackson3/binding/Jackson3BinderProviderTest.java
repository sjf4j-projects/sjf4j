package org.sjf4j.backend.jackson3.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.BinderFactory;
import org.sjf4j.binding.Format;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonReadFeature;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Jackson3BinderProviderTest {

    @Test
    void createsBinderWithSuppliedFactory() {
        JsonFactory factory = JsonFactory.builder()
                .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
                .build();
        BinderProvider provider = new Jackson3BinderProvider(factory);

        Jackson3Binder binder = assertInstanceOf(Jackson3Binder.class,
                provider.create(NodeConfig.DEFAULT));

        assertNull(binder.readNode("/* configured */ null", Object.class));
    }

    @Test
    void rejectsNullFactory() {
        assertThrows(NullPointerException.class, () -> new Jackson3BinderProvider(null));
    }

    @Test
    void listsCachedDiscoveredProviders() {
        BinderProvider provider = BinderFactory.provider(Format.JSON);

        assertTrue(BinderFactory.providers().contains(provider));
        assertTrue(BinderFactory.providers(Format.JSON).contains(provider));
        assertThrows(UnsupportedOperationException.class,
                () -> BinderFactory.providers().add(provider));
        assertThrows(UnsupportedOperationException.class,
                () -> BinderFactory.providers(Format.JSON).add(provider));
    }
}
