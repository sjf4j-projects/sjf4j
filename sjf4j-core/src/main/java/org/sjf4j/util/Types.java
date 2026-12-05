package org.sjf4j.util;

import org.sjf4j.exception.NodeException;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reflection type helpers used for generic resolution and raw class lookup.
 */
public final class Types {

    /**
     * Returns the class name of an object, or "null".
     */
    public static String name(Object object) {
        return (object == null) ? "null" :
                (object instanceof Class ? ((Class<?>) object).getName() : object.getClass().getName());
    }

    /**
     * Boxes a primitive class type.
     */
    public static Class<?> box(Class<?> clazz) {
        if (clazz == null) return Object.class;
        if (!clazz.isPrimitive()) return clazz;
        if (clazz == void.class) return Void.class;
        if (clazz == int.class) return Integer.class;
        if (clazz == long.class) return Long.class;
        if (clazz == double.class) return Double.class;
        if (clazz == float.class) return Float.class;
        if (clazz == boolean.class) return Boolean.class;
        if (clazz == char.class) return Character.class;
        if (clazz == byte.class) return Byte.class;
        if (clazz == short.class) return Short.class;
        throw new AssertionError(clazz);
    }

    /**
     * Resolves the raw class from a Type.
     */
    public static Class<?> rawClazz(Type type) {
        if (type == null) return Object.class;

        if (type instanceof Class) return (Class<?>) type;

        if (type instanceof ParameterizedType) return (Class<?>) ((ParameterizedType) type).getRawType();

        if (type instanceof GenericArrayType) {
            Type componentType = ((GenericArrayType) type).getGenericComponentType();
            Class<?> rawComponent = rawClazz(componentType);
            return Array.newInstance(rawComponent, 0).getClass();
        }

        if (type instanceof TypeVariable<?>) {
            TypeVariable<?> typeVar = (TypeVariable<?>) type;
            Type[] bounds = typeVar.getBounds();
            return rawClazz(bounds.length > 0 ? bounds[0] : Object.class);
        }

        if (type instanceof WildcardType) {
            WildcardType w = (WildcardType) type;
            Type[] upperBounds = w.getUpperBounds();
            return rawClazz(upperBounds.length > 0 ? upperBounds[0] : Object.class);
        }

        throw new NodeException("cannot resolve raw class from type: " + type);
    }

    /**
     * Resolves and boxes the raw class from a Type.
     */
    public static Class<?> rawBox(Type type) {
        return box(rawClazz(type));
    }

    /**
     * Resolves one Optional layer's declared content type, preserving nested
     * generic structure. Raw Optional has Object content; primitive wrappers
     * have boxed numeric content types.
     */
    public static Type optionalContentType(Type type) {
        if (type instanceof TypeVariable<?>) {
            Type[] bounds = ((TypeVariable<?>) type).getBounds();
            return optionalContentType(bounds.length == 0 ? Object.class : bounds[0]);
        }
        if (type instanceof WildcardType) {
            Type[] bounds = ((WildcardType) type).getUpperBounds();
            return optionalContentType(bounds.length == 0 ? Object.class : bounds[0]);
        }
        Class<?> raw = rawClazz(type);
        if (raw == Optional.class) {
            return type instanceof ParameterizedType
                    ? ((ParameterizedType) type).getActualTypeArguments()[0] : Object.class;
        }
        if (raw == OptionalInt.class) return Integer.class;
        if (raw == OptionalLong.class) return Long.class;
        if (raw == OptionalDouble.class) return Double.class;
        throw new NodeException("not an Optional type: " + type);
    }

    /**
     * Returns true when a type carries generic structure beyond a plain raw class.
     * <p>
     * Binding callers use this to avoid returning raw-compatible values too early:
     * parameterized containers/POJOs need traversal so their declared element or
     * member types are honored. Unbounded type variables and wildcards are treated
     * like {@code Object} and do not force traversal by themselves.
     */
    public static boolean hasGenericStructure(Type type) {
        if (type == null || type == Object.class || type instanceof Class<?>) {
            return false;
        }
        if (type instanceof ParameterizedType || type instanceof GenericArrayType) {
            return true;
        }
        if (type instanceof TypeVariable<?>) {
            Type[] bounds = ((TypeVariable<?>) type).getBounds();
            return bounds.length != 0 && (bounds.length != 1 || bounds[0] != Object.class);
        }
        if (type instanceof WildcardType) {
            WildcardType wildcardType = (WildcardType) type;
            Type[] lowerBounds = wildcardType.getLowerBounds();
            if (lowerBounds.length != 0) {
                return true;
            }
            Type[] upperBounds = wildcardType.getUpperBounds();
            return upperBounds.length != 0 && (upperBounds.length != 1 || upperBounds[0] != Object.class);
        }
        return false;
    }

