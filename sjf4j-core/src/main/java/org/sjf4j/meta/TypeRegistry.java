package org.sjf4j.meta;

import org.sjf4j.JsonObject;
import org.sjf4j.NodeKind;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.exception.BindingException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.util.Types;
import org.sjf4j.value.PatternedValueCodec;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.value.ValueSet;
import org.sjf4j.value.ValueRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;


/**
 * Central registry for SJF4J type metadata.
 * <p>
 * {@code TypeRegistry} analyzes Java classes once and caches the structural
 * {@link TypeInfo} later used by reads, writes, conversion, copying, and
 * traversal. It classifies a class as a native Optional wrapper, value codec,
 * {@code @OneOf} type, supported container, or object binding.
 * Cached metadata is not updated by later {@link ValueRegistry} registrations.
 *
 * <p>Most application code does not need to call this class directly, but its
 * metadata model defines the runtime binding semantics used across
 * {@link Nodes}, {@link Sjf4j}, binders, and structural processing.
 */
public final class TypeRegistry {
    /**
     * Global cache of analyzed type metadata; entries are not invalidated by
     * later {@link ValueRegistry} registrations.
     */
    private static final Map<Class<?>, TypeInfo> TYPE_INFO_CACHE = new ConcurrentHashMap<>();

    static {
        TYPE_INFO_CACHE.put(Optional.class, new TypeInfo(Optional.class, NodeKind.OPTIONAL));
        TYPE_INFO_CACHE.put(OptionalInt.class, new TypeInfo(OptionalInt.class, NodeKind.OPTIONAL_INT));
        TYPE_INFO_CACHE.put(OptionalLong.class, new TypeInfo(OptionalLong.class, NodeKind.OPTIONAL_LONG));
        TYPE_INFO_CACHE.put(OptionalDouble.class, new TypeInfo(OptionalDouble.class, NodeKind.OPTIONAL_DOUBLE));
        TYPE_INFO_CACHE.put(Character.class, TypeInfo.NONE);
        TYPE_INFO_CACHE.put(Void.class, TypeInfo.NONE);
    }


    /**
     * Returns cached metadata for a class, registering it when necessary.
     * <p>
     * This is the main entry point for runtime classification of user types.
     * The returned {@link TypeInfo} may be {@linkplain TypeInfo#isNone() none}
     * when the class has no SJF4J-managed metadata.
     *
     * @param clazz the class to classify
     * @return the resolved metadata or {@link TypeInfo#NONE}
     */
    public static TypeInfo registerTypeInfo(Class<?> clazz) {
        return registerTypeInfo(clazz, false);
    }

