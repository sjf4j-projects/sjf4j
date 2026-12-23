package org.sjf4j;


import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.BinderFactory;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.PropertiesBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.simple.SimplePropertiesBinder;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.util.Types;
import org.sjf4j.util.Asserts;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;


/**
 * Main instance entry point for format IO and node conversion.
 * <p>
 * Typical object targets are regular POJOs, {@link JsonObject}/{@link JsonArray},
 * and their structured subtypes such as JOJO and JAJO models.
 * <p>
 * Regardless of the underlying backend implementation, SJF4J is responsible for
 * keeping JSON binding and structural-processing semantics as consistent as possible
 * across runtimes.
 * <p>
 * Use {@link #global()} for the shared process-wide default instance, or {@link #builder()}
 * to create an isolated instance with custom binders and formatting behavior.
 * Format reads and writes use the binders selected for this instance; the
 * static convenience methods on {@link JsonObject} and {@link JsonArray} use
 * {@link #global()}.
 */
public final class Sjf4j {

    private static final Sjf4j GLOBAL = new Builder().build();

    private final NodeConfig nodeConfig;
    private final BinderProvider jsonProvider;
    private final BinderProvider yamlProvider;

    private final Binder<?, ?> jsonBinder;
    private final Binder<?, ?> yamlBinder;
    private final PropertiesBinder propertiesBinder;

    /**
     * Creates a runtime instance with the framework-default configuration.
     */
    public Sjf4j() {
        this(new Builder());
    }

    private Sjf4j(Builder builder) {
        this.nodeConfig = new NodeConfig(builder.valueFormats, builder.includeNulls, builder.exactNumbers,
                builder.allowUnknownProperties, builder.allowNullProperties);

        this.jsonProvider = builder.jsonProvider == null
                ? BinderFactory.jsonProvider() : builder.jsonProvider;
        this.jsonBinder = jsonProvider.create(this.nodeConfig);

        this.yamlProvider = builder.yamlProvider == null
                ? BinderFactory.yamlProvider() : builder.yamlProvider;
        this.yamlBinder = yamlProvider.create(this.nodeConfig);

        this.propertiesBinder = builder.propertiesBinder == null
                ? new SimplePropertiesBinder() : builder.propertiesBinder;
    }

    /**
     * Returns the shared process-wide default instance.
     */
    public static Sjf4j global() {
        return GLOBAL;
    }

    /**
     * Creates a builder with default settings.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a builder initialized from an existing instance.
     */
    public static Builder builder(Sjf4j sjf4j) {
        return new Builder(sjf4j);
    }

    /*
     * --------------------------------------------------------------
     * Getter
     * --------------------------------------------------------------
     */

    /**
     * Returns the immutable node configuration used by this instance.
     */
    public NodeConfig nodeConfig() {
        return nodeConfig;
    }

    /**
     * Returns the JSON binder provider used by this runtime.
     */
    public BinderProvider jsonProvider() {
        return jsonProvider;
    }

    /**
     * Returns the JSON binder used by this runtime.
     */
    public Binder<?, ?> jsonBinder() {
        return jsonBinder;
    }


    /**
     * Returns the YAML binder provider used by this runtime.
     */
    public BinderProvider yamlProvider() {
        return yamlProvider;
    }

    /**
     * Returns the YAML binder used by this runtime.
     */
    public Binder<?, ?> yamlBinder() {
        return yamlBinder;
    }


    /**
     * Returns the properties binder used by this runtime.
     */
    public PropertiesBinder propertiesBinder() {
        return propertiesBinder;
    }

    /*
     * --------------------------------------------------------------
     * JSON Binding
     * --------------------------------------------------------------
     */

    /**
     * Reads JSON from a character stream into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(Reader input, Class<T> clazz) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads JSON from a character stream into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(Reader input, TypeReference<T> type) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads JSON from a character stream into the default structural object model.
     */
    public Object fromJson(Reader input) {
        return fromJson(input, Object.class);
    }

    /**
     * Reads JSON text into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(String input, Class<T> clazz) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads JSON text into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(String input, TypeReference<T> type) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads JSON text into the default structural object model.
     */
    public Object fromJson(String input) {
        return fromJson(input, Object.class);
    }

