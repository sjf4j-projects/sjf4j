package org.sjf4j.schema;

import org.sjf4j.util.Asserts;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry mapping schema keywords to vocabulary URIs.
 * <p>
 * The planner uses this mapping to decide which known keywords are active for a
 * dialect's declared {@code $vocabulary}. The registry is process-global and
 * mutable so extensions can register additional keywords at runtime.
 */
public class VocabularyRegistry {

    /**
     * Keywords whose annotation values are taken directly from the schema.
     * Known keywords with directly available annotation values. Applicator
     * annotations are computed by their evaluators, while unrecognized keywords
     * are discovered from the schema object at planning time.
     */
    static final String[] ANNOTATION_KEYWORDS = {
            "title", "description", "default", "examples",
            "deprecated", "readOnly", "writeOnly",
            "format", "contentEncoding", "contentMediaType", "contentSchema"
    };

    private static final Map<String, String[]> KEYWORD_VOCAB_CACHE = new ConcurrentHashMap<>();

    /**
     * Whether a keyword belongs to a recognized vocabulary or is a legacy
     * keyword handled by older drafts. A keyword disabled for a dialect is
     * still recognized; it must not become an unknown-keyword annotation.
     */
    static boolean isKnownKeyword(String keyword) {
        if (KEYWORD_VOCAB_CACHE.containsKey(keyword)) return true;
        switch (keyword) {
            case "id":
            case "definitions":
            case "dependencies":
            case "additionalItems":
                return true;
            default:
                return false;
        }
    }

    /**
     * Registers one keyword-to-vocabulary mapping.
     * <p>
     * Later registrations for the same keyword overwrite previous mapping.
     * The supplied array is retained; callers must not modify it afterward.
     */
    public static void registerKeyword(String keyword, String... vocabUris) {
        Asserts.notNull(keyword, "keyword");
        Asserts.notNull(vocabUris, "vocabUris");
        KEYWORD_VOCAB_CACHE.put(keyword, vocabUris);
    }

    /**
     * Returns the registered vocabulary URI array for a keyword, or
     * {@code null} if unknown. The array is shared and must not be modified.
     */
    public static String[] getVocabUris(String keyword) {
        return KEYWORD_VOCAB_CACHE.get(keyword);
    }


    /*
     * --------------------------------------------------------------
     * Built-In Vocabulary Constants and Default Keyword Mappings
     * --------------------------------------------------------------
     */

    public static final String DRAFT_2019_09_VOCAB_CORE =
            "https://json-schema.org/draft/2019-09/vocab/core";
    public static final String DRAFT_2019_09_VOCAB_METADATA =
            "https://json-schema.org/draft/2019-09/vocab/meta-data";
    public static final String DRAFT_2019_09_VOCAB_VALIDATION =
            "https://json-schema.org/draft/2019-09/vocab/validation";
    public static final String DRAFT_2019_09_VOCAB_APPLICATOR =
            "https://json-schema.org/draft/2019-09/vocab/applicator";
    public static final String DRAFT_2019_09_VOCAB_FORMAT =
            "https://json-schema.org/draft/2019-09/vocab/format";
    public static final String DRAFT_2019_09_VOCAB_CONTENT =
            "https://json-schema.org/draft/2019-09/vocab/content";

    public static final String DRAFT_2020_12_VOCAB_CORE =
            "https://json-schema.org/draft/2020-12/vocab/core";
    public static final String DRAFT_2020_12_VOCAB_METADATA =
            "https://json-schema.org/draft/2020-12/vocab/meta-data";
    public static final String DRAFT_2020_12_VOCAB_VALIDATION =
            "https://json-schema.org/draft/2020-12/vocab/validation";
    public static final String DRAFT_2020_12_VOCAB_APPLICATOR =
            "https://json-schema.org/draft/2020-12/vocab/applicator";
    public static final String DRAFT_2020_12_VOCAB_UNEVALUATED =
            "https://json-schema.org/draft/2020-12/vocab/unevaluated";
    public static final String DRAFT_2020_12_VOCAB_FORMAT =
            "https://json-schema.org/draft/2020-12/vocab/format-annotation";
    public static final String DRAFT_2020_12_VOCAB_FORMAT_ASSERTION =
            "https://json-schema.org/draft/2020-12/vocab/format-assertion";
    public static final String DRAFT_2020_12_VOCAB_CONTENT =
            "https://json-schema.org/draft/2020-12/vocab/content";

    public static final String EXTENSION_VOCAB_SJF4J =
            "https://sjf4j.org/json-schema/vocab/sjf4j";

