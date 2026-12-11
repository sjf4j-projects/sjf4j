# AGENTS

## Mission

SJF4J is a lightweight, high-performance, low-dependency data binding and structural processing framework for Java.
The goal is consistent JSON semantics across backends, formats, paths, patches, schemas, and native object graphs without sacrificing speed, simplicity, or package size.

## Priorities

1. Performance first. Any potential performance regression must be explicitly discussed and approved before implementation.
2. Correctness and cross-backend consistency.
3. Small source size and small jar size.
4. Simple, direct, readable code.

## Rules

- Do not over-abstract. Prefer simple and obvious code.
- Keep hot paths explicit. This is an open-source base framework; runtime cost matters more than elegance.
- Native means backend-specialized execution, not mandatory direct cursor access. Choose concrete adapters or native cursor calls by correctness, measured performance and simplicity; PORTABLE remains the common streaming contract.
- Follow [docs/compiled-semantics.md](docs/compiled/compiled-semantics.md) for processor responsibilities, composition and execution boundaries; update affected support rows and test mode changes in the same PR.
- Explicitly disclose any potential performance regression.
- Prefer metadata precomputation and cache reuse over repeated reflection, scanning, or branching.
- Be careful with code size and jar size. Avoid new helper layers or classes unless they clearly pay for themselves.
- Reuse existing serializers/readers/writers when possible instead of adding near-duplicate wrappers.
- Small, direct changes are preferred over large refactors.
- Default to treating user-deleted APIs as intentional.
- If deletions may cause compatibility risk, call that out clearly in review.
- Do not proactively restore removed methods, overloads, or compatibility shims unless the user explicitly asks for that direction.
- For review / changelog / commit requests, prefer reporting compatibility impact over changing code to preserve compatibility.

## Java Type Names

- Use `Class.getName()` for type identity and framework diagnostics.
- Use `Class.getSimpleName()` only for compact displays, generated-class readable suffixes, and schema file-name conventions; use element simple names for non-type Java elements such as methods, fields, and parameters.
- Use `Type.getTypeName()` only when rendering generic `Type` text.

## Before Commit

- Run at minimum:
  - `./gradlew test` (all subprojects)
- Keep branch coverage at or above 75%.
- Run targeted JMH benchmarks for touched hot paths when needed.
- Follow [docs/performance/PERFORMANCE.md](docs/performance/PERFORMANCE.md) for performance reviews and benchmarks.
- Compare jar size, usually `sjf4j-core`.
- If jar size grows by more than 3%, stop and investigate.

## Review Checklist

- Is this the simplest readable implementation?
- Does it add unnecessary abstraction?
- Does it add per-call overhead on a hot path?
- Does it increase jar size more than necessary?
- Can backend-native behavior handle the global case faster?
