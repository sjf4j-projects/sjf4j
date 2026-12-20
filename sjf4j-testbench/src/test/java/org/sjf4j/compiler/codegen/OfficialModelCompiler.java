package org.sjf4j.compiler.codegen;

import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.schema.SchemaDialect;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test-only bridge to internal codegen; no production compiler API is exposed. */
public final class OfficialModelCompiler {
    private OfficialModelCompiler() {}

    public record Spec(String key, String schema, String externalSchemas, SchemaDialect dialect) {}
    public record Result(boolean raw, boolean actual, boolean replayed) {}

    public static final class Outcome {
        private final ModelCompiler.Compilation compilation;
        private final ReplayCountingBinder binder;
        private final DynamicStreamingValidator validator;
        private final String error;

        private Outcome(ModelCompiler.Compilation compilation, ReplayCountingBinder binder,
                        DynamicStreamingValidator validator, String error) {
            this.compilation = compilation;
            this.binder = binder;
            this.validator = validator;
            this.error = error;
        }

        public String error() {
            return error;
        }

        public int modelClasses() {
            return compilation == null ? 0 : compilation.modelClasses;
        }

        public Result validate(Object data, String json, boolean strictFormat) {
            boolean raw = compilation.plan.isValid(data, strictFormat);
            int before = binder.replays;
            boolean actual = validator.isValid(json, strictFormat);
            return new Result(raw, actual, binder.replays != before);
        }
    }

    public static Map<String, Outcome> compile(List<Spec> specs) {
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        Map<String, ModelCompiler.Compilation> prepared = new LinkedHashMap<>();
        Binder<?, ?> planningBinder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        for (int i = 0; i < specs.size(); i++) {
            Spec spec = specs.get(i);
            try {
                prepared.put(spec.key(), ModelCompiler.prepare(spec.schema(), spec.externalSchemas(),
                        spec.dialect(), planningBinder, "org.sjf4j.compiler.model.generated.c" + i));
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                outcomes.put(spec.key(), new Outcome(null, null, null, e.toString()));
            }
        }
        compileBatch(new ArrayList<>(prepared.entrySet()), outcomes);
        if (outcomes.size() != specs.size()) throw new IllegalStateException("Model compilation accounting mismatch");
        return outcomes;
    }

    private static void compileBatch(List<Map.Entry<String, ModelCompiler.Compilation>> batch,
                                     Map<String, Outcome> outcomes) {
        if (batch.isEmpty()) return;
        Map<String, String> sources = new LinkedHashMap<>();
        Map<String, String> resources = new LinkedHashMap<>();
        for (Map.Entry<String, ModelCompiler.Compilation> entry : batch) {
            sources.putAll(entry.getValue().sources);
            resources.putAll(entry.getValue().resources);
        }
        ClassLoader loader;
        try {
            loader = JavaSourceCompiler.compile(sources, resources);
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            if (batch.size() > 1) {
                int midpoint = batch.size() / 2;
                compileBatch(batch.subList(0, midpoint), outcomes);
                compileBatch(batch.subList(midpoint, batch.size()), outcomes);
            } else {
                Map.Entry<String, ModelCompiler.Compilation> entry = batch.get(0);
                outcomes.put(entry.getKey(), new Outcome(entry.getValue(), null, null, e.toString()));
            }
            return;
        }
        for (Map.Entry<String, ModelCompiler.Compilation> entry : batch) {
            ModelCompiler.Compilation compilation = entry.getValue();
            try {
                ReplayCountingBinder binder = new ReplayCountingBinder();
                outcomes.put(entry.getKey(), new Outcome(compilation, binder, compilation.instantiate(loader, binder), null));
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                outcomes.put(entry.getKey(), new Outcome(compilation, null, null, e.toString()));
            }
        }
    }

    /** Counts only full raw document re-reads, not raw dynamic members or validator-internal fallback. */
    private static final class ReplayCountingBinder extends Binder<StreamingParser, StreamingGenerator> {
        private final SimpleJsonBinder delegate = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        int replays;

        ReplayCountingBinder() {
            super(NodeConfig.EXACT_NUMBERS);
        }

        @Override public StreamingParser createParser(Reader input) throws IOException {
            return delegate.createParser(input);
        }

        @Override public StreamingParser createParser(String input) throws IOException {
            return delegate.createParser(input);
        }

        @Override public StreamingGenerator createGenerator(Writer output) throws IOException {
            return delegate.createGenerator(output);
        }

        @Override public Object readNode(String input, Type type) {
            replays++;
            return delegate.readNode(input, type);
        }
    }
}
