package org.sjf4j.value;

import org.sjf4j.NodeKind;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueCopy;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.exception.BindingException;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.util.Invokers;
import org.sjf4j.util.Types;
import org.sjf4j.util.Optionals;
import org.sjf4j.util.Asserts;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global registry of value codecs.
 *
 * <p>Register custom codecs during application initialization, before metadata
 * for the codec type or dependent bindings is analyzed. The registry is shared
 * by all {@code Sjf4j} instances and later registrations do not update metadata
 * already cached by {@link TypeRegistry}.
 */
public final class ValueRegistry {
    private ValueRegistry() {}

    /* Immutable snapshots, with default selection resolved at registration. */
    private static final ConcurrentHashMap<Class<?>, ValueSet> VALUE_SETS = new ConcurrentHashMap<>();

    /**
     * Resolves codecs registered directly for a class or declared through {@code @NodeValue}.
     * Returns {@code null} when no codec set matches.
     */
    public static ValueSet resolve(Class<?> runtimeClazz) {
        Asserts.notNull(runtimeClazz, "runtimeClazz");

        ValueSet set = VALUE_SETS.get(runtimeClazz);
        if (set != null) return set;

        ValueInfo info = analyzeByAnnotation(runtimeClazz);
        if (info != null) return new ValueSet(info);

        ArrayDeque<Class<?>> types = new ArrayDeque<>();
        Set<Class<?>> visited = new HashSet<>();
        types.add(runtimeClazz);
        visited.add(runtimeClazz);
        for (int distance = 0; !types.isEmpty(); distance++) {
            ValueSet matched = null;
            Class<?> matchType = null;
            for (int count = types.size(); count > 0; count--) {
                Class<?> type = types.remove();
                set = VALUE_SETS.get(type);
                if (set != null) {
                    if (matched != null) {
                        throw new BindingException("ambiguous NodeValue for runtime type '" +
                                runtimeClazz.getName() + "': registered for '" + matchType.getName() +
                                "' and '" + type.getName() + "' at type distance " + distance + "'");
                    }
                    matched = set;
                    matchType = type;
                }

                Class<?> superclass = type.getSuperclass();
                if (superclass != null && visited.add(superclass)) types.add(superclass);
                for (Class<?> iface : type.getInterfaces()) {
                    if (visited.add(iface)) types.add(iface);
                }
            }
            if (matched != null) {
                return matched.forRuntimeClass(runtimeClazz);
            }
        }
        return null;
    }


    /**
     * Registers value codec metadata. Published sets are immutable snapshots.
     * Custom registrations must be completed during application initialization
     * before relevant metadata is analyzed.
     * The raw class must be a fixed supported type: String, Number, Boolean,
     * Map, or List. A JSON null is a runtime value and is not represented by
     * a raw class.
     *
     * @param forceDefault whether to replace the current default when a codec is already registered
     */
    public static void register(ValueInfo valueInfo, boolean forceDefault) {
        Asserts.notNull(valueInfo, "nodeValueInfo");
        validateRegistration(valueInfo);

        VALUE_SETS.compute(valueInfo.valueClazz, (valueClazz, previous) ->
                previous == null ? new ValueSet(valueInfo) : previous.append(valueInfo, forceDefault));
    }

    /**
     * Registers a codec using its declared value and raw classes. The same
     * application-initialization requirement as {@link #register(ValueInfo, boolean)} applies.
     * The raw class must be a fixed supported type: String, Number, Boolean,
     * Map, or List. A JSON null is a runtime value and is not represented by
     * a raw class.
     *
     * @param valueFormat the named format, or {@code null} for the default format
     * @param forceDefault whether to replace the current default when a codec is already registered
     */
    public static <N, R> void register(ValueCodec<N, R> codec, String valueFormat, boolean forceDefault) {
        Asserts.notNull(codec, "codec");

        Class<R> rawClazz = codec.rawClazz();
        Class<N> valueClazz = codec.valueClazz();

        ValueInfo info = new ValueInfo(valueFormat, valueClazz, rawClazz, codec, null, null, null);
        register(info, forceDefault);
    }

    /**
     * Codec raw types are restricted to the five supported wire shapes.
     * Plain NodeKind.isRaw() additionally includes Java scalar types such as
     * Character and Void, which are not valid codec raw declarations.
     */
    private static boolean supportedCodecRaw(Class<?> boxed) {
        return boxed == String.class || Number.class.isAssignableFrom(boxed) || boxed == Boolean.class
                || boxed == Map.class || boxed == List.class;
    }

