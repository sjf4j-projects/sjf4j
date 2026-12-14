package org.sjf4j.processor.backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BackendCatalogTest {

    @Test
    void jsonCandidatesKeepAutoSelectionOrder() {
        assertEquals(Arrays.asList(
                Backend.JACKSON3,
                Backend.JACKSON2,
                Backend.GSON,
                Backend.FASTJSON2,
                Backend.JSONP,
                Backend.SIMPLE), backends(Format.JSON));
    }

    @Test
    void yamlUsesSnakeBackend() {
        assertEquals(Arrays.asList(Backend.SNAKE), backends(Format.YAML));
    }

    @Test
    void descriptorContainsOnlyBackendAdapterMetadata() {
        BackendDescriptor simple = BackendCatalog.group(Format.JSON).find(Backend.SIMPLE);

        assertEquals("org.sjf4j.binding.simple.SimpleJsonBinder", simple.binderType());
        assertEquals("org.sjf4j.binding.simple.SimpleJsonParser", simple.parserType());
        assertEquals("org.sjf4j.binding.simple.SimpleJsonGenerator", simple.generatorType());
        assertNull(simple.libraryMarkerType());
    }

    private static List<Backend> backends(Format format) {
        return BackendCatalog.group(format).backends().stream()
                .map(BackendDescriptor::backend)
                .collect(Collectors.toList());
    }
}
