package org.sjf4j.binding;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.meta.CreatorInfo;
import org.sjf4j.meta.LazyTypeInfo;
import org.sjf4j.meta.CreatorState;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.meta.OneOfInfo;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Types;

import java.io.IOException;
import java.lang.reflect.Type;
import java.util.Arrays;

public final class OneOfIO {

    private static final int INITIAL_PENDING_CAPACITY = 4;

    /**
     * Reads one polymorphic node from the current stream position.
     * The caller owns document boundaries and parser lifecycle.
     */
    public static Object readOneOf(StreamingParser parser, OneOfInfo oneOfInfo,
                                   NodeConfig config) throws IOException {
        if (parser.peek() == JsonType.NULL) {
            parser.readIfNull();
            return null;
        }
        return oneOfInfo.hasDiscriminator
                ? readOneOfByDtor(parser, oneOfInfo, config)
                : readOneOfByJsonType(parser, oneOfInfo, config);
    }

    static Object readOneOfByJsonType(StreamingParser parser, OneOfInfo oneOfInfo,
                                      NodeConfig config) throws IOException {
        JsonType jsonType = parser.peek();
        LazyTypeInfo target = oneOfInfo.lazyTypeInfoByJsonType(jsonType);
        if (target != null) {
            return StreamingIO.readNode(parser, target.clazz, target.clazz, target.get(), config);
        }

        if (oneOfInfo.fallbackNull) {
            parser.skip();
            return null;
        }

        throw new BindingException("oneOf mapping does not support jsonType=" + jsonType +
                " for type '" + oneOfInfo.clazz.getName() + "'");
    }


    static Object readOneOfByDtor(StreamingParser parser, OneOfInfo oneOfInfo,
                                  NodeConfig config) throws IOException {
        if (oneOfInfo.scope != OneOf.Scope.CURRENT) {
            throw new BindingException("oneOf discriminator scope must be CURRENT here, but was " + oneOfInfo.scope);
        }

        final boolean fallbackNull = oneOfInfo.fallbackNull;
        if (parser.peek() != JsonType.OBJECT) {
            if (fallbackNull) {
                parser.skip();
                return null;
            }
            throw new BindingException("node must be an object, when OneOf has a CURRENT discriminator");
        }

        if (oneOfInfo.keyDiscriminator) {
            return _readByDtorKey(parser, oneOfInfo, config);
        }
        return _readByDtorPath(parser, oneOfInfo, config);
    }


    private static Object _readByDtorPath(StreamingParser parser, OneOfInfo oneOfInfo,
                                          NodeConfig config) throws IOException {
        return convertRawOneOf(parser.readRaw(config), oneOfInfo, config);
    }


    private static Object _readByDtorKey(StreamingParser parser, OneOfInfo oneOfInfo,
                                         NodeConfig config) throws IOException {
        final boolean fallbackNull = oneOfInfo.fallbackNull;
        final String discriminatorKey = oneOfInfo.discriminatorKey;
        String[] pendingNames = null;
        Object[] pendingValues = null;
        int pendingSize = 0;

        NameMatcher matcher = _cacheDiscriminatorMatcher(parser, oneOfInfo);
        parser.beginObject();
        int index;
        while ((index = parser.nextNameMatch(matcher, 0)) != NameMatcher.OBJECT_END) {
            if (index == 0) {
                Object discriminatorValue = parser.readRaw(config);
                if (discriminatorValue == null) {
                    if (fallbackNull) {
                        _skipRemainingObject(parser);
                        return null;
                    }
                    throw new BindingException("not found value for discriminator key '" + discriminatorKey + "'");
                }

                LazyTypeInfo target = oneOfInfo.lazyTypeInfoByWhen(discriminatorValue);
                if (target == null) {
                    if (fallbackNull) {
                        _skipRemainingObject(parser);
                        return null;
                    }
                    throw new BindingException("oneOf discriminator has no matching mapping: value='" + discriminatorValue + "'");
                }

                return _readPojoRemaining(parser, target, pendingNames, pendingValues, pendingSize,
                        discriminatorKey, discriminatorValue, config);
            }

            String name = parser.currentName();
            Object value = parser.readRaw(config);
            if (pendingNames == null) {
                pendingNames = new String[INITIAL_PENDING_CAPACITY];
                pendingValues = new Object[INITIAL_PENDING_CAPACITY];
            } else if (pendingSize == pendingNames.length) {
                int newSize = pendingSize << 1;
                pendingNames = Arrays.copyOf(pendingNames, newSize);
                pendingValues = Arrays.copyOf(pendingValues, newSize);
            }

            pendingNames[pendingSize] = name;
            pendingValues[pendingSize] = value;
            pendingSize++;
        }// while

        if (fallbackNull) {
            return null;
        }
        throw new BindingException("not found value for discriminator key '" + discriminatorKey + "'");
    }


