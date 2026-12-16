package org.sjf4j.testbench.schema.official;

import org.sjf4j.CompiledInstances;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.ValidationException;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Compiles generated official schema bindings through the production annotation processor.
 *
 * <p>Each official group has its own interface. A file-sized javac batch is attempted
 * first; on failure it is bisected until only the offending groups remain. This
 * keeps unsupported schemas visible without preventing other official tests
 * from compiling or executing.
 */
final class OfficialCaseRunner implements AutoCloseable {
    private static final String PACKAGE = "org.sjf4j.testbench.schema.official.generated";
    private final Path generatedRoot;
    private final boolean streaming;
    private final Map<String, Outcome> outcomes = new LinkedHashMap<>();
    private final Map<String, String> directFailures = new LinkedHashMap<>();

    OfficialCaseRunner(Path generatedRoot) {
        this(generatedRoot, false);
    }

    OfficialCaseRunner(Path generatedRoot, boolean streaming) {
        this.generatedRoot = generatedRoot;
        this.streaming = streaming;
    }

    static final class Spec {
        final String file;
        final int group;
        final String className;
        final int tests;
        final boolean fallback;

        Spec(String file, int group, String className, int tests, boolean fallback) {
            this.file = file;
            this.group = group;
            this.className = className;
            this.tests = tests;
            this.fallback = fallback;
        }

        String key() {
            return file + "#" + group;
        }
    }

    private record Invoker(DynamicValidator nodeValidator, DynamicValidator nodeRequireValidator,
                           DynamicStreamingValidator streamingValidator,
                           DynamicStreamingValidator streamingRequireValidator) {}

    private static final class Outcome {
        final Invoker invoker;
        final String error;
        final String mode;

        Outcome(Invoker invoker, String error, String mode) {
            this.invoker = invoker;
            this.error = error;
            this.mode = mode;
        }
    }