    /**
     * Reads JSON from a byte stream into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(InputStream input, Class<T> clazz) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads JSON from a byte stream into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(InputStream input, TypeReference<T> type) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads JSON from a byte stream into the default structural object model.
     */
    public Object fromJson(InputStream input) {
        return fromJson(input, Object.class);
    }

    /**
     * Reads JSON bytes into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(byte[] input, Class<T> clazz) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads JSON bytes into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromJson(byte[] input, TypeReference<T> type) {
        return (T) jsonBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads JSON bytes into the default structural object model.
     */
    public Object fromJson(byte[] input) {
        return fromJson(input, Object.class);
    }

    /**
     * Writes a value as JSON to a character stream.
     */
    public void toJson(Writer output, Object node) {
        jsonBinder.writeNode(output, node);
    }

    /**
     * Writes a value as JSON to a byte stream.
     */
    public void toJson(OutputStream output, Object node) {
        jsonBinder.writeNode(output, node);
    }

    /**
     * Serializes a value to a JSON string.
     */
    public String toJsonString(Object node) {
        return jsonBinder.writeNodeAsString(node);
    }

    /**
     * Serializes a value to JSON bytes.
     */
    public byte[] toJsonBytes(Object node) {
        return jsonBinder.writeNodeAsBytes(node);
    }


    /*
     * --------------------------------------------------------------
     * YAML Binding
     * --------------------------------------------------------------
     */

    /**
     * Reads YAML from a character stream into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromYaml(Reader input, Class<T> clazz) {
        return (T) yamlBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads YAML from a character stream into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromYaml(Reader input, TypeReference<T> type) {
        return (T) yamlBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads YAML from a character stream into the default structural object model.
     */
    public Object fromYaml(Reader input) {
        return fromYaml(input, Object.class);
    }

    /**
     * Reads YAML text into the requested target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromYaml(String input, Class<T> clazz) {
        return (T) yamlBinder.readNode(input, Asserts.notNull(clazz, "clazz"));
    }

    /**
     * Reads YAML text into the requested generic target type.
     */
    @SuppressWarnings("unchecked")
    public <T> T fromYaml(String input, TypeReference<T> type) {
        return (T) yamlBinder.readNode(input, Asserts.notNull(type, "type").getType());
    }

    /**
     * Reads YAML text into the default structural object model.
     */
    public Object fromYaml(String input) {
        return fromYaml(input, Object.class);
    }

    /**
     * Writes a value as YAML to a character stream.
     */
    public void toYaml(Writer output, Object node) {
        yamlBinder.writeNode(output, node);
    }

    /**
     * Serializes a value to a YAML string.
     */
    public String toYamlString(Object node) {
        return yamlBinder.writeNodeAsString(node);
    }

    /**
     * Serializes a value to YAML bytes.
     */
    public byte[] toYamlBytes(Object node) {
        return yamlBinder.writeNodeAsBytes(node);
    }



    /*
     * --------------------------------------------------------------
     * Mapping
     * --------------------------------------------------------------
     */

    /**
     * Converts an existing OBNT value into the requested target type.
     * <p>
     * Uses {@link NodeMapper} for structural conversion. Compatible values may
     * be reused, so mutable source structures can be shared with the result.
     * Optional targets wrap converted contents; explicit null becomes empty.
     * Object targets retain the source representation.
     * Use {@link #deepConvert(Object, Class)} to copy supported nested structures.
     */
    @SuppressWarnings("unchecked")
    public <T> T convert(Object node, Class<T> clazz) {
        return (T) NodeMapper.convert(node, Asserts.notNull(clazz, "clazz"), false, nodeConfig);
    }

    /**
     * Converts an existing OBNT value into the requested generic target type.
     * <p>
     * Uses {@link NodeMapper} for structural conversion. Compatible values may
     * be reused, so mutable source structures can be shared with the result.
     * Parameterized Optional targets convert their declared content types.
     * Use {@link #deepConvert(Object, TypeReference)} to copy supported nested structures.
     */
    @SuppressWarnings("unchecked")
    public <T> T convert(Object node, TypeReference<T> type) {
        return (T) NodeMapper.convert(node, Asserts.notNull(type, "type").getType(), false, nodeConfig);
    }

    /**
     * Converts an existing OBNT value into the requested target type, copying
     * supported nested structures recursively. {@code @NodeValue} types use
     * their configured value-copy behavior.
     *
     * @see #convert(Object, Class)
     */
    @SuppressWarnings("unchecked")
    public <T> T deepConvert(Object node, Class<T> clazz) {
        return (T) NodeMapper.convert(node, Asserts.notNull(clazz, "clazz"), true, nodeConfig);
    }

