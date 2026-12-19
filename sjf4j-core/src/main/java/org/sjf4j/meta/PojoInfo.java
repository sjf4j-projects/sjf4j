package org.sjf4j.meta;

import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.BindingException;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.binding.BackendCache;
import org.sjf4j.binding.PropertyParser;
import org.sjf4j.binding.PropertyGenerator;

import java.util.AbstractSet;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Cached binding metadata for an object type.
 *
 * <p>It describes construction, property access, naming, dynamic JSON-object
 * behavior, and whether the framework reader or writer is required.</p>
 */
public final class PojoInfo {
    private static final PropertyInfo[] NO_OPTIONAL_PROPERTIES = new PropertyInfo[0];
    public final Class<?> clazz;
    /** Nullable: an existing object can be accessed without a usable constructor. */
    public final CreatorInfo creatorInfo;

    public final boolean readDynamic;
    public final boolean writeDynamic;
    public final boolean isJojo;
    public final boolean isJajo;
    public final boolean hasParentScopeOneOf;

    public final Map<String, PropertyInfo> propertyLookup;

    public final PropertyInfo[] settableProperties;
    public final PropertyParser[] propertyParsers;

    public final PropertyInfo[] gettableProperties;
    public final PropertyInfo[] optionalProperties;
    public final PropertyGenerator[] propertyGenerators;

    /** Returns the constructor metadata required by object-creating operations. */
    public CreatorInfo requireCreatorInfo() {
        if (creatorInfo == null) {
            throw new BindingException("no usable creator for POJO '" + clazz.getName() + "'");
        }
        return creatorInfo;
    }

    /** Name matching for argument-based creators and parent-scope OneOf. */
    public final String[] creatorMatchNames;
    public final int[] creatorMatchArgs;
    public final PropertyInfo[] creatorMatchProperties;

    public final BackendCache[] backendCache = new BackendCache[Backend.values().length];

    /**
     * Creates object binding metadata.
     */
    public PojoInfo(Class<?> clazz, CreatorInfo creatorInfo,
                    boolean readDynamic,
                    boolean writeDynamic,
                    Map<String, PropertyInfo> propertyLookup,
                    PropertyInfo[] settableProperties,
                    PropertyParser[] propertyParsers,
                    PropertyInfo[] gettableProperties,
                    PropertyGenerator[] propertyGenerators) {
        this.clazz = clazz;
        this.creatorInfo = creatorInfo;
        this.readDynamic = readDynamic;
        this.writeDynamic = writeDynamic;
        this.isJojo = JsonObject.class.isAssignableFrom(clazz);
        this.isJajo = JsonArray.class.isAssignableFrom(clazz);

        boolean hasParentScopeOneOf = false;
        for (PropertyInfo propertyInfo : gettableProperties) {
            if (propertyInfo.oneOfInfo != null && propertyInfo.oneOfInfo.scope == OneOf.Scope.PARENT) {
                hasParentScopeOneOf = true;
                break;
            }
        }
        this.hasParentScopeOneOf = hasParentScopeOneOf;
        this.propertyLookup = propertyLookup;
        this.gettableProperties = gettableProperties;
        int optionalCount = 0;
        for (PropertyInfo property : gettableProperties) {
            if (property.optionalKind != null) optionalCount++;
        }
        this.optionalProperties = optionalCount == 0 ? NO_OPTIONAL_PROPERTIES : new PropertyInfo[optionalCount];
        if (optionalCount != 0) {
            int index = 0;
            for (PropertyInfo property : gettableProperties) {
                if (property.optionalKind != null) optionalProperties[index++] = property;
            }
        }
        this.settableProperties = settableProperties;
        this.propertyParsers = propertyParsers;
        this.propertyGenerators = propertyGenerators;

        if (creatorInfo != null && (hasParentScopeOneOf || !creatorInfo.hasNoArgsCreator())) {
            // Creator names and aliases take priority over declared properties.
            // Precompute index-aligned matcher names, argument indices, and properties.
            LinkedHashSet<String> keys = new LinkedHashSet<>();
            if (creatorInfo.argNames != null) {
                Collections.addAll(keys, creatorInfo.argNames);
            }
            if (creatorInfo.aliasMap != null) {
                keys.addAll(creatorInfo.aliasMap.keySet());
            }
            keys.addAll(propertyLookup.keySet());

            this.creatorMatchNames = keys.toArray(new String[0]);
            this.creatorMatchArgs = new int[creatorMatchNames.length];
            this.creatorMatchProperties = new PropertyInfo[creatorMatchNames.length];
            for (int i = 0; i < creatorMatchNames.length; i++) {
                String name = creatorMatchNames[i];
                int arg = creatorInfo.getArgIndexOrAlias(name);
                creatorMatchArgs[i] = arg;
                if (arg < 0) {
                    creatorMatchProperties[i] = propertyLookup.get(name);
                }
            }
        } else {
            this.creatorMatchNames = null;
            this.creatorMatchArgs = null;
            this.creatorMatchProperties = null;
        }
    }