    private static void validateRegistration(ValueInfo valueInfo) {
        Class<?> rawClazz = Asserts.notNull(valueInfo.rawClazz, "rawClazz");
        if (!supportedCodecRaw(rawClazz)) {
            throw new BindingException("invalid ValueCodec raw type '" + rawClazz.getName() +
                    "': expected a supported String, Number, Boolean, Map, or List type");
        }

        Class<?> valueClazz = Asserts.notNull(valueInfo.valueClazz, "valueClazz");
        if (NodeKind.plainOf(valueClazz) != NodeKind.UNKNOWN || Optionals.kindOf(valueClazz) != null) {
            throw new BindingException("cannot register ValueCodec for native OBNT type '" +
                    valueClazz.getName() + "'");
        }

    }


    // Register built-in codecs; optional providers are a separate concern.
    static {
        register(ValueCodec.URI_CODEC, "", false);
        register(ValueCodec.URL_CODEC, "", false);
        register(ValueCodec.UUID_CODEC, "standard", true);
        register(ValueCodec.CHARSET, "", false);
        register(ValueCodec.LOCALE, "", false);
        register(ValueCodec.CURRENCY, "", false);
        register(ValueCodec.ZONE_ID, "", false);
        register(ValueCodec.INSTANT_STR, "iso", true);
        register(ValueCodec.INSTANT_EPOCH_MILLIS, "epochMillis", false);
        register(ValueCodec.DURATION, "", false);
        register(ValueCodec.PERIOD, "", false);
        register(ValueCodec.PATH, "", false);
        register(ValueCodec.FILE, "", false);
        register(ValueCodec.PATTERN, "", false);
        register(ValueCodec.INET_ADDR, "", false);
        register(ValueCodec.DATE, "iso", true);
        register(ValueCodec.SQL_DATE, "iso", true);
        register(ValueCodec.SQL_TIME, "iso", true);
        register(ValueCodec.SQL_TIMESTAMP, "iso", true);
        register(ValueCodec.SQL_TIMESTAMP_EPOCH_MILLIS, "epochMillis", false);
        register(ValueCodec.LOCAL_DATE, "iso", true);
        register(ValueCodec.LOCAL_TIME, "iso", true);
        register(ValueCodec.LOCAL_DATE_TIME, "iso", true);
        register(ValueCodec.OFFSET_DATE_TIME, "iso", true);
        register(ValueCodec.ZONED_DATE_TIME, "iso", true);
        register(ValueCodec.OFFSET_TIME, "iso", true);
        register(ValueCodec.CALENDAR, "iso", true);
    }