    /**
     * Converts an existing OBNT value into the requested generic target type,
     * copying supported nested structures recursively. {@code @NodeValue} types
     * use their configured value-copy behavior.
     *
     * @see #convert(Object, TypeReference)
     */
    @SuppressWarnings("unchecked")
    public <T> T deepConvert(Object node, TypeReference<T> type) {
        return (T) NodeMapper.convert(node, Asserts.notNull(type, "type").getType(), true, nodeConfig);
    }

    /**
     * Creates a recursive copy of supported OBNT structures, retaining the
     * source's runtime type. Optional wrappers are retained and their reference
     * contents are copied recursively. Returns {@code null} for a null source.
     * <p>
     * Delegates to {@link NodeMapper#convert(Object, java.lang.reflect.Type, boolean, NodeConfig)}
     * with deep copying enabled. Unsupported values,
     * including external mutable containers without a deep-copy implementation,
     * fail with {@link org.sjf4j.exception.BindingException}.
     */
    @SuppressWarnings("unchecked")
    public <T> T deepCopy(T node) {
        if (node == null) return null;
        return (T) NodeMapper.convert(node, node.getClass(), true, nodeConfig);
    }

    /**
     * Converts a value into the backend-neutral raw OBNT representation.
     * <p>
     * Supported containers and POJOs are traversed into raw object/array/value
     * representations. {@code @NodeValue} types are encoded by their configured
     * value binding; scalar raw values may be returned unchanged.
     * Optional wrappers are recursively removed, and empty wrappers become null.
     */
    public Object convertToRaw(Object node) {
        return NodeMapper.convertToRaw(node, nodeConfig);
    }


    /*
     * --------------------------------------------------------------
     * Properties Binding
     * --------------------------------------------------------------
     */

    /**
     * Reads flat {@link Properties} data into the default object node representation.
     */
    public Object fromProperties(Properties props) {
        return propertiesBinder.readNode(props);
    }

    /**
     * Reads flat {@link Properties} data into the requested target type.
     */
    public <T> T fromProperties(Properties props, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        JsonObject jo = propertiesBinder.readNode(props);
        return convert(jo, clazz);
    }

    /**
     * Reads flat {@link Properties} data into the requested generic target type.
     */
    public <T> T fromProperties(Properties props, TypeReference<T> type) {
        Asserts.notNull(type, "type");
        JsonObject jo = propertiesBinder.readNode(props);
        return convert(jo, type);
    }

    /**
     * Flattens a value into standard Java {@link Properties}.
     */
    public Properties toProperties(Object node) {
        Properties props = new Properties();
        propertiesBinder.writeNode(props, node);
        return props;
    }

    /*
     * --------------------------------------------------------------
     * Builder
     * --------------------------------------------------------------
     */

    /**
     * Configures binder providers and runtime value-format settings for a new
     * {@link Sjf4j} instance. Calling {@link #build()} does not modify the
     * shared {@link Sjf4j#global()} instance.
     */
    public static final class Builder {
        private BinderProvider jsonProvider;
        private BinderProvider yamlProvider;
        private PropertiesBinder propertiesBinder;

        private final Map<Class<?>, String> valueFormats = new LinkedHashMap<>();
        private boolean includeNulls = true;
        private boolean exactNumbers;
        private boolean allowUnknownProperties = true;
        private boolean allowNullProperties = true;

        /**
         * Creates a builder with framework-default binder providers and runtime settings.
         */
        public Builder() {}

        /**
         * Creates a builder initialized from an existing runtime instance.
         * <p>
         * This copies binder providers and the current {@link NodeConfig}
         * settings so callers can derive a slightly adjusted runtime.
         */
        public Builder(Sjf4j sjf4j) {
            Asserts.notNull(sjf4j, "sjf4j");
            this.jsonProvider = sjf4j.jsonProvider;
            this.yamlProvider = sjf4j.yamlProvider;
            this.propertiesBinder = sjf4j.propertiesBinder;
            sjf4j.nodeConfig.copyValueFormatsTo(this.valueFormats);
            this.includeNulls = sjf4j.nodeConfig.includeNulls;
            this.exactNumbers = sjf4j.nodeConfig.exactNumbers;
            this.allowUnknownProperties = sjf4j.nodeConfig.allowUnknownProperties;
            this.allowNullProperties = sjf4j.nodeConfig.allowNullProperties;
        }

