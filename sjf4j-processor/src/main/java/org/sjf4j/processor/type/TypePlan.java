package org.sjf4j.processor.type;

import org.sjf4j.JsonType;
import org.sjf4j.util.Asserts;
import org.sjf4j.processor.creator.CreatorPlan;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.List;

/** Recursive type plan for streaming reads and writes, independent of backend execution. */
public final class TypePlan {

    public enum Direction {
        READ_FROM,
        WRITE_TO
    }

    public enum Kind {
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
        /** Pre-serialized JSON payload; passed directly to the streaming parser/generator. */
        WIRE_VALUE,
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

    private final TypePlan.Direction direction;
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
    private List<TypeProperty> properties = Collections.emptyList();
    private TypePlan elementValue;
    private CompiledNodeKind optionalKind;
    private String externalAdapter;
    private TypePlan mapValue;
    private String valueFormat;
    private String valuePattern;
    private TypeMirror codecRawType;
    private List<String> ignoredNames = Collections.emptyList();
    private boolean readDynamic;
    private boolean writeDynamic;

    TypePlan(TypePlan.Direction direction, TypeMirror type, Kind kind,
                 boolean primitive) {
        this.direction = Asserts.notNull(direction, "direction");
        this.type = Asserts.notNull(type, "type");
        this.kind = Asserts.notNull(kind, "kind");
        this.primitive = primitive;
    }

    /** Nullable raw readers preserve JSON null and existing ValueInfo decoding. */
    public Scalar codecRawScalar() {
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

    public Kind codecRawContainer(javax.lang.model.util.Types types) {
        if (codecRawType == null) return null;
        switch (types.erasure(codecRawType).toString()) {
            case "java.util.Map": return TypePlan.Kind.RAW_MAP;
            case "java.util.List": return TypePlan.Kind.RAW_LIST;
            default: return null;
        }
    }

    public TypePlan.Direction direction() {
        return direction;
    }

    public TypeMirror type() {
        return type;
    }

    public Kind kind() {
        return kind;
    }

    /** Returns the shared scalar operation for this binding kind, if any. */
    public Scalar scalar() {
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

    public boolean primitive() {
        return primitive;
    }

    public boolean helperRequired() {
        return (kind == Kind.ONE_OF && direction == TypePlan.Direction.WRITE_TO)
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

    public boolean noArgsCreator() {
        return creator != null && creator.kind() == CreatorPlan.Kind.NO_ARGS;
    }

    public CreatorPlan creator() {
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

    public int oneOfCreatorIndex() {
        return oneOfCreatorIndex;
    }

    public String oneOfOwner() {
        return oneOfOwner;
    }

    public String oneOfProperty() {
        return oneOfProperty;
    }

    void oneOfKey(String key, boolean fallbackNull) {
        this.oneOfKey = key;
        this.oneOfFallbackNull = fallbackNull;
    }

    public String oneOfKey() {
        return oneOfKey;
    }

    void oneOfByJsonType(boolean fallbackNull) {
        oneOfByJsonType = true;
        oneOfFallbackNull = fallbackNull;
    }

    public boolean oneOfByJsonType() {
        return oneOfByJsonType;
    }

    public boolean oneOfFallbackNull() {
        return oneOfFallbackNull;
    }

    public static final class OneOfSubtype {
        public final TypeMirror type;
        public final TypePlan compiled;
        public final boolean cachedPojo;
        public final String[] when;
        public final JsonType jsonType;

        OneOfSubtype(TypeMirror type, TypePlan compiled, boolean cachedPojo) {
            this(type, compiled, cachedPojo, new String[0]);
        }

        OneOfSubtype(TypeMirror type, TypePlan compiled, boolean cachedPojo, String[] when) {
            this(type, compiled, cachedPojo, when, null);
        }

        OneOfSubtype(TypeMirror type, TypePlan compiled, JsonType jsonType) {
            this(type, compiled, false, new String[0], jsonType);
        }

        private OneOfSubtype(TypeMirror type, TypePlan compiled, boolean cachedPojo,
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

    public List<OneOfSubtype> oneOfSubtypes() {
        return oneOfSubtypes;
    }

    public List<TypeProperty> properties() {
        return properties;
    }

    void properties(List<TypeProperty> properties) {
        this.properties = Collections.unmodifiableList(properties);
    }

    public boolean isCodec() {
        return kind == Kind.VALUE_CODEC;
    }

    void codecSelection(String name, String pattern) {
        this.valueFormat = name;
        this.valuePattern = pattern;
    }

    public String standardStringCodec() {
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

    public String valueFormat() {
        return valueFormat;
    }

    public String valuePattern() {
        return valuePattern;
    }

    void codecRawType(TypeMirror type) {
        this.codecRawType = type;
    }

    public TypeMirror codecRawType() {
        return codecRawType;
    }

    public List<String> ignoredNames() {
        return ignoredNames;
    }

    void ignoredNames(List<String> names) {
        this.ignoredNames = Collections.unmodifiableList(names);
    }

    public boolean readDynamic() {
        return readDynamic;
    }

    public boolean writeDynamic() {
        return writeDynamic;
    }

    void dynamicOptions(boolean read, boolean write) {
        this.readDynamic = read;
        this.writeDynamic = write;
    }

    public String externalAdapter() {
        return externalAdapter;
    }

    void externalAdapter(String reference) {
        this.externalAdapter = reference;
    }

    public CompiledNodeKind optionalKind() {
        return optionalKind;
    }

    void optionalKind(CompiledNodeKind kind) {
        if (!kind.isOptional()) throw new IllegalArgumentException("Not an Optional kind: " + kind);
        this.optionalKind = kind;
    }

    public TypePlan elementValue() {
        return elementValue;
    }

    void elementValue(TypePlan elementValue) {
        this.elementValue = elementValue;
    }

    public TypePlan mapValue() {
        return mapValue;
    }

    void mapValue(TypePlan mapValue) {
        this.mapValue = mapValue;
    }
}