    /** Whether the implementation provides the semantics of this vocabulary. */
    static boolean isSupportedVocabulary(String uri) {
        switch (uri) {
            case DRAFT_2019_09_VOCAB_CORE:
            case DRAFT_2019_09_VOCAB_METADATA:
            case DRAFT_2019_09_VOCAB_VALIDATION:
            case DRAFT_2019_09_VOCAB_APPLICATOR:
            case DRAFT_2019_09_VOCAB_FORMAT:
            case DRAFT_2019_09_VOCAB_CONTENT:
            case DRAFT_2020_12_VOCAB_CORE:
            case DRAFT_2020_12_VOCAB_METADATA:
            case DRAFT_2020_12_VOCAB_VALIDATION:
            case DRAFT_2020_12_VOCAB_APPLICATOR:
            case DRAFT_2020_12_VOCAB_UNEVALUATED:
            case DRAFT_2020_12_VOCAB_FORMAT:
            case DRAFT_2020_12_VOCAB_FORMAT_ASSERTION:
            case DRAFT_2020_12_VOCAB_CONTENT:
                return true;
            default:
                return false;
        }
    }

    static {
        // URI_DRAFT_2020_12_VOCAB_CORE
        registerKeyword("$schema", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$id", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$ref", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$dynamicRef", DRAFT_2020_12_VOCAB_CORE);
        registerKeyword("$recursiveRef", DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$defs", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$anchor", DRAFT_2020_12_VOCAB_CORE);
        registerKeyword("$dynamicAnchor", DRAFT_2020_12_VOCAB_CORE);
        registerKeyword("$recursiveAnchor", DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$comment", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);
        registerKeyword("$vocabulary", DRAFT_2020_12_VOCAB_CORE, DRAFT_2019_09_VOCAB_CORE);

        // URI_DRAFT_2020_12_VOCAB_METADATA
        registerKeyword("title", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("description", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("default", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("deprecated", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("readOnly", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("writeOnly", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);
        registerKeyword("examples", DRAFT_2020_12_VOCAB_METADATA, DRAFT_2019_09_VOCAB_METADATA);

        // URI_DRAFT_2020_12_VOCAB_VALIDATION
        registerKeyword("type", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("enum", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("const", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("maxLength", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("minLength", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("pattern", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("maximum", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("exclusiveMaximum", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("minimum", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("exclusiveMinimum", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("multipleOf", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("maxItems", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("minItems", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("uniqueItems", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("maxContains", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("minContains", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("maxProperties", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("minProperties", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("required", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);
        registerKeyword("dependentRequired", DRAFT_2020_12_VOCAB_VALIDATION, DRAFT_2019_09_VOCAB_VALIDATION);

        // URI_DRAFT_2020_12_VOCAB_APPLICATOR
        registerKeyword("allOf", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("anyOf", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("oneOf", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("not", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("if", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("then", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("else", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("items", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("prefixItems", DRAFT_2020_12_VOCAB_APPLICATOR);
        registerKeyword("contains", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("properties", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("patternProperties", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("additionalProperties", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("propertyNames", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("dependentSchemas", DRAFT_2020_12_VOCAB_APPLICATOR, DRAFT_2019_09_VOCAB_APPLICATOR);

        // URI_DRAFT_2020_12_VOCAB_UNEVALUATED
        registerKeyword("unevaluatedItems", DRAFT_2020_12_VOCAB_UNEVALUATED, DRAFT_2019_09_VOCAB_APPLICATOR);
        registerKeyword("unevaluatedProperties", DRAFT_2020_12_VOCAB_UNEVALUATED, DRAFT_2019_09_VOCAB_APPLICATOR);

        // URI_DRAFT_2020_12_VOCAB_FORMAT
        registerKeyword("format", DRAFT_2020_12_VOCAB_FORMAT, DRAFT_2019_09_VOCAB_FORMAT);

        // URI_DRAFT_2020_12_VOCAB_CONTENT
        registerKeyword("contentEncoding", DRAFT_2020_12_VOCAB_CONTENT, DRAFT_2019_09_VOCAB_CONTENT);
        registerKeyword("contentMediaType", DRAFT_2020_12_VOCAB_CONTENT, DRAFT_2019_09_VOCAB_CONTENT);
        registerKeyword("contentSchema", DRAFT_2020_12_VOCAB_CONTENT, DRAFT_2019_09_VOCAB_CONTENT);

        // URI_EXTENSION_VOCAB_SJF4J

    }

}