        /**
         * Overrides the provider used to create the runtime JSON binder.
         * <p>
         * This controls which JSON backend implementation the instance uses, such as
         * Jackson, Gson, Fastjson2, or a custom binder.
         */
        public Builder jsonProvider(BinderProvider provider) {
            Asserts.notNull(provider, "provider");
            if (!Format.JSON.equals(provider.format())) {
                throw new IllegalArgumentException(
                        "expected JSON binder provider, but format was '" + provider.format() + "'");
            }
            this.jsonProvider = provider;
            return this;
        }

        /**
         * Overrides the factory used to create this runtime's JSON binder.
         * The supplied factory receives this runtime's immutable {@link NodeConfig}.
         *
         * <p>For example, use {@code SimpleJsonBinder::new} to select the built-in
         * JSON implementation explicitly, regardless of other available backends.</p>
         */
        public Builder jsonBinder(Function<NodeConfig, ? extends Binder<?, ?>> factory) {
            Asserts.notNull(factory, "factory");
            this.jsonProvider = BinderProvider.of(Format.JSON, 0, factory);
            return this;
        }

        /**
         * Overrides the provider used to create the runtime YAML binder.
         */
        public Builder yamlProvider(BinderProvider provider) {
            Asserts.notNull(provider, "provider");
            if (!Format.YAML.equals(provider.format())) {
                throw new IllegalArgumentException(
                        "expected YAML binder provider, but format was '" + provider.format() + "'");
            }
            this.yamlProvider = provider;
            return this;
        }

        /**
         * Overrides the binder used to read and write Java Properties.
         */
        public Builder propertiesBinder(PropertiesBinder propertiesBinder) {
            Asserts.notNull(propertiesBinder, "propertiesBinder");
            this.propertiesBinder = propertiesBinder;
            return this;
        }


        /**
         * Registers the default named {@code ValueCodec} format for a value type.
         * <p>
         * This runtime-level default is used when a field or creator parameter does not
         * explicitly declare its own {@code valueFormat}.
         */
        public Builder valueFormat(Class<?> valueType, String valueFormat) {
            Class<?> checkedValueType = Asserts.notNull(valueType, "valueType");
            if (checkedValueType.isPrimitive()) {
                throw new IllegalArgumentException("valueFormat does not support primitive type '"
                        + checkedValueType.getName() + "'; use boxed type '"
                        + Types.box(checkedValueType).getName() + "'");
            }
            valueFormats.put(checkedValueType, Asserts.notNull(valueFormat, "valueFormat"));
            return this;
        }

        /**
         * Controls omission of null-valued object members during serialization.
         * <p>
         * When {@code false}, Java {@code null} members in Maps and JsonObjects,
         * and null-valued POJO properties, are omitted. For external object trees that do not implement
         * {@link java.util.Map}, native JSON null members are also omitted.
         * External objects implementing Map (such as JSON-P objects) use the
         * ordinary Map rule: non-null native null sentinels are retained.
         * <p>
         * Null array elements and root null values are always written.
         * The default is {@code true}.
         */
        public Builder includeNulls(boolean includeNulls) {
            this.includeNulls = includeNulls;
            return this;
        }

        /**
         * Preserves exact decimal values when binding to Number, Object, or
         * untyped object/array members. Decimal and exponent literals use
         * BigDecimal; integral literals retain the backend's integral types.
         * Explicit numeric target types are not affected. Defaults to false.
         */
        public Builder exactNumbers(boolean exactNumbers) {
            this.exactNumbers = exactNumbers;
            return this;
        }

        /** Whether input may contain unmapped properties not retained as dynamic members. */
        public Builder allowUnknownProperties(boolean allowUnknownProperties) {
            this.allowUnknownProperties = allowUnknownProperties;
            return this;
        }

        /** Whether an explicitly present declared input property may be null. */
        public Builder allowNullProperties(boolean allowNullProperties) {
            this.allowNullProperties = allowNullProperties;
            return this;
        }

        /**
         * Builds a new isolated {@link Sjf4j} runtime from the current builder state.
         */
        public Sjf4j build() {
            return new Sjf4j(this);
        }
    }
}
