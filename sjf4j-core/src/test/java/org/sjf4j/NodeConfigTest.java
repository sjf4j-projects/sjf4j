package org.sjf4j;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeConfigTest {
    @Test
    void storesFormatsAndForwardsThemToCopies() {
        NodeConfig config = new NodeConfig(Map.of(LocalDate.class, "ISO"), false);
        Map<Class<?>, String> formats = new LinkedHashMap<>();
        config.copyValueFormatsTo(formats);

        assertFalse(config.includeNulls);
        assertEquals("ISO", config.valueFormat(LocalDate.class));
        assertNull(config.valueFormat(String.class));
        assertEquals(Map.of(LocalDate.class, "ISO"), formats);
    }

    @Test
    void propertyPoliciesDefaultToPermissiveAndSurviveBuilderCopies() {
        assertTrue(NodeConfig.DEFAULT.allowUnknownProperties);
        assertTrue(NodeConfig.DEFAULT.allowNullProperties);
        assertTrue(NodeConfig.EXACT_NUMBERS.allowUnknownProperties);
        assertTrue(NodeConfig.OMIT_NULLS.allowNullProperties);

        Sjf4j strict = Sjf4j.builder().allowUnknownProperties(false).allowNullProperties(false).build();
        Sjf4j copy = Sjf4j.builder(strict).build();
        assertFalse(copy.nodeConfig().allowUnknownProperties);
        assertFalse(copy.nodeConfig().allowNullProperties);
    }

    @Test
    void defaultConfigIncludesNulls() {
        assertTrue(NodeConfig.DEFAULT.includeNulls);
        assertFalse(NodeConfig.DEFAULT.exactNumbers);
        assertFalse(NodeConfig.OMIT_NULLS.exactNumbers);
        assertTrue(NodeConfig.EXACT_NUMBERS.includeNulls);
        assertTrue(NodeConfig.EXACT_NUMBERS.exactNumbers);
        NodeConfig exact = new NodeConfig(Map.of(LocalDate.class, "ISO"), false, true);
        assertFalse(exact.includeNulls);
        assertTrue(exact.exactNumbers);
        assertEquals("ISO", exact.valueFormat(LocalDate.class));
    }
}
