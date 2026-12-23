package org.sjf4j.compiler.validator;

import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.Binder;

import java.util.EnumMap;
import java.util.Map;

/** Shared exact-number binders for dynamically compiled validators. */
public final class DynamicBinders {
    private static final Candidate[] AUTO_BACKENDS = {
            new Candidate(Backend.JACKSON3,
                    "org.sjf4j.backend.jackson3.binding.Jackson3Binder",
                    "org.sjf4j.backend.jackson3.binding.Jackson3Parser",
                    "org.sjf4j.backend.jackson3.binding.Jackson3Generator",
                    "tools.jackson.core.json.JsonFactory"),
            new Candidate(Backend.JACKSON2,
                    "org.sjf4j.backend.jackson2.binding.Jackson2Binder",
                    "org.sjf4j.backend.jackson2.binding.Jackson2Parser",
                    "org.sjf4j.backend.jackson2.binding.Jackson2Generator",
                    "com.fasterxml.jackson.core.JsonFactory"),
            new Candidate(Backend.GSON,
                    "org.sjf4j.backend.gson.binding.GsonBinder",
                    "org.sjf4j.backend.gson.binding.GsonParser",
                    "org.sjf4j.backend.gson.binding.GsonGenerator",
                    "com.google.gson.Gson"),
            new Candidate(Backend.FASTJSON2,
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Binder",
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Parser",
                    "org.sjf4j.backend.fastjson2.binding.Fastjson2Generator",
                    "com.alibaba.fastjson2.JSONReader"),
            new Candidate(Backend.JSONP,
                    "org.sjf4j.backend.jsonp.binding.JsonpBinder",
                    "org.sjf4j.backend.jsonp.binding.JsonpParser",
                    "org.sjf4j.backend.jsonp.binding.JsonpGenerator",
                    "jakarta.json.spi.JsonProvider"),
            new Candidate(Backend.SIMPLE,
                    "org.sjf4j.binding.simple.SimpleJsonBinder",
                    "org.sjf4j.binding.simple.SimpleJsonParser",
                    "org.sjf4j.binding.simple.SimpleJsonGenerator",
                    null)
    };


    private static final Map<Backend, Binder<?, ?>> BINDERS = new EnumMap<>(Backend.class);

    private DynamicBinders() {}

    /** Resolves AUTO to a concrete JSON backend. */
    public static Backend resolve(Backend backend) {
        for (Candidate candidate : AUTO_BACKENDS) {
            if ((backend == Backend.AUTO || backend == candidate.backend) && candidate.isAvailable()) {
                return candidate.backend;
            }
        }
        throw new IllegalArgumentException("No usable JSON backend: " + backend);
    }

    /** Returns a shared binder, initialized once per concrete backend. */
    public static synchronized Binder<?, ?> get(Backend backend) {
        Backend selected = resolve(backend);
        return BINDERS.computeIfAbsent(selected, DynamicBinders::create);
    }

    private static Binder<?, ?> create(Backend backend) {
        for (Candidate candidate : AUTO_BACKENDS) {
            if (candidate.backend != backend) continue;
            try {
                return (Binder<?, ?>) Class.forName(candidate.binderType)
                        .getConstructor(NodeConfig.class).newInstance(NodeConfig.EXACT_NUMBERS);
            } catch (ReflectiveOperationException | LinkageError failure) {
                throw new IllegalStateException("Cannot initialize backend " + backend, failure);
            }
        }
        throw new IllegalArgumentException("Unsupported backend: " + backend);
    }

    private static final class Candidate {
        private final Backend backend;
        private final String binderType;
        private final String parserType;
        private final String generatorType;
        private final String libraryMarkerType;

        private Candidate(Backend backend, String binderType, String parserType,
                          String generatorType, String libraryMarkerType) {
            this.backend = backend;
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
