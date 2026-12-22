package org.sjf4j.binding;

import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.exception.BindingException;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.meta.OneOfInfo;
import org.sjf4j.util.Invokers;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.LazyTypeInfo;
import org.sjf4j.util.Types;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ObjIntConsumer;
import java.util.function.ObjLongConsumer;

/**
 * Precomputed parser for a settable POJO property. The incoming member name
 * has already been consumed; {@code parse()} consumes its value and assigns it
 * to the owning instance.
 */
@FunctionalInterface
public interface PropertyParser {

    void parse(StreamingParser parser, Object owner, Type ownerType, Class<?> ownerBoxed,
              NodeConfig config) throws IOException;


    @FunctionalInterface
    interface ObjBooleanConsumer<T> {
        void accept(T obj, boolean value);
    }

    @FunctionalInterface
    interface ObjByteConsumer<T> {
        void accept(T obj, byte value);
    }

    @FunctionalInterface
    interface ObjShortConsumer<T> {
        void accept(T obj, short value);
    }

    @FunctionalInterface
    interface ObjFloatConsumer<T> {
        void accept(T obj, float value);
    }

    @FunctionalInterface
    interface ObjCharConsumer<T> {
        void accept(T obj, char value);
    }


    /*
     * --------------------------------------------------------------
     * Create
     * --------------------------------------------------------------
     */