    static List<Spec> readIndex(Path generatedRoot, Set<String> fallbackGroups) throws IOException {
        List<String> lines = Files.readAllLines(generatedRoot.resolve("index.tsv"), StandardCharsets.UTF_8);
        if (lines.isEmpty() || !"file\tgroup\tclass\ttests".equals(lines.get(0))) {
            throw new IllegalStateException("Invalid official compiled cases index");
        }
        List<Spec> cases = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isEmpty()) continue;
            String[] cells = lines.get(i).split("\t", -1);
            if (cells.length != 4) throw new IllegalStateException("Invalid index line " + (i + 1));
            String key = cells[0] + "#" + cells[1];
            Spec spec = new Spec(cells[0], Integer.parseInt(cells[1]),
                    cells[2], Integer.parseInt(cells[3]), fallbackGroups.contains(key));
            if (spec.group < 0 || spec.tests < 1 || !spec.file.endsWith(".json")
                    || !spec.className.matches("[A-Za-z][A-Za-z0-9]*")
                    || seen.putIfAbsent(spec.key(), true) != null) {
                throw new IllegalStateException("Invalid or duplicate official case: " + spec.key());
            }
            cases.add(spec);
        }
        if (!seen.keySet().containsAll(fallbackGroups)) {
            Set<String> missing = new java.util.LinkedHashSet<>(fallbackGroups);
            missing.removeAll(seen.keySet());
            throw new IllegalStateException("Unknown explicit fallback groups: " + missing);
        }
        return cases;
    }

    void compileAll(List<Spec> specs, boolean probeDirect) throws IOException {
        if (!JavaSourceCompiler.isAvailable()) {
            for (Spec spec : specs) {
                outcomes.put(spec.key(), new Outcome(null, "JDK compiler unavailable: run with a JDK", "COMPILE_ERROR"));
            }
            return;
        }
        // Compile the fallback=false binding by default. Explicit exceptions
        // are chosen by OfficialCompiledTest, not inferred from javac failures.
        Map<String, List<Spec>> byFile = new LinkedHashMap<>();
        for (Spec spec : specs) {
            byFile.computeIfAbsent(spec.file, unused -> new ArrayList<>()).add(spec);
        }
        for (List<Spec> batch : byFile.values()) {
            compileBatch(batch, false, outcomes);
        }
        if (probeDirect) {
            // Verify that each explicitly allowed fallback is still necessary.
            Map<String, List<Spec>> fallbackByFile = new LinkedHashMap<>();
            for (Spec spec : specs) {
                if (spec.fallback) {
                    fallbackByFile.computeIfAbsent(spec.file, unused -> new ArrayList<>()).add(spec);
                }
            }
            Map<String, Outcome> direct = new LinkedHashMap<>();
            for (List<Spec> batch : fallbackByFile.values()) {
                compileBatch(batch, true, direct);
            }
            for (Spec spec : specs) {
                if (!spec.fallback) continue;
                Outcome probe = direct.get(spec.key());
                if (probe == null) {
                    throw new IllegalStateException("Missing direct compilation probe: " + spec.key());
                }
                if (probe.invoker != null) {
                    outcomes.put(spec.key(), new Outcome(null,
                            "Stale explicit fallback: schema now compiles with fallback=false: "
                                    + spec.key(), "COMPILE_ERROR"));
                } else {
                    directFailures.put(spec.key(), probe.error);
                }
            }
        }
        if (outcomes.size() != specs.size()) {
            throw new IllegalStateException("Compiled case accounting mismatch: "
                    + outcomes.size() + " vs " + specs.size());
        }
    }

    String compilationError(Spec spec) {
        Outcome outcome = outcomes.get(spec.key());
        if (outcome == null) throw new IllegalStateException("Unknown case " + spec.key());
        return outcome.error;
    }

    String compilationMode(Spec spec) {
        Outcome result = outcomes.get(spec.key());
        if (result == null) throw new IllegalStateException("Unknown case " + spec.key());
        return result.mode;
    }

    String directCompilationError(Spec spec) {
        return directFailures.get(spec.key());
    }

    boolean validate(Spec spec, Object data, boolean strictFormat) throws Exception {
        Outcome outcome = outcomes.get(spec.key());
        if (outcome == null || outcome.invoker == null) {
            throw new IllegalStateException("Case not compiled: " + spec.key());
        }
        boolean valid = streaming
                ? outcome.invoker.streamingValidator().isValid(OfficialFixtures.json(data), strictFormat)
                : outcome.invoker.nodeValidator().isValid(data, strictFormat);
        // Each operation is compiled into a separate interface; keep their parity assertion.
        try {
            if (streaming) {
                outcome.invoker.streamingRequireValidator().requireValid(
                        new StringReader(OfficialFixtures.json(data)), strictFormat);
            } else {
                outcome.invoker.nodeRequireValidator().requireValid(data, strictFormat);
            }
            if (!valid) throw new IllegalStateException("requireValid accepted a rejected instance: " + spec.key());
        } catch (ValidationException failure) {
            if (valid) throw new IllegalStateException("requireValid rejected an accepted instance: " + spec.key(), failure);
        }
        return valid;
    }

    private String variant(Spec spec, boolean direct, boolean require) {
        String suffix = streaming ? "Streaming" : spec.fallback && !direct ? "Fallback" : "";
        return spec.className + suffix + (require ? "Require" : "");
    }

    private Invoker invoker(Class<?> validatorType, Class<?> requireType) {
        Object validator = CompiledInstances.create(validatorType);
        Object requiring = CompiledInstances.create(requireType);
        return streaming
                ? new Invoker(null, null, DynamicStreamingValidator.class.cast(validator),
                        DynamicStreamingValidator.class.cast(requiring))
                : new Invoker(DynamicValidator.class.cast(validator), DynamicValidator.class.cast(requiring), null, null);
    }

    private void compileBatch(List<Spec> batch, boolean direct,
                              Map<String, Outcome> destination) throws IOException {
        if (batch.isEmpty()) return;
        Map<String, String> sources = new LinkedHashMap<>();
        Map<String, String> resources = new LinkedHashMap<>();
        String draft = generatedRoot.getFileName().toString();
        Path resourceRoot = generatedRoot.resolve("resources");
        for (Spec spec : batch) {
            String variant = variant(spec, direct, false);
            String requireVariant = variant(spec, direct, true);
            Path javaRoot = generatedRoot.resolve("java").resolve(PACKAGE.replace('.', '/'));
            sources.put(PACKAGE + "." + variant, Files.readString(javaRoot.resolve(variant + ".java")));
            sources.put(PACKAGE + "." + requireVariant,
                    Files.readString(javaRoot.resolve(requireVariant + ".java")));
            String stem = spec.file.substring(0, spec.file.length() - ".json".length());
            String suffix = stem + "/" + String.format(Locale.ROOT, "%03d.json", spec.group);
            String schema = "official/" + draft + "/" + suffix;
            resources.put(schema, Files.readString(resourceRoot.resolve(schema)));
            String external = "official/" + draft + "/external/" + suffix;
            if (Files.isRegularFile(resourceRoot.resolve(external))) {
                resources.put(external, Files.readString(resourceRoot.resolve(external)));
            }
        }

        ClassLoader loader;
        try {
            loader = JavaSourceCompiler.compile(sources, resources);
        } catch (RuntimeException | LinkageError failure) {
            // Bisect failed batches, preserving explicit fallback and diagnostics.
            if (batch.size() > 1) {
                split(batch, direct, destination);
                return;
            }
            String error = failure.toString();
            if (error.length() > 3000) error = error.substring(0, 3000);
            destination.put(batch.get(0).key(), new Outcome(null, error, "COMPILE_ERROR"));
            return;
        }

        for (Spec spec : batch) {
            try {
                Class<?> type = Class.forName(PACKAGE + "." + variant(spec, direct, false), true, loader);
                Class<?> requireType = Class.forName(PACKAGE + "." + variant(spec, direct, true), true, loader);
                Invoker validator = invoker(type, requireType);
                destination.put(spec.key(), new Outcome(validator, null,
                        streaming ? "STREAMING" : direct || !spec.fallback ? "DIRECT" : "FALLBACK"));
            } catch (ClassNotFoundException | RuntimeException | LinkageError e) {
                destination.put(spec.key(), new Outcome(null,
                        "Generated validator load failed: " + e, "COMPILE_ERROR"));
            }
        }
    }

    private void split(List<Spec> batch, boolean direct,
                       Map<String, Outcome> destination) throws IOException {
        int midpoint = batch.size() / 2;
        compileBatch(batch.subList(0, midpoint), direct, destination);
        compileBatch(batch.subList(midpoint, batch.size()), direct, destination);
    }

    @Override
    public void close() {
        outcomes.clear();
        directFailures.clear();
    }
}