    private static Object _readPojoRemaining(StreamingParser parser, LazyTypeInfo target,
                                             String[] pendingNames, Object[] pendingValues, int pendingSize,
                                             String discriminatorKey, Object discriminatorValue,
                                             NodeConfig config) throws IOException {

        Class<?> targetClazz = target.clazz;
        PojoInfo pi = target.requirePojoInfo();
        CreatorInfo ci = pi.requireCreatorInfo();
        CreatorState state = new CreatorState(ci);

        /*
         * {
         *   "a": 1,             <- pending
         *   "b": 2,             <- pending
         *   "type": "dog",      <- pending key
         *   "name": "...",      <- here we go
         *   ...
         * }
         */

        for (int i = 0; i < pendingSize; i++) {
            _acceptRawField(pendingNames[i], pendingValues[i], targetClazz, pi, state, config, false);
        }
        _acceptRawField(discriminatorKey, discriminatorValue, targetClazz, pi, state, config, true);

        // Creator-bound types already have an index-aligned matcher. Let the
        // backend recognize field names directly, rather than allocating names
        // and looking them up again in CreatorInfo and propertyLookup.
        if (pi.creatorMatchNames != null) {
            NameMatcher matcher = StreamingIO.cacheCreatorNameMatcher(parser, pi);
            int discriminatorIndex = matcher.fallback(discriminatorKey);
            int expectedIndex = 0;
            int index;
            while ((index = parser.nextNameMatch(matcher, expectedIndex)) != NameMatcher.OBJECT_END) {
                if (index == discriminatorIndex
                        && ((index >= 0 && discriminatorKey.equals(matcher.name(index)))
                        || discriminatorKey.equals(parser.currentName()))) {
                    throw new BindingException("duplicate oneOf discriminator key '" + discriminatorKey + "'");
                }

                if (index >= 0) {
                    expectedIndex = index + 1;
                    int argIdx = pi.creatorMatchArgs[index];
                    if (argIdx >= 0) {
                        if (!config.allowNullProperties && parser.peek() == JsonType.NULL)
                            throw new BindingException("null property '" + matcher.name(index) + "'");
                        ValueInfo codec = ci.argValueCodecs[argIdx];
                        Object value;
                        if (ci.argOneOfInfos[argIdx] != null) {
                            value = readOneOf(parser, ci.argOneOfInfos[argIdx], config);
                        } else if (codec != null) {
                            value = StreamingIO.readValueCodec(parser, codec, config);
                        } else {
                            LazyTypeInfo lazy = ci.argTypeInfos[argIdx];
                            if (lazy != null) {
                                value = StreamingIO.readNode(parser, lazy.clazz, Types.box(lazy.clazz),
                                        lazy.get(), config);
                            } else {
                                Type argType = ci.argGenericDependent[argIdx]
                                        ? Types.resolveMemberType(targetClazz, targetClazz, ci.argTypes[argIdx])
                                        : ci.argTypes[argIdx];
                                Class<?> argBoxed = Types.rawBox(argType);
                                TypeInfo argTi = TypeRegistry.registerTypeInfo(argBoxed);
                                value = StreamingIO.readNode(parser, argType, argBoxed, argTi, config);
                            }
                        }
                        state.acceptCtorArg(argIdx, value);
                        continue;
                    }

                    PropertyInfo fi = pi.creatorMatchProperties[index];
                    if (fi != null && fi.parser != null) {
                        if (!config.allowNullProperties && parser.peek() == JsonType.NULL)
                            throw new BindingException("null property '" + matcher.name(index) + "'");
                        if (state.isCreated()) {
                            fi.parser.parse(parser, state.pojo(), targetClazz, targetClazz, config);
                        } else {
                            Object value = StreamingIO.readProperty(parser, fi, targetClazz, targetClazz, config);
                            state.bufferProperty(fi, value);
                        }
                        continue;
                    }
                }

                if (index >= 0 && !config.allowUnknownProperties) {
                    parser.skip();
                } else if (pi.isJojo && pi.readDynamic) {
                    state.acceptDynamic(parser.currentName(), parser.readRaw(config));
                } else {
                    if (!config.allowUnknownProperties) throw new BindingException("unknown property '" + parser.currentName() + "'");
                    parser.skip();
                }
            }
            return state.finish();
        }

        // No-argument POJOs can use the same prepared property matcher as
        // ordinary streaming binding, without creator lookups per field.
        NameMatcher matcher = StreamingIO.cacheNameMatcher(parser, pi);
        int discriminatorIndex = matcher.fallback(discriminatorKey);
        int expectedIndex = 0;
        int index;
        while ((index = parser.nextNameMatch(matcher, expectedIndex)) != NameMatcher.OBJECT_END) {
            if (index == discriminatorIndex
                        && ((index >= 0 && discriminatorKey.equals(matcher.name(index)))
                        || discriminatorKey.equals(parser.currentName()))) {
                throw new BindingException("duplicate oneOf discriminator key '" + discriminatorKey + "'");
            }

            if (index >= 0) {
                if (!config.allowNullProperties && parser.peek() == JsonType.NULL)
                    throw new BindingException("null property '" + matcher.name(index) + "'");
                pi.propertyParsers[index].parse(parser, state.pojo(), targetClazz, targetClazz, config);
                expectedIndex = index + 1;
            } else if (pi.isJojo && pi.readDynamic) {
                String key = parser.currentName();
                if (pi.propertyLookup.containsKey(key)) {
                    parser.skip();
                } else {
                    state.acceptDynamic(key, parser.readRaw(config));
                }
            } else {
                if (!config.allowUnknownProperties && !pi.propertyLookup.containsKey(parser.currentName()))
                    throw new BindingException("unknown property '" + parser.currentName() + "'");
                parser.skip();
            }
        }

        return state.finish();
    }