    /**
     * Selects a property parser once from its setter and resolved type metadata.
     * Returns {@code null} when no setter is available.
     */
    static PropertyParser create(String fieldName, Type fieldType, Class<?> fieldBoxed,
                                 boolean genericDependent, OneOfInfo oneOfInfo,
                                 MethodHandle setterHandle, BiConsumer<Object, Object> setterLambda,
                                 ValueInfo resolvedValueCodec,
                                 Type contentType, Class<?> contentBoxed,
                                 LazyTypeInfo typeInfo, LazyTypeInfo contentTypeInfo,
                                 MethodHandles.Lookup lookup) {

        if (setterHandle == null) {
            return null;
        }

        if (fieldBoxed == WireValue.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                WireValue value = parser.readWireValue();
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (genericDependent) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Type runtimeFieldType = Types.resolveMemberType(ownerType, ownerBoxed, fieldType);
                Object value = StreamingIO.readNode(parser, runtimeFieldType, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (oneOfInfo != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Object value = OneOfIO.readOneOf(parser, oneOfInfo, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (resolvedValueCodec != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Object value = StreamingIO.readValueCodec(parser, resolvedValueCodec, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        /*
         * --------------------------------------------------------------
         * Primitive fields
         * --------------------------------------------------------------
         */

        if (fieldType == int.class) {
            return _createForPrimitiveInt(fieldName, setterHandle, lookup);
        }
        if (fieldType == long.class) {
            return _createForPrimitiveLong(fieldName, setterHandle, lookup);
        }
        if (fieldType == double.class) {
            return _createForPrimitiveDouble(fieldName, setterHandle, lookup);
        }
        if (fieldType == float.class) {
            return _createForPrimitiveFloat(fieldName, setterHandle, lookup);
        }
        if (fieldType == byte.class) {
            return _createForPrimitiveByte(fieldName, setterHandle, lookup);
        }
        if (fieldType == short.class) {
            return _createForPrimitiveShort(fieldName, setterHandle, lookup);
        }
        if (fieldType == boolean.class) {
            return _createForPrimitiveBoolean(fieldName, setterHandle, lookup);
        }
        if (fieldType == char.class) {
            return _createForPrimitiveChar(fieldName, setterHandle, lookup);
        }

        /*
         * --------------------------------------------------------------
         * Containers
         * --------------------------------------------------------------
         */

        // Binding uses directly populated Map/List implementations only.
        // ExternalNode builders are reserved for NodeMapper conversions.

        if (Map.class.isAssignableFrom(fieldBoxed)) {
            Type valueType = contentType;
            Class<?> valueBoxed = contentBoxed;
            if ((fieldBoxed == Map.class || fieldBoxed == LinkedHashMap.class)
                    && valueType == Object.class) {
                return (parser, owner, ownerType, ownerBoxed, config) -> {
                    Object value = parser.readRawObject();
                    Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
                };
            }
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                TypeInfo valueTi = contentTypeInfo == null ? TypeInfo.NONE : contentTypeInfo.get();
                Object value = StreamingIO.readMap(parser, fieldType, fieldBoxed, valueType, valueBoxed, valueTi, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (fieldType == JsonObject.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Object value = StreamingIO.readJsonObject(parser, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (List.class.isAssignableFrom(fieldBoxed)) {
            Type elementType = contentType;
            Class<?> elementBoxed = contentBoxed;
            if ((fieldBoxed == List.class || fieldBoxed == ArrayList.class)
                    && elementType == Object.class) {
                return (parser, owner, ownerType, ownerBoxed, config) -> {
                    Object value = parser.readRawArray();
                    Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
                };
            }
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                TypeInfo elementTi = contentTypeInfo == null ? TypeInfo.NONE : contentTypeInfo.get();
                Object value = StreamingIO.readList(parser, fieldType, fieldBoxed, elementType, elementBoxed, elementTi, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (fieldType == JsonArray.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Object value = StreamingIO.readJsonArray(parser, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (Set.class.isAssignableFrom(fieldBoxed)) {
            Type elementType = contentType;
            Class<?> elementBoxed = contentBoxed;
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                TypeInfo elementTi = contentTypeInfo == null ? TypeInfo.NONE : contentTypeInfo.get();
                Object value = StreamingIO.readSet(parser, fieldType, fieldBoxed, elementType, elementBoxed, elementTi, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        if (fieldBoxed.isArray()) {
            Class<?> componentClazz = fieldBoxed.getComponentType();
            Class<?> componentBoxed = contentBoxed;
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                TypeInfo componentTi = contentTypeInfo == null ? TypeInfo.NONE : contentTypeInfo.get();
                Object value = StreamingIO.readArray(parser, fieldType, fieldBoxed, componentClazz, componentBoxed,
                        componentTi, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
            };
        }

        /*
         * --------------------------------------------------------------
         * Built-in scalar fast paths
         * --------------------------------------------------------------
         */

        if (fieldBoxed == String.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readString());
            };
        }
        if (fieldBoxed == Integer.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readInt());
            };
        }
        if (fieldBoxed == Long.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readLong());
            };
        }
        if (fieldBoxed == Double.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readDouble());
            };
        }
        if (fieldBoxed == Float.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readFloat());
            };
        }
        if (fieldBoxed == Short.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readShort());
            };
        }
        if (fieldBoxed == Byte.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readByte());
            };
        }
        if (fieldBoxed == Boolean.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readBoolean());
            };
        }
        if (fieldBoxed == Character.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readChar());
            };
        }
        if (fieldBoxed == Number.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner,
                        config.exactNumbers ? parser.readNumberExact() : parser.readNumber());
            };
        }
        if (fieldBoxed == BigInteger.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readBigInteger());
            };
        }
        if (fieldBoxed == BigDecimal.class) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, parser.readBigDecimal());
            };
        }
        if (fieldBoxed.isEnum()) {
            @SuppressWarnings("rawtypes")
            Class<? extends Enum> enumType = fieldBoxed.asSubclass(Enum.class);
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                Object enumValue = StreamingIO.readEnum(parser, fieldBoxed, config);
                Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, enumValue);
            };
        }

        // Resolve metadata lazily and reuse it for subsequent reads through StreamingIO.

        return (parser, owner, ownerType, ownerBoxed, config) -> {
            TypeInfo fieldTi = typeInfo == null ? TypeInfo.NONE : typeInfo.get();
            Object value = StreamingIO.readNode(parser, fieldType, fieldBoxed, fieldTi, config);
            Invokers.invokeSetter(fieldName, setterHandle, setterLambda, owner, value);
        };

    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static <T> Class<T> _castClass(Class clazz) {
        return (Class<T>) clazz;
    }


    static PropertyParser _createForPrimitiveInt(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjIntConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjIntConsumer.class), int.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readIntValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, int.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readIntValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveLong(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjLongConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjLongConsumer.class), long.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readLongValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, long.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readLongValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveDouble(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjDoubleConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjDoubleConsumer.class), double.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readDoubleValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, double.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readDoubleValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveFloat(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjFloatConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjFloatConsumer.class), float.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readFloatValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, float.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readFloatValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveShort(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjShortConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjShortConsumer.class), short.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readShortValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, short.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readShortValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveByte(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjByteConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjByteConsumer.class), byte.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readByteValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, byte.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readByteValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveBoolean(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjBooleanConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjBooleanConsumer.class), boolean.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readBooleanValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, boolean.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readBooleanValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }

    static PropertyParser _createForPrimitiveChar(String fieldName, MethodHandle setterHandle, MethodHandles.Lookup lookup) {
        ObjCharConsumer<Object> setterLambda = Invokers.createSetterLambda(lookup, setterHandle,
                _castClass(ObjCharConsumer.class), char.class);
        if (setterLambda != null) {
            return (parser, owner, ownerType, ownerBoxed, config) -> {
                setterLambda.accept(owner, parser.readCharValue());
            };
        }
        MethodHandle setter = setterHandle.asType(
                MethodType.methodType(void.class, Object.class, char.class));
        return (parser, receiver, ownerType, ownerRawClazz, config) -> {
            try {
                setter.invokeExact(receiver, parser.readCharValue());
            } catch (BindingException e) {
                throw e;
            } catch (Throwable e) {
                throw new BindingException("failed to bind value to field '" + fieldName +
                        "' of node type '" + Types.name(receiver) + "'", e);
            }
        };
    }


}