    /** Counts present declared members; ordinary properties need no getter calls. */
    public int memberCount(Object receiver) {
        int count = gettableProperties.length;
        if (optionalProperties.length == 0) return count;
        for (PropertyInfo property : optionalProperties) {
            if (property.invokeGetter(receiver) == null) count--;
        }
        return count;
    }

    /** Iterates present declared members in declaration order. */
    public Iterator<Map.Entry<String, Object>> memberIterator(Object receiver) {
        if (optionalProperties.length == 0) {
            return new Iterator<Map.Entry<String, Object>>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < gettableProperties.length;
                }

                @Override
                public Map.Entry<String, Object> next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    PropertyInfo property = gettableProperties[index++];
                    return new AbstractMap.SimpleImmutableEntry<>(property.name, property.invokeGetter(receiver));
                }
            };
        }
        return new Iterator<Map.Entry<String, Object>>() {
            private int index;
            private Map.Entry<String, Object> next;

            @Override
            public boolean hasNext() {
                while (next == null && index < gettableProperties.length) {
                    PropertyInfo property = gettableProperties[index++];
                    Object value = property.invokeGetter(receiver);
                    if (property.isPresent(value)) {
                        next = new AbstractMap.SimpleImmutableEntry<>(property.name, value);
                    }
                }
                return next != null;
            }

            @Override
            public Map.Entry<String, Object> next() {
                if (!hasNext()) throw new NoSuchElementException();
                Map.Entry<String, Object> result = next;
                next = null;
                return result;
            }
        };
    }

    /** Iterates present names without reading ordinary property values. */
    public Iterator<String> memberNameIterator(Object receiver) {
        if (optionalProperties.length == 0) return gettablePropertyNameSet().iterator();
        return new Iterator<String>() {
            private int index;
            private String next;

            @Override
            public boolean hasNext() {
                while (next == null && index < gettableProperties.length) {
                    PropertyInfo property = gettableProperties[index++];
                    if (property.isPresentIn(receiver)) next = property.name;
                }
                return next != null;
            }

            @Override
            public String next() {
                if (!hasNext()) throw new NoSuchElementException();
                String result = next;
                next = null;
                return result;
            }
        };
    }

    /**
     * Returns a read-only key view of declared gettable property names.
     * Alias names are excluded.
     */
    public Set<String> gettablePropertyNameSet() {
        if (gettableProperties.length == 0) {
            return Collections.emptySet();
        }

        return new AbstractSet<String>() {
            @Override
            public Iterator<String> iterator() {
                return new Iterator<String>() {
                    private int index;

                    @Override
                    public boolean hasNext() {
                        return index < gettableProperties.length;
                    }

                    @Override
                    public String next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        return gettableProperties[index++].name;
                    }
                };
            }

            @Override
            public int size() {
                return gettableProperties.length;
            }

            @Override
            public boolean contains(Object key) {
                if (!(key instanceof String)) {
                    return false;
                }

                PropertyInfo property = getPropertyNoAlias((String) key);
                return property != null && property.gettable;
            }
        };
    }

    /**
     * Returns a declared property only when {@code key} is its primary name;
     * aliases accepted during binding are excluded from structural access.
     */
    public PropertyInfo getPropertyNoAlias(String key) {
        PropertyInfo propertyInfo = propertyLookup.get(key);
        if (propertyInfo != null && (propertyInfo.alias.length == 0 || propertyInfo.name.equals(key))) {
            return propertyInfo;
        }
        return null;
    }

    /** Returns the lazily created, reusable cache for the given backend. */
    public BackendCache backendCache(Backend backend) {
        int index = backend.ordinal();
        BackendCache cache = backendCache[index];
        if (cache == null) {
            cache = new BackendCache();
            backendCache[index] = cache;
        }
        return cache;
    }

}