    private static NameMatcher _cacheDiscriminatorMatcher(StreamingParser parser, OneOfInfo info) {
        BackendCache cache = info.backendCache(parser.backend);
        NameMatcher matcher = cache.nameMatcher;
        if (matcher == null) {
            matcher = parser.createNameMatcher(new String[]{info.discriminatorKey}, null);
            cache.nameMatcher = matcher;
        }
        return matcher;
    }

    private static void _skipRemainingObject(StreamingParser parser) throws IOException {
        while (parser.nextName() != null) {
            parser.skip();
        }
    }


    private static void _acceptRawField(String key, Object rawValue, Class<?> ownerClazz,
                                        PojoInfo pi, CreatorState state, NodeConfig config, boolean discriminator) {

        CreatorInfo ci = pi.requireCreatorInfo();
        int argIdx = ci.getArgIndexOrAlias(key);
        if (argIdx >= 0) {
            if (!config.allowNullProperties && rawValue == null)
                throw new BindingException("null property '" + key + "'");
            Object value;
            if (ci.argOneOfInfos[argIdx] != null) {
                value = convertRawOneOf(rawValue, ci.argOneOfInfos[argIdx], config);
            } else if (ci.argValueCodecs[argIdx] != null) {
                ValueInfo codec = ci.argValueCodecs[argIdx];
                if (rawValue instanceof Number && Number.class.isAssignableFrom(codec.rawClazz)) {
                    rawValue = Numbers.to((Number) rawValue, codec.rawClazz);
                }
                value = codec.rawToValue(rawValue);
            } else {
                Type argType = ci.argGenericDependent[argIdx]
                        ? Types.resolveMemberType(ownerClazz, ownerClazz, ci.argTypes[argIdx])
                        : ci.argTypes[argIdx];
                if (rawValue instanceof Number) {
                    Class<?> boxed = Types.rawBox(argType);
                    TypeInfo ti = TypeRegistry.registerTypeInfo(boxed);
                    if (ti.valueSet != null) {
                        ValueInfo selected = ti.valueSet.selectForRead(JsonType.NUMBER, config.valueFormat(boxed));
                        if (Number.class.isAssignableFrom(selected.rawClazz)) {
                            rawValue = Numbers.to((Number) rawValue, selected.rawClazz);
                        }
                    }
                }
                value = NodeMapper.convert(rawValue, argType, false, config);
            }
            state.acceptCtorArg(argIdx, value);
            return;
        }

        PropertyInfo fi = pi.propertyLookup.get(key);
        if (fi != null && fi.settable) {
            if (!config.allowNullProperties && rawValue == null)
                throw new BindingException("null property '" + key + "'");
            Object value;
            if (fi.oneOfInfo != null) {
                value = convertRawOneOf(rawValue, fi.oneOfInfo, config);
            } else if (fi.valueInfo != null) {
                ValueInfo codec = fi.valueInfo;
                if (rawValue instanceof Number && Number.class.isAssignableFrom(codec.rawClazz)) {
                    rawValue = Numbers.to((Number) rawValue, codec.rawClazz);
                }
                value = codec.rawToValue(rawValue);
            } else {
                Type argType = Types.resolveMemberType(ownerClazz, ownerClazz, fi.type);
                if (rawValue instanceof Number) {
                    Class<?> boxed = Types.rawBox(argType);
                    TypeInfo ti = TypeRegistry.registerTypeInfo(boxed);
                    if (ti.valueSet != null) {
                        ValueInfo selected = ti.valueSet.selectForRead(JsonType.NUMBER, config.valueFormat(boxed));
                        if (Number.class.isAssignableFrom(selected.rawClazz)) {
                            rawValue = Numbers.to((Number) rawValue, selected.rawClazz);
                        }
                    }
                }
                value = NodeMapper.convert(rawValue, argType, false, config);
            }
            if (state.isCreated()) {
                fi.invokeSetter(state.pojo(), value);
            } else {
                state.bufferProperty(fi, value);
            }
            return;
        }

        if (fi != null && !config.allowUnknownProperties) return;
        if (pi.isJojo && pi.readDynamic) {
            state.acceptDynamic(key, rawValue);
        } else if (!discriminator && !config.allowUnknownProperties) {
            throw new BindingException("unknown property '" + key + "'");
        }
    }