    public static boolean containsTypeVariable(Type type) {
        if (type instanceof TypeVariable<?>) {
            return true;
        }
        if (type instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) type;
            for (Type arg : pt.getActualTypeArguments()) {
                if (containsTypeVariable(arg)) {
                    return true;
                }
            }
            Type owner = pt.getOwnerType();
            return containsTypeVariable(owner);
        }
        if (type instanceof GenericArrayType) {
            return containsTypeVariable(((GenericArrayType) type).getGenericComponentType());
        }
        if (type instanceof WildcardType) {
            WildcardType wt = (WildcardType) type;
            for (Type bound : wt.getUpperBounds()) {
                if (containsTypeVariable(bound)) {
                    return true;
                }
            }
            for (Type bound : wt.getLowerBounds()) {
                if (containsTypeVariable(bound)) {
                    return true;
                }
            }
        }
        return false;
    }


    // Cache for resolveTypeArgument results (only used for the recursive slow path)
    private static final ConcurrentHashMap<TypeArgKey, Type> TYPE_ARG_CACHE = new ConcurrentHashMap<>();

    private static final class TypeArgKey {
        final Type type;
        final Class<?> target;
        final int index;
        private final int hash;

        TypeArgKey(Type type, Class<?> target, int index) {
            this.type = type;
            this.target = target;
            this.index = index;
            this.hash = Objects.hash(type, target, index);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TypeArgKey)) return false;
            TypeArgKey that = (TypeArgKey) o;
            return index == that.index && target == that.target && type.equals(that.type);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /**
     * Resolves a generic type argument for a target supertype.
     * The {@code index} is zero-based.
     */
    public static Type resolveTypeArgument(Type type, Class<?> target, int index) {
        if (type == null || type == Object.class) return Object.class;
        if (type instanceof ParameterizedType) {
            ParameterizedType pt = ((ParameterizedType) type);
            if (pt.getRawType() == target) {
                Type[] args = pt.getActualTypeArguments();
                if (index < args.length) {
                    return args[index];
                }
                return Object.class;
            }
        }
        // Slow path: recursive resolution. Check/update cache.
        TypeArgKey key = new TypeArgKey(type, target, index);
        Type cached = TYPE_ARG_CACHE.get(key);
        if (cached != null) return cached;
        Map<TypeVariable<?>, Type> typeVarMap = new HashMap<>();
        Type result = resolve(type, target, index, typeVarMap);
        TYPE_ARG_CACHE.put(key, result);
        return result;
    }

    /**
     * Recursively resolves type arguments through inheritance.
     */
    private static Type resolve(Type type, Class<?> target, int index, Map<TypeVariable<?>, Type> typeVarMap) {
        if (type instanceof Class<?>) {
            Class<?> clazz = (Class<?>) type;

            // 1. Check if current class is the target
            if (clazz == target) {
                TypeVariable<? extends Class<?>>[] vars = clazz.getTypeParameters();
                if (index < vars.length) {
                    return substitute(vars[index], typeVarMap);
                }
                return Object.class;
            }

            // 2. Iterate through interfaces
            for (Type itf : clazz.getGenericInterfaces()) {
                Type result = resolve(itf, target, index, typeVarMap);
                if (result != null) return result;
            }

            // 3. Iterate through superclass
            Type superType = clazz.getGenericSuperclass();
            if (superType != null) {
                return resolve(superType, target, index, typeVarMap);
            }

            return Object.class;
        }

        if (type instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) type;
            Class<?> raw = (Class<?>) pt.getRawType();

            // Establish substitution relationship for current class generic parameters
            TypeVariable<?>[] vars = raw.getTypeParameters();
            Type[] args = pt.getActualTypeArguments();
            for (int i = 0; i < vars.length; i++) {
                typeVarMap.put(vars[i], args[i]);
            }

            // 1. If target class is matched
            if (raw == target) {
                if (index < args.length) {
                    return substitute(args[index], typeVarMap);
                }
                return Object.class;
            }

            // 2. Search interfaces
            for (Type itf : raw.getGenericInterfaces()) {
                Type result = resolve(itf, target, index, typeVarMap);
                if (result != null) return result;
            }

            // 3. Search superclass
            Type superType = raw.getGenericSuperclass();
            if (superType != null) {
                return resolve(superType, target, index, typeVarMap);
            }

            return Object.class;
        }

        return Object.class;
    }

    /**
     * Substitutes type variables using current mapping.
     */
    private static Type substitute(Type type, Map<TypeVariable<?>, Type> map) {
        if (type instanceof TypeVariable<?>) {
            Type replacement = map.get(type);
            return replacement == null || replacement == type ? Object.class : substitute(replacement, map);
        }
        if (type instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) type;
            Type[] args = pt.getActualTypeArguments();
            Type[] replaced = new Type[args.length];

            for (int i = 0; i < args.length; i++) {
                replaced[i] = substitute(args[i], map);
            }

            return new ParameterizedTypeImpl(pt.getRawType(), replaced, pt.getOwnerType());
        }
        if (type instanceof GenericArrayType) {
            GenericArrayType gat = (GenericArrayType) type;
            Type ct = substitute(gat.getGenericComponentType(), map);
            return new GenericArrayTypeImpl(ct);
        }
        return type;
    }


    /**
     * Resolves a field generic type within a concrete owner type.
     */
    public static Type fieldType(Type type, Field field) {
        if (type == null || field == null) return Object.class;

        if (type instanceof ParameterizedType) {
            return resolveMemberType(type, (Class<?>) ((ParameterizedType) type).getRawType(), field.getGenericType());
        }

        return field.getGenericType();
    }

    /**
     * Resolves a member-declared type (field/ctor arg) against the target owner type.
     */
    public static Type resolveMemberType(Type ownerType, Class<?> ownerRawClass, Type memberType) {
        if (memberType == null) return Object.class;
        if (memberType instanceof Class<?>) return memberType;
        if (ownerType == null || ownerRawClass == null) return memberType;

        TypeVariable<?>[] typeVars = ownerRawClass.getTypeParameters();
        if (typeVars.length == 0) return memberType;

        // Raw owner type (no concrete generic args): treat unresolved vars as Object.
        if (!(ownerType instanceof ParameterizedType)) {
            if (memberType instanceof TypeVariable<?>) return Object.class;
            Map<TypeVariable<?>, Type> unresolved = new HashMap<>(typeVars.length);
            for (TypeVariable<?> typeVar : typeVars) unresolved.put(typeVar, Object.class);
            return resolveType(memberType, unresolved);
        }

        Map<TypeVariable<?>, Type> typeMap = new HashMap<>();
        for (int i = 0; i < typeVars.length; i++) {
            typeMap.put(typeVars[i], resolveTypeArgument(ownerType, ownerRawClass, i));
        }
        return resolveType(memberType, typeMap);
    }

    /**
     * Resolves nested type variables in a Type tree.
     */
    private static Type resolveType(Type type, Map<TypeVariable<?>, Type> typeMap) {
        if (type instanceof TypeVariable<?>) {
            Type replacement = typeMap.get(type);
            return replacement != null ? replacement : type;
        } else if (type instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) type;
            Type raw = pt.getRawType();
            Type[] args = pt.getActualTypeArguments();
            Type[] resolvedArgs = new Type[args.length];
            for (int i = 0; i < args.length; i++) {
                resolvedArgs[i] = resolveType(args[i], typeMap);
            }
            return new ParameterizedTypeImpl(raw, resolvedArgs, pt.getOwnerType());
        } else if (type instanceof GenericArrayType) {
            GenericArrayType gat = (GenericArrayType) type;
            Type component = resolveType(gat.getGenericComponentType(), typeMap);
            return new GenericArrayTypeImpl(component);
        } else if (type instanceof WildcardType) {
            return new WildcardTypeImpl(
                    ((WildcardType) type).getUpperBounds(),
                    ((WildcardType) type).getLowerBounds());
        } else {
            return type;
        }
    }


    /*
     * --------------------------------------------------------------
     * Class
     * --------------------------------------------------------------
     */

    /**
     * Simple immutable implementation of ParameterizedType.
     */
    public static class ParameterizedTypeImpl implements ParameterizedType {
        private final Type rawType;
        private final Type[] actualTypeArguments;
        private final Type ownerType;

        /**
         * Creates a parameterized type wrapper.
         */
        public ParameterizedTypeImpl(Type rawType, Type[] actualTypeArguments, Type ownerType) {
            this.rawType = rawType;
            this.actualTypeArguments = actualTypeArguments != null ? actualTypeArguments.clone() : new Type[0];
            this.ownerType = ownerType;
        }

        /**
         * Returns actual type arguments.
         */
        @Override
        public Type[] getActualTypeArguments() {
            return actualTypeArguments.clone();
        }

        /**
         * Returns raw type.
         */
        @Override
        public Type getRawType() {
            return rawType;
        }

        /**
         * Returns owner type.
         */
        @Override
        public Type getOwnerType() {
            return ownerType;
        }

        /**
         * Compares parameterized type structure.
         */
        @Override
        public boolean equals(Object other) {
            if (!(other instanceof ParameterizedType)) return false;
            ParameterizedType that = (ParameterizedType) other;
            return Objects.equals(rawType, that.getRawType())
                    && Objects.equals(ownerType, that.getOwnerType())
                    && Arrays.equals(actualTypeArguments, that.getActualTypeArguments());
        }

        /**
         * Computes hash for parameterized type structure.
         */
        @Override
        public int hashCode() {
            return Arrays.hashCode(actualTypeArguments)
                    ^ Objects.hashCode(rawType)
                    ^ Objects.hashCode(ownerType);
        }

        /**
         * Returns Java-like type name.
         */
        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            if (ownerType != null) {
                sb.append(ownerType.getTypeName()).append(".");
            }
            sb.append(((Class<?>) rawType).getName());
            if (actualTypeArguments != null && actualTypeArguments.length > 0) {
                sb.append("<");
                for (int i = 0; i < actualTypeArguments.length; i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(actualTypeArguments[i].getTypeName());
                }
                sb.append(">");
            }
            return sb.toString();
        }
    }

    /**
     * Simple immutable implementation of GenericArrayType.
     */
    public static class GenericArrayTypeImpl implements GenericArrayType {
        private final Type componentType;

        /**
         * Creates a generic array type wrapper.
         */
        public GenericArrayTypeImpl(Type componentType) {
            this.componentType = componentType;
        }

        /**
         * Returns generic component type.
         */
        @Override
        public Type getGenericComponentType() {
            return componentType;
        }

        /**
         * Compares generic array type structure.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof GenericArrayType
                    && Objects.equals(componentType, ((GenericArrayType) other).getGenericComponentType());
        }

        /**
         * Computes hash for generic array type.
         */
        @Override
        public int hashCode() {
            return Objects.hashCode(componentType);
        }

        /**
         * Returns Java-like array type name.
         */
        @Override
        public String toString() {
            return componentType.getTypeName() + "[]";
        }
    }

    /**
     * Simple immutable implementation of WildcardType.
     */
    public static class WildcardTypeImpl implements WildcardType {
        private final Type[] upperBounds;
        private final Type[] lowerBounds;

        /**
         * Creates a wildcard type wrapper.
         */
        public WildcardTypeImpl(Type[] upperBounds, Type[] lowerBounds) {
            this.upperBounds = upperBounds != null ? upperBounds.clone() : new Type[]{Object.class};
            this.lowerBounds = lowerBounds != null ? lowerBounds.clone() : new Type[0];
        }

        /**
         * Returns upper bounds.
         */
        @Override
        public Type[] getUpperBounds() {
            return upperBounds.clone();
        }

        /**
         * Returns lower bounds.
         */
        @Override
        public Type[] getLowerBounds() {
            return lowerBounds.clone();
        }

        /**
         * Compares wildcard bound structure.
         */
        @Override
        public boolean equals(Object other) {
            if (!(other instanceof WildcardType)) return false;
            WildcardType that = (WildcardType) other;
            return Arrays.equals(upperBounds, that.getUpperBounds())
                    && Arrays.equals(lowerBounds, that.getLowerBounds());
        }

        /**
         * Computes hash for wildcard bounds.
         */
        @Override
        public int hashCode() {
            return Arrays.hashCode(upperBounds) ^ Arrays.hashCode(lowerBounds);
        }

        /**
         * Returns Java-like wildcard type name.
         */
        @Override
        public String toString() {
            if (lowerBounds.length > 0) {
                return "? super " + lowerBounds[0].getTypeName();
            } else if (upperBounds.length == 1 && upperBounds[0] == Object.class) {
                return "?";
            } else {
                return "? extends " + upperBounds[0].getTypeName();
            }
        }
    }

}
