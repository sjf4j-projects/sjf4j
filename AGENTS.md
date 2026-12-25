# AGENTS

## Mission

SJF4J is a high-performance, low-dependency Java framework for data binding and structural processing.
It provides consistent semantics across JSON backends, formats, paths, patches, schemas, and native object graphs.

## Priorities

1. Performance.
2. Correctness and cross-backend consistency.
3. Simple, direct, maintainable design.

## Rules

- Use the latest maintained patch release of an LTS series for external library dependencies whenever an LTS series is available. Keep benchmark dependencies aligned with production dependencies. Obtain explicit approval before adopting a non-LTS release.

- Treat runtime performance as a primary design constraint. Discuss and get approval for potential performance regressions before implementation.
- Keep hot paths explicit. Prefer metadata precomputation and cache reuse over repeated reflection, scanning, or branching.
- Avoid unnecessary abstractions and duplicate wrappers. Reuse existing serializers, readers, and writers where practical.
- Native means backend-specialized execution, not mandatory direct cursor access. Choose concrete adapters or native cursor calls based on correctness, measured performance, and simplicity; PORTABLE remains the common streaming contract.
- Follow [docs/compiled-semantics.md](docs/compiled/compiled-semantics.md) for processor responsibilities, composition, and execution boundaries. Update affected support rows and test mode changes in the same PR.
- Prefer the smallest change that fully solves the problem. Do not avoid necessary architectural changes merely to minimize a diff.
- Treat user-deleted APIs as intentional. Do not proactively restore removed methods, overloads, or compatibility shims unless explicitly requested.
- If a deletion may cause compatibility risk, call it out clearly in review. For review, changelog, and commit requests, report compatibility impact rather than changing code to preserve compatibility.

## Java Type Names

- Use `Class.getName()` for type identity and framework diagnostics.
- Use `Class.getSimpleName()` only for compact displays, generated-class readable suffixes, and schema file-name conventions. For methods, fields, and parameters, use their element simple names.
- Use `Type.getTypeName()` only when rendering generic `Type` text.

## Before Commit

- Run `./gradlew test` across all subprojects.
- Keep branch coverage at or above 75%.
- Run targeted JMH benchmarks for touched hot paths when needed.
- Follow [docs/performance/PERFORMANCE.md](docs/performance/PERFORMANCE.md) for performance reviews and benchmarks.

## Review Checklist

- Is the implementation correct and consistent across applicable backends?
- Is it the simplest maintainable design that fully solves the problem?
- Does it add unnecessary abstraction or duplicate existing functionality?
- Does it introduce per-call overhead on a hot path?
- Are performance trade-offs and compatibility impacts clearly reported?
