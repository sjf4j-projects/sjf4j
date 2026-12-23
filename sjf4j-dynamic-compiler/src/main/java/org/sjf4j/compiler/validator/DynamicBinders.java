package org.sjf4j.compiler.validator;

import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Shared backend binders used by dynamically compiled streaming validators.
 *
 * <p>This class deliberately lives in the dynamic-compiler class loader rather
 * than in generated class loaders, so validators compiled independently share
 * the same backend binder. Optional backend types are resolved reflectively
 * and are not linked unless selected.</p>
 */
public final class DynamicBinders {

    private static final Candidate[] AUTO_BACKENDS = {
            new Candidate(
                    "org.sjf4j.backend.jackson3.binding.Jackson3Binder",
                    "org.sjf4j.backend.jackson3.binding.Jackson3Parser",
                    "org.sjf4j.backend.jackson3.binding.Jackson3Generator",
                    "tools.jackson.core.json.JsonFactory"),
            new Candidate(
                    "org.sjf4j.backend.jackson2.binding.Jackson2Binder",
                    "org.sjf4j.backend.jackson2.binding.Jackson2Parser",
                    "org.sjf4j.backend.jackson2.binding.Jackson2Generator",
                    "com.fasterxml.jackson.core.JsonFactory"),
            new Candidate(
                    "org.sjf4j.backend.gson.binding.GsonBinder",
                    "org.sjf4j.backend.gson.binding.GsonParser",
                    "org.sjf4j.backend.gson.binding.GsonGenerator",
                    "com.google.gson.Gson"),
            new Candidate(
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Binder",
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Parser",
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Generator",
                    "com.alibaba.fastjson2.JSONReader"),
            new Candidate(
                    "org.sjf4j.backend.jsonp.binding.JsonpBinder",
                    "org.sjf4j.backend.jsonp.binding.JsonpParser",
                    "org.sjf4j.backend.jsonp.binding.JsonpGenerator",
                    "jakarta.json.spi.JsonProvider"),
            new Candidate(
                    "org.sjf4j.binding.simple.SimpleJsonBinder",
                    "org.sjf4j.binding.simple.SimpleJsonParser",
                    "org.sjf4j.binding.simple.SimpleJsonGenerator",
                    null)
    };

    private static final ClassValue<ValidatorMetadata> VALIDATORS =
            new ClassValue<ValidatorMetadata>() {
                @Override
                protected ValidatorMetadata computeValue(Class<?> validatorType) {
                    DynamicBackend marker = findBackend(validatorType);
                    if (marker == null) {
                        throw new IllegalArgumentException("missing dynamic backend marker on "
                                + validatorType.getName());
                    }
                    return new ValidatorMetadata(getBackend(marker.value()),
                            isImplemented(validatorType, "isValid"),
                            isImplemented(validatorType, "requireValid"));
                }
            };

    private DynamicBinders() {
    }

    /**
     * Returns the shared binder associated with a generated validator class.
     * The ClassValue keeps the association unload-safe across generated class loaders.
     */
    public static Binder<?, ?> get(Class<?> validatorType) {
        return metadata(validatorType).binder;
    }

    static Binder<?, ?> get(Class<?> validatorType, boolean requireValid) {
        ValidatorMetadata metadata = metadata(validatorType);
        boolean supported = requireValid ? metadata.requireValid : metadata.isValid;
        if (!supported) {
            throw new DynamicStreamingIO.OperationNotCompiledException(
                    requireValid ? "requireValid" : "isValid");
        }
        return metadata.binder;
    }

    private static ValidatorMetadata metadata(Class<?> validatorType) {
        if (validatorType == null) throw new NullPointerException("validatorType");
        return VALIDATORS.get(validatorType);
    }