    /**
     * Returns type metadata and optionally requires an object binding.
     * <p>
     * Resolution order is: common metadata-free types, cache hit (including
     * pre-registered Optional wrappers), uncommon scalar types, standard Java
     * collections, ServiceLoader-discovered external node,
     * {@code @NodeValue}/registered codec, {@code @OneOf}, object analysis,
     * then the none marker.
     *
     * @param clazz the class to classify
     * @param requirePojo whether to reject classes without object binding
     * @return the resolved metadata or {@link TypeInfo#NONE}
     * @throws BindingException if object binding is required but unavailable
     */
    public static TypeInfo registerTypeInfo(Class<?> clazz, boolean requirePojo) {
        if (ReflectUtil.isFastNoneType(clazz)) {
            if (requirePojo) {
                throw new BindingException("class '" + Types.name(clazz) + "' is not a POJO");
            }
            return TypeInfo.NONE;
        }

        TypeInfo ti = TYPE_INFO_CACHE.get(clazz);
        if (ti != null) {
            if (requirePojo && ti.pojoInfo == null) {
                throw new BindingException("class '" + clazz.getName() + "' is not a POJO");
            }
            return ti;
        }

        // Uncommon scalar subclasses cannot be enumerated in the static cache.
        if (Number.class.isAssignableFrom(clazz) || Enum.class.isAssignableFrom(clazz)) {
            if (requirePojo) {
                throw new BindingException("class '" + Types.name(clazz) + "' is not a POJO");
            }
            return TypeInfo.NONE;
        }

        // Concrete Java containers take precedence over external adapters.
        // Map/List/Set interfaces have already returned NONE via isFastNoneType().
        ContainerInfo ci = ReflectUtil.analyzeContainer(clazz);
        if (ci != null) {
            // Map/List classification wins. Cache native operations such as copy
            // when direct Java construction is unavailable.
            if (ci.noArgsCtorHandle == null) {
                ExternalNode<?, ?> adapter = ExternalRegistry.resolve(clazz);
                if (adapter != null) {
                    ci = new ContainerInfo(clazz, ci.kind,
                            ci.noArgsCtorHandle, ci.noArgsCtorLambda, adapter);
                }
            }
            if (requirePojo) {
                throw new BindingException("class '" + clazz.getName() + "' is a container node, not a POJO");
            }
            ti = new TypeInfo(clazz, null, null, ci, null, null);
            TYPE_INFO_CACHE.put(clazz, ti);
            return ti;
        }

        ExternalNode<?, ?> externalNode = ExternalRegistry.resolve(clazz);
        if (externalNode != null) {
            if (requirePojo) {
                throw new BindingException("class '" + clazz.getName() + "' is an external node, not a POJO");
            }
            ti = new TypeInfo(clazz, null, null, null, null, externalNode);
            TYPE_INFO_CACHE.put(clazz, ti);
            return ti;
        }

        ValueSet valueSet = ValueRegistry.resolve(clazz);
        if (valueSet != null) {
            if (requirePojo) {
                throw new BindingException("class '" + clazz.getName() + "' is a value node, not a POJO");
            }
            ti = new TypeInfo(clazz, valueSet, null, null, null, null);
            TYPE_INFO_CACHE.put(clazz, ti);
            return ti;
        }

        OneOf ann = clazz.getAnnotation(OneOf.class);
        if (ann != null) {
            OneOfInfo oneOfInfo = ReflectUtil.analyzeOneOf(clazz, ann);
            ti = new TypeInfo(clazz, null, oneOfInfo, null, null, null);
            TYPE_INFO_CACHE.put(clazz, ti);
            return ti;
        }

        PojoInfo pi = ReflectUtil.analyzePojo(clazz, requirePojo);
        if (pi != null) {
            ti = new TypeInfo(clazz, null, null, null, pi, null);
            TYPE_INFO_CACHE.put(clazz, ti);
            return ti;
        }

        TYPE_INFO_CACHE.put(clazz, TypeInfo.NONE);
        return TypeInfo.NONE;
    }


    /*
     * --------------------------------------------------------------
     * NodeValue
     * --------------------------------------------------------------
     */

    /**
     * Returns value codec metadata for a class and default or named format.
     */
    public static ValueInfo requireRegisteredValueInfo(Class<?> clazz, String valueFormat) {
        TypeInfo ti = registerTypeInfo(clazz);
        return ti.requireValueInfo(valueFormat);
    }

    /**
     * Resolves an explicit property codec selection. A pattern takes precedence
     * over the named variant, matching @NodeProperty runtime semantics.
     * Call once per generated binder codec field, never inside a value loop.
     */
    public static ValueInfo requireRegisteredValueInfo(Class<?> clazz, String valueFormat,
                                                       String valuePattern) {
        if (valuePattern == null || valuePattern.isEmpty()) {
            return requireRegisteredValueInfo(clazz, valueFormat);
        }
        ValueInfo base = requireRegisteredValueInfo(clazz, null);
        if (!(base.codec instanceof PatternedValueCodec)) {
            throw new BindingException("type '" + clazz.getName()
                    + "' does not support valuePattern; its ValueCodec does not implement "
                    + PatternedValueCodec.class.getName());
        }
        ValueCodec<?, ?> patterned =
                ((PatternedValueCodec<?, ?>) base.codec).withPattern(valuePattern);
        return new ValueInfo(valuePattern, patterned.valueClazz(), patterned.rawClazz(),
                patterned, null, null, null);
    }



    /*
     * --------------------------------------------------------------
     * POJO
     * --------------------------------------------------------------
     */

