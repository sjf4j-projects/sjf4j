package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.testbench.model.openapi.Contact;
import org.sjf4j.testbench.model.openapi.Info;
import org.sjf4j.testbench.model.openapi.License;
import org.sjf4j.testbench.model.openapi.OpenApiDocument;
import org.sjf4j.testbench.model.openapi.OpenApiReader;
import org.sjf4j.testbench.model.openapi.OpenApiValidator;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiPojoP0Test {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String DIRECTORY = "/schema/realworld/openapi/";

    private static SchemaPlan rootOracle() throws Exception {
        try (var input = Objects.requireNonNull(OpenApiPojoP0Test.class.getResourceAsStream(
                DIRECTORY + "schema.json"))) {
            ObjectNode root = (ObjectNode) JSON.readTree(input);
            ObjectNode properties = (ObjectNode) root.get("properties");
            for (String name : new String[]{"paths", "components", "externalDocs"}) {
                properties.put(name, true);
            }
            for (String name : new String[]{"servers", "security", "tags"}) {
                ((ObjectNode) properties.get(name)).remove("items");
            }
            ((ObjectNode) properties.get("webhooks")).remove("additionalProperties");
            // The root ref still resolves specification-extensions.
            return JsonSchema.fromJson(root.toString()).formulate();
        }
    }

    @Test
    void pinnedCorpus() throws Exception {
        SchemaPlan oracle = rootOracle();
        try (var input = Objects.requireNonNull(OpenApiPojoP0Test.class.getResourceAsStream(
                DIRECTORY + "instances.jsonl"));
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            int count = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                Object raw = JSON.readValue(line, Object.class);
                assertTrue(oracle.isValid(raw, false), "oracle fixture " + count);
                assertTrue(OpenApiValidator.isValidRoot(OpenApiReader.read(raw)), "model fixture " + count);
                count++;
            }
            assertEquals(20, count);
        }
    }

    @Test
    void rootConstraints() throws Exception {
        SchemaPlan oracle = rootOracle();
        String[] cases = {
                "null", "[]", "{}", "{\"openapi\":\"3.0.0\",\"info\":{},\"paths\":{}}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"paths\":{}}",
                "{\"openapi\":\"3.1.1-beta\",\"info\":null,\"components\":null}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"webhooks\":null}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"webhooks\":{},\"x-a\":null}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"paths\":{},\"unknown\":null}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"paths\":{},\"servers\":null}",
                "{\"openapi\":\"3.1.0\",\"info\":{},\"paths\":{},\"security\":[]}",
                "{\"openapi\":\"3.1.0\",\"info\":{}}",
                "{\"openapi\":\"3.1.0\",\"paths\":{}}"
        };
        for (String json : cases) {
            Object raw = JSON.readValue(json, Object.class);
            assertEquals(oracle.isValid(raw, false),
                    OpenApiValidator.isValidRoot(OpenApiReader.read(raw)), json);
        }
    }

    @Test
    void infoContactAndLicenseConstraints() throws Exception {
        SchemaPlan oracle = rootOracle();
        String[] cases = {
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1"},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"version":"1"},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":null,"version":"1"},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":42},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","contact":{}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","contact":{"email":42}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":{}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":{"name":"MIT"}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":{"name":"MIT","identifier":"MIT","url":"https://example.com"}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":{"name":"MIT","url":"https://example.com"}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","termsOfService":"not a uri","contact":{"url":"not a uri","email":"not an email"}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","contact":null},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":null},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","x-info":null},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","unknown":null},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","contact":{"x-contact":true}},"paths":{}}
                """,
                """
                {"openapi":"3.1.0","info":{"title":"API","version":"1","license":{"name":"MIT","x-license":true}},"paths":{}}
                """
        };
        for (String json : cases) {
            Object raw = JSON.readValue(json, Object.class);
            assertEquals(oracle.isValid(raw, false),
                    OpenApiValidator.isValidRoot(OpenApiReader.read(raw)), json);
        }
    }

    @Test
    void readerBuildsTypedInfoSubtreeAndPreservesInvalidChildren() throws Exception {
        OpenApiDocument doc = (OpenApiDocument) OpenApiReader.read(JSON.readValue("""
                {"openapi":"3.1.0","info":{
                  "title":"API","version":"1",
                  "contact":{"name":"Support","email":42},
                  "license":{"name":"MIT","identifier":"MIT","url":"https://example.com"}
                },"paths":{}}
                """, Object.class));
        assertInstanceOf(Info.class, doc.info);
        Info info = (Info) doc.info;
        assertInstanceOf(Contact.class, info.contact);
        assertEquals(42, ((Contact) info.contact).email);
        assertInstanceOf(License.class, info.license);
        assertFalse(OpenApiValidator.isValidRoot(doc));
    }

    @Test
    void presenceAndInvalidTypesArePreserved() throws Exception {
        OpenApiDocument doc = (OpenApiDocument) OpenApiReader.read(
                JSON.readValue("{\"info\":null,\"openapi\":42,\"x-a\":null}", Object.class));
        assertNull(doc.info);
        assertSame(OpenApiDocument.Missing.VALUE, doc.paths);
        assertEquals(42, doc.openapi);
        assertTrue(doc.extra.containsKey("x-a"));
        assertNull(doc.extra.get("x-a"));
        assertFalse(OpenApiValidator.isValidRoot(doc));
    }
}
