package org.sjf4j.processor.binding;

import org.sjf4j.JsonType;
import org.sjf4j.util.Asserts;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.List;

/** Recursively compiled binding semantics for one Java value type. */
final class BindingValue {

    enum Kind {
        STRING,
        CHARACTER,
        BOOLEAN,
        BYTE,
        SHORT,
        INT,
        LONG,
        FLOAT,
        DOUBLE,
        NUMBER,
        BIG_INTEGER,
        BIG_DECIMAL,
        ENUM,
        OPTIONAL,
        VALUE_CODEC,
        /** Read dispatches by JSON type or discriminator; write dispatches by class. */
        ONE_OF,
        POJO,
        JOJO,
        JSON_OBJECT,
        JSON_ARRAY,
        ARRAY,
        LIST,
        /** Read-only untyped List; parse the complete OBNT array natively. */
        RAW_LIST,
        SET,
        MAP,
        /** Read-only untyped Map; parse the complete OBNT object natively. */
        RAW_MAP,
        /** Statically resolved local ExternalNode. */
        EXTERNAL,

        /** Runtime dispatch for unknown nodes and whole-POJO OneOf fallbacks. */
        RUNTIME
    }

    private final BindingPlan.Direction direction;
    private final TypeMirror type;
    private final Kind kind;
    private final boolean primitive;

    private String oneOfOwner;
    private String oneOfProperty;
    private int oneOfCreatorIndex = -1;
    private String oneOfKey;
    private boolean oneOfByJsonType;
    private boolean oneOfFallbackNull;
    private List<OneOfSubtype> oneOfSubtypes = Collections.emptyList();
    private CreatorPlan creator;
    private List<BindingProperty> properties = Collections.emptyList();
    private BindingValue elementValue;
    private CompiledNodeKind optionalKind;
    private String externalAdapter;
    private BindingValue mapValue;
    private String valueFormat;
    private String valuePattern;
    private TypeMirror codecRawType;
    private List<String> ignoredNames = Collections.emptyList();
    private boolean readDynamic;
    private boolean writeDynamic;
    private boolean nativeRead;
    private boolean writeHelper;

    BindingValue(BindingPlan.Direction direction, TypeMirror type, Kind kind,
                 boolean primitive) {
        this.direction = Asserts.notNull(direction, "direction");
        this.type = Asserts.notNull(type, "type");
        this.kind = Asserts.notNull(kind, "kind");
        this.primitive = primitive;
    }

    void nativeRead(boolean enabled) {
        nativeRead = enabled;
    }

    boolean nativeRead() {
        return nativeRead;
    }

    void writeHelper(boolean enabled) {
        writeHelper = enabled;
    }

    boolean writeHelper() {
        return writeHelper;
    }

    /** Nullable raw readers preserve JSON null and existing ValueInfo decoding. */
    Scalar codecRawScalar() {
        if (codecRawType == null) return null;
        switch (codecRawType.toString()) {
            case "java.lang.String": return Scalar.STRING;
            case "java.lang.Boolean": return Scalar.BOOLEAN;
            case "java.lang.Integer": return Scalar.INT;
            case "java.lang.Long": return Scalar.LONG;
            case "java.lang.Double": return Scalar.DOUBLE;
            case "java.lang.Float": return Scalar.FLOAT;
            case "java.lang.Short": return Scalar.SHORT;
            case "java.lang.Byte": return Scalar.BYTE;
            case "java.math.BigInteger": return Scalar.BIG_INTEGER;
            case "java.math.BigDecimal": return Scalar.BIG_DECIMAL;
            case "java.lang.Number": return Scalar.NUMBER;
            default: return null;
        }
    }

    Kind codecRawContainer(javax.lang.model.util.Types types) {
        if (codecRawType == null) return null;
        switch (types.erasure(codecRawType).toString()) {
            case "java.util.Map": return BindingValue.Kind.RAW_MAP;
            case "java.util.List": return BindingValue.Kind.RAW_LIST;
            default: return null;
        }
    }

    BindingPlan.Direction direction() {
        return direction;
    }

    TypeMirror type() {
        return type;
    }

    Kind kind() {
        return kind;
    }

    /** Returns the shared scalar operation for this binding kind, if any. */
    Scalar scalar() {
        switch (kind) {
            case STRING: return Scalar.STRING;
            case CHARACTER: return Scalar.CHARACTER;
            case BOOLEAN: return Scalar.BOOLEAN;
            case BYTE: return Scalar.BYTE;
            case SHORT: return Scalar.SHORT;
            case INT: return Scalar.INT;
            case LONG: return Scalar.LONG;
            case FLOAT: return Scalar.FLOAT;
            case DOUBLE: return Scalar.DOUBLE;
            case NUMBER: return Scalar.NUMBER;
            case BIG_INTEGER: return Scalar.BIG_INTEGER;
            case BIG_DECIMAL: return Scalar.BIG_DECIMAL;
            default: return null;
        }
    }

    boolean primitive() {
        return primitive;
    }

    boolean helperRequired() {
        return (kind == Kind.ONE_OF && direction == BindingPlan.Direction.WRITE_TO)
                || kind == Kind.POJO
                || kind == Kind.JOJO
                || kind == Kind.JSON_OBJECT
                || kind == Kind.JSON_ARRAY
                || kind == Kind.ARRAY
                || kind == Kind.LIST
                || kind == Kind.SET
                || kind == Kind.MAP
                || kind == Kind.EXTERNAL
                || kind == Kind.OPTIONAL;
    }