    private static boolean isImplemented(Class<?> validatorType, String methodName) {
        try {
            Method method = validatorType.getMethod(methodName, StreamingParser.class, boolean.class);
            return method.getDeclaringClass() != DynamicStreamingValidator.class;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    private static final class ValidatorMetadata {
        private final Binder<?, ?> binder;
        private final boolean isValid;
        private final boolean requireValid;

        private ValidatorMetadata(Binder<?, ?> binder, boolean isValid, boolean requireValid) {
            this.binder = binder;
            this.isValid = isValid;
            this.requireValid = requireValid;
        }
    }

    private static DynamicBackend findBackend(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            DynamicBackend marker = findBackend(current.getInterfaces());
            if (marker != null) return marker;
        }
        return null;
    }

    private static DynamicBackend findBackend(Class<?>[] interfaces) {
        for (Class<?> type : interfaces) {
            DynamicBackend marker = type.getAnnotation(DynamicBackend.class);
            if (marker != null) return marker;
            marker = findBackend(type.getInterfaces());
            if (marker != null) return marker;
        }
        return null;
    }

    /**
     * Returns the shared exact-number binder for a compiled validator backend.
     *
     * <p>{@link Backend#AUTO} follows the same backend order and classpath
     * visibility checks as the annotation processor.</p>
     *
     * @param backend selected backend, or AUTO
     * @return shared binder instance
     */
    public static Binder<?, ?> getBackend(Backend backend) {
        if (backend == null) throw new NullPointerException("backend");
        switch (backend) {
            case AUTO:
                return AutoHolder.INSTANCE;
            case JACKSON3:
                return Jackson3Holder.INSTANCE;
            case JACKSON2:
                return Jackson2Holder.INSTANCE;
            case GSON:
                return GsonHolder.INSTANCE;
            case FASTJSON2:
                return Fastjson2Holder.INSTANCE;
            case JSONP:
                return JsonpHolder.INSTANCE;
            case SIMPLE:
                return SimpleHolder.INSTANCE;
            default:
                throw new IllegalArgumentException("Unsupported streaming JSON backend: " + backend);
        }
    }

    private static Binder<?, ?> createAuto() {
        for (Candidate candidate : AUTO_BACKENDS) {
            if (candidate.isAvailable()) return create(candidate.binderType);
        }
        throw new IllegalStateException("No usable JSON backend is available for DynamicStreamingValidator");
    }

    private static Binder<?, ?> create(String binderType) {
        try {
            Class<?> type = Class.forName(binderType, true, DynamicBinders.class.getClassLoader());
            Constructor<?> constructor = type.getConstructor(NodeConfig.class);
            return (Binder<?, ?>) constructor.newInstance(NodeConfig.EXACT_NUMBERS);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot initialize dynamic validator binder " + binderType,
                    e.getCause());
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Cannot initialize dynamic validator binder " + binderType, e);
        }
    }

    private static final class AutoHolder {
        private static final Binder<?, ?> INSTANCE = createAuto();
    }

    private static final class Jackson3Holder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.backend.jackson3.binding.Jackson3Binder");
    }

    private static final class Jackson2Holder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.backend.jackson2.binding.Jackson2Binder");
    }

    private static final class GsonHolder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.backend.gson.binding.GsonBinder");
    }

    private static final class Fastjson2Holder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.backend.fastjson2.binding.Fastjson2Binder");
    }

    private static final class JsonpHolder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.backend.jsonp.binding.JsonpBinder");
    }

    private static final class SimpleHolder {
        private static final Binder<?, ?> INSTANCE =
                create("org.sjf4j.binding.simple.SimpleJsonBinder");
    }

    private static final class Candidate {
        private final String binderType;
        private final String parserType;
        private final String generatorType;
        private final String libraryMarkerType;

        private Candidate(String binderType, String parserType,
                          String generatorType, String libraryMarkerType) {
            this.binderType = binderType;
            this.parserType = parserType;
            this.generatorType = generatorType;
            this.libraryMarkerType = libraryMarkerType;
        }

        private boolean isAvailable() {
            ClassLoader loader = DynamicBinders.class.getClassLoader();
            try {
                Class<?> binder = Class.forName(binderType, false, loader);
                Class.forName(parserType, false, loader);
                Class.forName(generatorType, false, loader);
                if (libraryMarkerType != null) {
                    Class.forName(libraryMarkerType, false, loader);
                }
                binder.getConstructor();
                return true;
            } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
                return false;
            }
        }
    }
}