    /**
     * Returns object binding metadata or throws when the class cannot be bound as an object.
     */
    public static PojoInfo requireRegisteredPojoInfo(Class<?> clazz) {
        return registerTypeInfo(clazz, true).pojoInfo;
    }


    /**
     * Returns a map container. For {@link Map} and {@link LinkedHashMap}, a
     * positive {@code size} preallocates for that many entries; {@code 0} uses
     * the default allocation. Only directly populatable Java containers are
     * supported.
     */
    @SuppressWarnings("unchecked")
    public static <T> Map<String, T> newMapContainer(Class<?> mapClazz, int size, boolean fallback) {
        if (mapClazz == Map.class || mapClazz == LinkedHashMap.class) {
            return size == 0 ? new LinkedHashMap<>() : new LinkedHashMap<>(_linkedHashCapacity(size));
        }
        if (mapClazz == null || mapClazz == Object.class) {
            return new LinkedHashMap<>();
        }
        ContainerInfo ci = registerTypeInfo(mapClazz).containerInfo;
        if (ci == null || ci.kind != NodeKind.OBJECT_MAP || ci.noArgsCtorHandle == null) {
            if (fallback) {
                return new LinkedHashMap<>();
            }
            throw new BindingException("unsupported Map target type '" + mapClazz.getName() + "'");
        }
        return (Map<String, T>) ci.newContainer();
    }

    /**
     * Returns a list container. For {@link List} and {@link ArrayList}, a
     * positive {@code size} preallocates for that many entries; {@code 0} uses
     * the default allocation. Only directly populatable Java containers are supported.
     */
    @SuppressWarnings("unchecked")
    public static <T> List<T> newListContainer(Class<?> listClazz, int size, boolean fallback) {
        if (listClazz == List.class || listClazz == ArrayList.class) {
            return size > 0 ? new ArrayList<>(size) : new ArrayList<>();
        }
        if (listClazz == null || listClazz == Object.class) {
            return new ArrayList<>();
        }
        ContainerInfo ci = registerTypeInfo(listClazz).containerInfo;
        if (ci == null || ci.kind != NodeKind.ARRAY_LIST || ci.noArgsCtorHandle == null) {
            if (fallback) {
                return new ArrayList<>();
            }
            throw new BindingException("unsupported List target type '" + listClazz.getName() + "'");
        }
        return (List<T>) ci.newContainer();
    }

    /**
     * Returns a set container. For {@link Set} and {@link LinkedHashSet}, a
     * positive {@code size} preallocates for that many entries; {@code 0} uses
     * the default allocation.
     */
    @SuppressWarnings("unchecked")
    public static <T> Set<T> newSetContainer(Class<?> setClazz, int size, boolean fallback) {
        if (setClazz == Set.class || setClazz == LinkedHashSet.class) {
            return size == 0 ? new LinkedHashSet<>() : new LinkedHashSet<>(_linkedHashCapacity(size));
        }
        if (setClazz == null || setClazz == Object.class) {
            return new LinkedHashSet<>();
        }
        ContainerInfo ci = registerTypeInfo(setClazz).containerInfo;
        if (ci == null || ci.kind != NodeKind.ARRAY_SET || ci.noArgsCtorHandle == null) {
            if (fallback) {
                return new LinkedHashSet<>();
            }
            throw new BindingException("unsupported Set target type '" + setClazz.getName() + "'");
        }
        return (Set<T>) ci.newContainer();
    }

    private static int _linkedHashCapacity(int size) {
        if (size <= 12) return 16;
        long capacity = ((long) size * 4 + 2) / 3;
        return capacity >= (1 << 30) ? 1 << 30 : (int) capacity;
    }


    public static class PojoCreationSession {
        private final CreatorInfo creatorInfo;
        private final int pendingCapacity;
        private Object pojo;
        private Object[] args;
        private boolean[] argAssigned;
        private int remainingArgs;
        private PropertyInfo[] pendingProperties;
        private Object[] pendingFieldValues;
        private int pendingFieldSize;
        private String[] pendingNames;
        private Object[] pendingNameValues;
        private int pendingNameSize;