    /** Converts an already-buffered OneOf node using its explicit member metadata. */
    public static Object convertRawOneOf(Object raw, OneOfInfo info, NodeConfig config) {
        if (raw == null) return null;

        LazyTypeInfo target;
        JsonType shape = JsonType.of(raw);
        if (!info.hasDiscriminator) {
            target = info.lazyTypeInfoByJsonType(shape);
        } else {
            if (info.scope != OneOf.Scope.CURRENT) {
                throw new BindingException("oneOf discriminator scope must be CURRENT here, but was " + info.scope);
            }
            if (shape != JsonType.OBJECT) {
                if (info.fallbackNull) return null;
                throw new BindingException("node must be an object, when OneOf has a CURRENT discriminator");
            }
            Object discriminator = info.keyDiscriminator
                    ? Nodes.getInObject(raw, info.discriminatorKey)
                    : info.compiledPath.getNode(raw);
            if (discriminator == null) {
                if (info.fallbackNull) return null;
                throw new BindingException("not found value for discriminator "
                        + (info.keyDiscriminator ? "key '" + info.discriminatorKey + "'" : "path '" + info.discriminatorPath + "'"));
            }
            target = info.lazyTypeInfoByWhen(discriminator);
        }

        if (target != null) return NodeMapper.convert(NodeMapper.oneOfInput(raw, target, info, config),
                target.clazz, false, config);
        if (info.fallbackNull) return null;
        throw new BindingException("oneOf mapping has no matching target for type '" + info.clazz.getName() + "'");
    }

}