    boolean noArgsCreator() {
        return creator != null && creator.kind() == CreatorPlan.Kind.NO_ARGS;
    }

    CreatorPlan creator() {
        return creator;
    }

    void creator(CreatorPlan creator) {
        this.creator = creator;
    }

    void oneOfMember(String owner, String property) {
        this.oneOfOwner = owner;
        this.oneOfProperty = property;
    }

    void oneOfCreator(String owner, int index) {
        this.oneOfOwner = owner;
        this.oneOfCreatorIndex = index;
    }

    int oneOfCreatorIndex() {
        return oneOfCreatorIndex;
    }

    String oneOfOwner() {
        return oneOfOwner;
    }

    String oneOfProperty() {
        return oneOfProperty;
    }

    void oneOfKey(String key, boolean fallbackNull) {
        this.oneOfKey = key;
        this.oneOfFallbackNull = fallbackNull;
    }

    String oneOfKey() {
        return oneOfKey;
    }

    void oneOfByJsonType(boolean fallbackNull) {
        oneOfByJsonType = true;
        oneOfFallbackNull = fallbackNull;
    }

    boolean oneOfByJsonType() {
        return oneOfByJsonType;
    }

    boolean oneOfFallbackNull() {
        return oneOfFallbackNull;
    }

    static final class OneOfSubtype {
        final TypeMirror type;
        final BindingValue compiled;
        final boolean cachedPojo;
        final String[] when;
        final JsonType jsonType;

        OneOfSubtype(TypeMirror type, BindingValue compiled, boolean cachedPojo) {
            this(type, compiled, cachedPojo, new String[0]);
        }

        OneOfSubtype(TypeMirror type, BindingValue compiled, boolean cachedPojo, String[] when) {
            this(type, compiled, cachedPojo, when, null);
        }

        OneOfSubtype(TypeMirror type, BindingValue compiled, JsonType jsonType) {
            this(type, compiled, false, new String[0], jsonType);
        }

        private OneOfSubtype(TypeMirror type, BindingValue compiled, boolean cachedPojo,
                             String[] when, JsonType jsonType) {
            this.type = type;
            this.compiled = compiled;
            this.cachedPojo = cachedPojo;
            this.when = when.clone();
            this.jsonType = jsonType;
        }
    }

    void oneOfSubtypes(List<OneOfSubtype> subtypes) {
        this.oneOfSubtypes = Collections.unmodifiableList(subtypes);
    }

    List<OneOfSubtype> oneOfSubtypes() {
        return oneOfSubtypes;
    }

    List<BindingProperty> properties() {
        return properties;
    }

    void properties(List<BindingProperty> properties) {
        this.properties = Collections.unmodifiableList(properties);
    }

    boolean isCodec() {
        return kind == Kind.VALUE_CODEC;
    }

    void codecSelection(String name, String pattern) {
        this.valueFormat = name;
        this.valuePattern = pattern;
    }

    String standardStringCodec() {
        if (valuePattern() != null) return null;
        String format = valueFormat();
        if ("java.util.UUID".equals(type().toString())) {
            return format == null || "standard".equals(format) ? "UUID_CODEC" : null;
        }
        if (format != null && !"iso".equals(format)) return null;
        switch (type().toString()) {
            case "java.time.LocalDate": return "LOCAL_DATE";
            case "java.time.LocalTime": return "LOCAL_TIME";
            case "java.time.LocalDateTime": return "LOCAL_DATE_TIME";
            case "java.time.OffsetDateTime": return "OFFSET_DATE_TIME";
            case "java.time.OffsetTime": return "OFFSET_TIME";
            case "java.time.ZonedDateTime": return "ZONED_DATE_TIME";
            case "java.time.Instant": return "INSTANT_STR";
            default: return null;
        }
    }

    String valueFormat() {
        return valueFormat;
    }

    String valuePattern() {
        return valuePattern;
    }

    void codecRawType(TypeMirror type) {
        this.codecRawType = type;
    }

    TypeMirror codecRawType() {
        return codecRawType;
    }

    List<String> ignoredNames() {
        return ignoredNames;
    }

    void ignoredNames(List<String> names) {
        this.ignoredNames = Collections.unmodifiableList(names);
    }

    boolean readDynamic() {
        return readDynamic;
    }

    boolean writeDynamic() {
        return writeDynamic;
    }

    void dynamicOptions(boolean read, boolean write) {
        this.readDynamic = read;
        this.writeDynamic = write;
    }

    String externalAdapter() {
        return externalAdapter;
    }

    void externalAdapter(String reference) {
        this.externalAdapter = reference;
    }

    CompiledNodeKind optionalKind() {
        return optionalKind;
    }

    void optionalKind(CompiledNodeKind kind) {
        if (!kind.isOptional()) throw new IllegalArgumentException("Not an Optional kind: " + kind);
        this.optionalKind = kind;
    }

    BindingValue elementValue() {
        return elementValue;
    }

    void elementValue(BindingValue elementValue) {
        this.elementValue = elementValue;
    }

    BindingValue mapValue() {
        return mapValue;
    }

    void mapValue(BindingValue mapValue) {
        this.mapValue = mapValue;
    }
}