        public PojoCreationSession(CreatorInfo creatorInfo, int pendingCapacity) {
            this.creatorInfo = creatorInfo;
            this.pendingCapacity = Math.max(pendingCapacity, 6);
            if (creatorInfo.hasNoArgsCreator()) {
                this.pojo = creatorInfo.newPojoNoArgs();
                return;
            }
            int argCount = creatorInfo.argNames == null ? 0 : creatorInfo.argNames.length;
            this.args = new Object[argCount];
            this.argAssigned = new boolean[argCount];
            this.remainingArgs = argCount;
        }

        public void acceptCtorArg(int argIndex, Object value) {
            if (args == null || argIndex < 0) return;
            if (argAssigned[argIndex]) {
                String argName = creatorInfo.argNames != null && argIndex < creatorInfo.argNames.length
                        ? creatorInfo.argNames[argIndex]
                        : String.valueOf(argIndex);
                throw new BindingException("duplicate creator argument assignment for '" + argName + "'");
            }
            argAssigned[argIndex] = true;
            args[argIndex] = value;
            if (--remainingArgs == 0 && pojo == null) {
                pojo = creatorInfo.newPojoWithArgs(args);
                _replayPendingProperties();
                _replayPendingJsonEntries();
            }
        }

        public void acceptProperty(PropertyInfo propertyInfo, Object value) {
            if (pojo != null) {
                propertyInfo.invokeSetterIfPresent(pojo, value);
            } else {
                _ensurePendingPropertyCapacity();
                pendingProperties[pendingFieldSize] = propertyInfo;
                pendingFieldValues[pendingFieldSize] = value;
                pendingFieldSize++;
            }
        }

        public void acceptDynamic(String key, Object value) {
            if (pojo != null) {
                ((JsonObject) pojo).put(key, value);
            } else {
                _ensurePendingNameCapacity();
                pendingNames[pendingNameSize] = key;
                pendingNameValues[pendingNameSize] = value;
                pendingNameSize++;
            }
        }

        public Object finish() {
            if (pojo == null) {
                pojo = creatorInfo.newPojoWithArgs(args);
            }
            _replayPendingProperties();
            _replayPendingJsonEntries();
            return pojo;
        }

        private void _replayPendingProperties() {
            if (pendingFieldSize == 0) return;
            for (int i = 0; i < pendingFieldSize; i++) {
                pendingProperties[i].invokeSetterIfPresent(pojo, pendingFieldValues[i]);
            }
            pendingFieldSize = 0;
        }

        private void _replayPendingJsonEntries() {
            if (pendingNameSize == 0) return;
            JsonObject jo = (JsonObject) pojo;
            for (int i = 0; i < pendingNameSize; i++) {
                jo.put(pendingNames[i], pendingNameValues[i]);
            }
            pendingNameSize = 0;
        }

        private void _ensurePendingPropertyCapacity() {
            if (pendingProperties == null || pendingFieldValues == null) {
                int cap = pendingCapacity;
                pendingProperties = new PropertyInfo[cap];
                pendingFieldValues = new Object[cap];
                return;
            }
            if (pendingFieldSize < pendingProperties.length) return;
            int newCap = pendingProperties.length << 1;
            PropertyInfo[] newProperties = new PropertyInfo[newCap];
            Object[] newValues = new Object[newCap];
            System.arraycopy(pendingProperties, 0, newProperties, 0, pendingFieldSize);
            System.arraycopy(pendingFieldValues, 0, newValues, 0, pendingFieldSize);
            pendingProperties = newProperties;
            pendingFieldValues = newValues;
        }

        private void _ensurePendingNameCapacity() {
            if (pendingNames == null || pendingNameValues == null) {
                int cap = pendingCapacity;
                pendingNames = new String[cap];
                pendingNameValues = new Object[cap];
                return;
            }
            if (pendingNameSize < pendingNames.length) return;
            int newCap = pendingNames.length << 1;
            String[] newNames = new String[newCap];
            Object[] newValues = new Object[newCap];
            System.arraycopy(pendingNames, 0, newNames, 0, pendingNameSize);
            System.arraycopy(pendingNameValues, 0, newValues, 0, pendingNameSize);
            pendingNames = newNames;
            pendingNameValues = newValues;
        }

    }

}