    /**
     * Analyzes {@code @NodeValue} conversion methods on a class, returning
     * {@code null} if it is not annotated. Invalid declarations fail with
     * {@link BindingException}.
     */
    public static ValueInfo analyzeByAnnotation(Class<?> clazz) {
        if (!clazz.isAnnotationPresent(NodeValue.class)) return null;

        MethodHandle valueToRawHandle = null, rawToValueHandle = null, valueCopyHandle = null;
        MethodHandles.Lookup lookup = Invokers.resolveLookup(clazz);

        Class<?> current = clazz;
        while (current != null && current != Object.class &&
                (valueToRawHandle == null || rawToValueHandle == null || valueCopyHandle == null)) {
            for (Constructor<?> ctor : current.getDeclaredConstructors()) {
                // Decode
                if (ctor.isAnnotationPresent(RawToValue.class)) {
                    if (rawToValueHandle != null)
                        throw new BindingException("multiple @" + RawToValue.class.getName() +
                                " definitions found in " + clazz.getName());
                    try {
                        rawToValueHandle = lookup.unreflectConstructor(ctor);
                    } catch (IllegalAccessException e) {
                        throw new BindingException(e);
                    }
                }
            }

            for (Method m : current.getDeclaredMethods()) {
                if (m.isBridge()) continue;
                // Encode
                if (m.isAnnotationPresent(ValueToRaw.class)) {
                    if (valueToRawHandle != null)
                        throw new BindingException("multiple @" + ValueToRaw.class.getName() +
                                " definitions found in " + clazz.getName());
                    if (Modifier.isStatic(m.getModifiers()))
                        throw new BindingException("cannot use @" + ValueToRaw.class.getName() +
                                " on static methods in " + clazz.getName());
                    if (current != clazz) {
                        Method override = _findOverride(m, clazz);
                        if (override != null) { m = override; }
                    }
                    try {
                        valueToRawHandle = lookup.unreflect(m);
                        continue;
                    } catch (IllegalAccessException e) {
                        throw new BindingException(e);
                    }
                }
                // Decode
                if (m.isAnnotationPresent(RawToValue.class)) {
                    if (rawToValueHandle != null)
                        throw new BindingException("multiple @" + RawToValue.class.getName() +
                                " definitions found in " + clazz.getName());
                    if (!Modifier.isStatic(m.getModifiers()))
                        throw new BindingException("must use @" + RawToValue.class.getName() +
                                " on constructor or static methods in " + clazz.getName());
                    if (current != clazz) {
                        Method override = _findOverride(m, clazz);
                        if (override != null) { m = override; }
                    }
                    try {
                        rawToValueHandle = lookup.unreflect(m);
                    } catch (IllegalAccessException e) {
                        throw new BindingException(e);
                    }
                }
                // Copy
                if (m.isAnnotationPresent(ValueCopy.class)) {
                    if (valueCopyHandle != null)
                        throw new BindingException("multiple @" + ValueCopy.class.getName() +
                                " definitions found in " + clazz.getName());
                    if (Modifier.isStatic(m.getModifiers()))
                        throw new BindingException("cannot use @" + ValueCopy.class.getName() +
                                " on static methods in " + clazz.getName());
                    if (current != clazz) {
                        Method override = _findOverride(m, clazz);
                        if (override != null) { m = override; }
                    }
                    try {
                        valueCopyHandle = lookup.unreflect(m);
                    } catch (IllegalAccessException e) {
                        throw new BindingException(e);
                    }
                }
            }// for
            current = current.getSuperclass();
        }

        if (valueToRawHandle == null)
            throw new BindingException("missing @" + ValueToRaw.class.getName() + " method in " + clazz.getName());
        if (valueToRawHandle.type().parameterCount() != 1) {
            throw new BindingException("@" + ValueToRaw.class.getName() + " method must have no parameters, but found " +
                    (valueToRawHandle.type().parameterCount() - 1) + ", in " + clazz.getName());
        }
        Class<?> valueToRawReturnBoxed = Types.box(valueToRawHandle.type().returnType());
        if (!supportedCodecRaw(valueToRawReturnBoxed))
            throw new BindingException("@" + ValueToRaw.class.getName() + " method return invalid type " +
                    valueToRawReturnBoxed.getName() + " in " + clazz.getName() +
                    ". The return type must be a supported String, Number, Boolean, Map, or List type; " +
                    "JSON null is a value, not a declared raw type.");

        if (rawToValueHandle == null)
            throw new BindingException("missing @" + RawToValue.class.getName() + " method in " + clazz.getName());
        if (rawToValueHandle.type().parameterCount() != 1)
            throw new BindingException("@" + RawToValue.class.getName() +
                    " method must have exactly one parameter, but found " + rawToValueHandle.type().parameterCount());
        Class<?> rawToValueParamBoxed = Types.box(rawToValueHandle.type().parameterType(0));
        Class<?> rawToValueReturnClazz = rawToValueHandle.type().returnType();
        if (rawToValueParamBoxed != valueToRawReturnBoxed)
            throw new BindingException("@" + RawToValue.class.getName() + " method parameter type must match @" +
                    ValueToRaw.class.getName() + " return type. " + "Expected: " + valueToRawReturnBoxed.getName() +
                    ", Found: " + rawToValueParamBoxed.getName());
        if (rawToValueReturnClazz != clazz)
            throw new BindingException("@" + RawToValue.class.getName() + " method return type must be " +
                    clazz.getName() + ", but found " + rawToValueReturnClazz.getName());

        if (valueCopyHandle != null) {
            if (valueCopyHandle.type().parameterCount() != 1)
                throw new BindingException("@" + ValueCopy.class.getName() + " method must have no parameters, but found " +
                        (valueCopyHandle.type().parameterCount() + 1));
            Class<?> copyReturnClazz = valueCopyHandle.type().returnType();
            if (copyReturnClazz != clazz)
                throw new BindingException("@" + ValueCopy.class.getName() + " method return type must be " + clazz.getName() +
                        ", but found " + copyReturnClazz.getName());
        }

        return new ValueInfo("", clazz, valueToRawReturnBoxed, null,
                valueToRawHandle, rawToValueHandle, valueCopyHandle);
    }


    private static Method _findOverride(Method baseMethod, Class<?> clazz) {
        try {
            Method m = clazz.getDeclaredMethod(baseMethod.getName(), baseMethod.getParameterTypes());
            if (m.isBridge()) return null;
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }


}
