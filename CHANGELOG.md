# Changelog

All notable changes to **SJF4J (Simple JSON Facade for Java)** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).


## [Unreleased]

### Added
- Added streaming document validation to `@CompiledValidator` for `@Input String`, `@Input byte[]`, `Reader` and `InputStream`, with optional local materialization. `StreamingParser` overloads can share the validation body with serialized-input overloads that have no schema binding of their own.
- Add OBNT equality and hash contracts to `ExternalNode`, with configuration-aware defaults and native recursive implementations for Jackson 2/3 and Gson; cross-representation comparisons retain generic semantics.
- Added bounded Myers array alignment as `DiffStrategy.MYERS`, and `JsonPatch.validate()` plus custom `OperationHandler.validate()` for target-independent validation.
- Added non-recursive `NodeMapper.toValueRaw()` and `NodeWalker.valueRawInObject()`; named object reads honor explicit property codecs without changing stored-value access. ValueRaw access methods retain presence and the selected logical node kind; array elements use ordinary indexed access followed by ValueRaw conversion.

### Changed
- Use bounded Myers array alignment as the default for `Patches.diff(source, target)`; explicit `DiffStrategy.INDEXED` retains positional array comparison, and Myers falls back to Indexed when its search budget is exceeded.
- Consolidate patch algorithms in `Patches`: `diff(...)` now returns `JsonPatch` and replaces `JsonPatch.diff(...)`; replace `Patches.ArrayDiff` with the top-level `DiffStrategy` enum, `mergePatch(...)` to `merge(...)`, and `indexedMerge(...)` to `mergeIndexed(...)` (including the `JsonContainer` instance method). The former signatures are removed; merge and diff semantics are unchanged.
- Align JSON Patch with RFC 6902 required members, decoded pointer tokens and JSON-facing test semantics. Keep explicit null distinct from missing required values; ignore irrelevant built-in fields consistently. Document root replacement, copy isolation and representation-specific mutation limits.
- Runtime Schema instances share the selected codec's encoding and cached `ValueInfo.nodeKind` with ValueRaw conversion, preserving declared metadata and encoded-child reuse.
- `NodeKind.plainOf()` and `NodeKind.of()` distinguish Character and Enum from String without changing their JSON string shape.
- Align OBNT equality, hashing and duplicate detection with selected property/type-level ValueRaw codecs; atomic Map/List and null codec encodings compare only within the same codec kind. Path shares kind-aware equality and carries raw values plus their resolved kinds directly through runtime and generated filters, without encoded-value wrappers.
- Make `Nodes` a default-configuration facade: move structural equality/hash, duplicate detection and inspection to `NodeWalker` with `NodeConfig`, and shallow copy and numeric conversions to `NodeMapper`. Runtime Path, Patch and Schema consume the implementation layer directly; existing `Nodes` APIs remain unchanged.
- Use one identity sentinel, `NodeWalker.MISSING`, for missing path selections in runtime and generated filters; `NodeKind.MISSING` distinguishes absent ValueRaw selections from present `UNKNOWN` and `VALUE_NULL` values. `JsonType` and ordinary access semantics are unchanged.
- Narrow ValueRaw to codec encoding and Optional unwrapping; preserve non-codec node representations, including native external nulls and unknown values.
- Expand native CompiledBinder reads for Jackson 2/3 and Fastjson2 to supported scalar roots, collections, raw OBNT graphs, POJO/creator plans and guarded built-in UUID/temporal codecs. Keep Portable and semantic fallbacks.
- Optimize native compiled writes for Fastjson2 and JSON-P; retain Jackson 2/3's measured faster concrete generator strategy with prepared names and encoded enums.
- Use Portable compiled binding for Gson in both implementation modes; retain optimized raw reads in the runtime parser. Previously generated Gson Native binders must be regenerated and recompiled with the upgraded processor/backend, including binders shipped in dependencies.
- Prune unused CompiledBinder static metadata (name matchers, prepared names, packed-name guards and per-output enum encodings); share built-in native codec selection between read and write planning.
- Fix Fastjson2 member-name hash collisions and exact enum-name matching, validate array element boundaries, and preserve null-returning codec encodings.
- Reuse lazily compiled global schema plans in a fixed global planning environment.
- Optimize dynamic CompiledNavigator reads and Ensure creation; existing-container Ensure avoids Access allocation and missing-container creation uses a single metadata traversal.

### Breaking Changes
- `OperationRegistry.register()` now rejects existing operation names (built-in or custom) instead of replacing handlers. Use a new custom name. Built-in operations no longer retain irrelevant `from` or `value` fields.
- Removed `SchemaSupport.scalarValueInObject()`; generated validators reuse `NodeWalker.accessForValueRawInObject()` and retain the selected kind for JSON shape tests. Regenerate and recompile affected CompiledValidator implementations, including those shipped in dependencies.
- Replace `Instance.converted()` with `Instance.kind().isValueCodec()`; schema instances expose the resolved logical NodeKind.
- Moved the generated RFC 9535 regex helpers (`compileRegex`, `match`, `search`) from `PathSupport` to `FunctionRegistry`. Regenerate and recompile affected CompiledNavigator implementations (including those shipped in dependencies); existing binaries invoking the removed helpers can fail with `NoSuchMethodError`. `PathSupport` retains only selector-based `value` and `valueRaw` access.
- Unified the generated filter `PathSupport` selector helpers; regenerate CompiledNavigator implementations that use the removed `indexedValue`, `indexedValueRaw`, `projectValue`, `exists`, `missing` or old named-path overloads, including the four-argument `PathSupport.value` (now takes an exclusive end index). Filter expressions expose `evalValueRaw` for ValueRaw evaluation. Filters now pass explicit kinds to `FilterExpr.compare`, `truth` and built-in regex helpers; regenerate previously generated filters. The old standalone filter comparison helpers are replaced by the kind-aware comparison contract. Single-node ValueRaw conversion now uses `NodeMapper.toValueRaw(node, null, access, config)` (which returns the converted value), not `PathSupport.valueRaw(node, access)`. `FunctionRegistry.invoke` now requires an explicit target kind (`null` for an ordinary stored node); the three-argument overload is removed.
- Removed redundant `NodeMapper.projectValue()` and `NodeWalker.tryAccessForValueInObject()`; use `toValueRaw()` and `tryAccessForValueRawInObject()` instead. ValueRaw no longer extracts non-codec scalar representations; use strict scalar conversions or recursive Raw conversion when needed.
- Renamed `RawPolicy` to `DynamicPolicy` and `@MappingOptions.raws()` to `dynamics()`. Update mapper annotations and imports before regenerating; conversion semantics and defaults are unchanged.
- Removed the unpublished `sjf4j` aggregate Gradle subproject. Depend on individual modules and use `./gradlew test` to run all module tests.
- Jackson 2/3 compiled reads now use Portable or native read strategies. Removed `Jackson2Parser`/`Jackson3Parser.reuseCurrentToken()` and `readCurrentString()`, and `Jackson2NameMatcher.matchNext()`. Previously generated binders that call these methods are binary-incompatible with the new backend jars and can fail with `NoSuchMethodError`. Regenerate and recompile affected CompiledBinder implementations, including those packaged in dependencies, when upgrading the backend jars.
- Structural path Ensure and conditional writes distinguish Java null/empty Optional from native JSON null. Native null is an existing scalar; Ensure does not replace it automatically. JSON encoding, mapping, validation and RFC patch null semantics remain unchanged.
- Removed `ExternalNode.convertContainer()`; mapping cannot construct immutable external containers.
- Removed `ExternalNode.getAccessInObject/Array` and `putAccessInObject/Array`. Adapters provide native reads, key membership, array size and `childType()` instead; NodeWalker owns access metadata.
- Renamed NodeWalker `getAccessIn*`, `tryAccessIn*` and `putAccessIn*` to `accessForGetIn*`, `tryAccessForGetIn*` and `accessForPutIn*`. Regenerate CompiledNavigator implementations.
- Removed `SchemaRegistry.contains()`; global schemas resolve their static references exclusively against global resources.



## [1.5.3] - 2026.11.30

### Added
- Added `exactNumbers` support for Runtime and Compiled binding.
- Added `JsonSchema.formulate()` and `fromJson(Reader)`; deprecated `createPlan()`.
- Added schema planning and validation resource limits through `PlanningOptions` and `ValidationOptions`.
- Added pluggable regex engines and default regex guards for JSONPath and JSON Schema.
- Expanded Compiled support for interface-local value codecs and external nodes in binding (read), mapping, navigation, and validation.
- Expanded CompiledBinder OneOf support with JSON-type dispatch across backends and complex discriminator-key subtypes on Jackson 2.

### Changed
- JSON Schema now preserves exact numeric precision by default.
- Simplified schema resource loading, registry indexing, and reference resolution.
- Refactored the annotation processor, consolidated backend emitters, and optimized generated code.

### Fixed
- Improved JSON Schema numeric comparisons and email, IPv6, and URI template validation.
- Fixed nullable numeric mappings and temporal codec initialization.

### Breaking Changes
- `ExternalNode<N, C>` distinguishes node and child types; structural access and storage preserve native representations. Overlapping adapter roots are rejected.
- Value codecs and scalar external-node conversions operate on non-null values; the framework handles null.
- Replaced `@NodeRegistry` and `registries` with Compiled interface extension fields; Runtime codecs use explicit `ValueRegistry.register()`.
- Removed Compiled `NodeConfig` injection and `@Write.includeNulls`; binding options are fixed by `@CompiledBinder`.
- Changed backend injection to accept `Binder` and updated the streaming parser SPI.
- Moved global schema indexing to `GlobalSchemas`; removed registry copying and directory indexing. References to unplanned schema fragments are rejected.
- Default regex guards may reject valid patterns; explicitly select `RegexEngine.JDK_ENGINE` if unguarded JDK regex is required.

**Migration:** Update custom adapters and codecs, registry configuration, and backend integrations as needed. Regenerate and recompile existing Compiled implementations.


## [1.5.2] - 2026.11.23

### Added
- Added Spring Framework integration and a Spring Boot starter for compiled components.
- Added compiled JSONPath filters and `@NodeRegistry` discovery for value codecs and external nodes.

### Changed
- Exposed backend libraries as `api` dependencies; aligned Jackson 3 to 3.1.x and CI to JDK 25.
- JSONPath `match()` and `search()` now use JDK `Pattern` instead of RFC 9485 regex.

### Fixed
- Prevented DNS lookups in the built-in `InetAddress` codec and improved JDBC date/time codecs.
- Improved compiled binding fallbacks and registry validation.

### Breaking Changes
- Renamed `RuntimeContext` to `NodeConfig`.
- Generated `@CompiledBinder` implementations ignore injected `NodeConfig` (compatibility constructors remain); null policy is fixed by annotations.
- `@NodeRegistry` now requires interface fields; removed registry-directory options from `@CompiledValidator`.


## [1.5.1] - 2026.11.13

### Added
- Added reusable, stateless JDBC row mapping via `JdbcRowMapper<T>`, with configurable column naming policies.
- Added `@MappingOptions.raws` and `reuse` for configurable raw-value conversion and reference reuse.
- Added external JSON Schema support through `@ValidJsonSchema.externalSchemas` and `externalSchemasRef`.

### Changed
- Optimized compiled JSONPath navigation, object mapping, JDBC mapping, and native binding.
- Improved enum mapping, null handling, converter selection, and reference reuse in `@CompiledMapper`.

### Fixed
- Improved support for POJOs without constructors and aligned `@CompiledBinder` with `@NodeObject.propertyStrategy`.
- Fixed URI/IRI validation edge cases and improved JSON Schema conformance.

### Breaking Changes
- Renamed `@MappingOptions.using` to `converters`.
- Replaced `@CompiledJdbcMapper` methods accepting `(ResultSet, int)` with prepared `JdbcRowMapper<T>` methods.


## [1.5.0] - 2026.11.07

SJF4J 1.5.0 is a major architectural overhaul focused on **unified structural processing, high-performance streaming binding, and compile-time code generation**.

This release substantially redesigns the internal architecture, expands the compiled programming model, improves performance across supported JSON backends, and introduces several breaking API changes.

### Added

- **Compiled Binding** — Introduced `@CompiledBinder`, `@Read`, and `@Write` for generating high-performance JSON and YAML readers and writers at compile time.
- **Compiled JSON Schema Validation** — Introduced `@CompiledValidator` with direct validation code generation, fail-fast execution, and configurable runtime fallback.
- **Extensible Value Modeling** — Added `@NodeValue`, enhanced `ValueCodec` registration, and support for multiple JSON representations of custom scalar types.
- **Native JSON Node Integration** — Added extensible adapters for Jackson 2/3, Gson, and JSON-P native node models.
- **Enhanced Polymorphic Binding** — Expanded `@OneOf` support across runtime and compiled binding, including discriminator-based subtype resolution.

### Changed

- **Modular Architecture** — Reorganized SJF4J into a lightweight core, dedicated backend modules, JSON Schema, and annotation processor modules. The `sjf4j` artifact remains available as an aggregate dependency.
- **Unified Streaming Architecture** — Redesigned the reader, writer, and binder abstractions with consistent behavior across Jackson 2/3, Fastjson2, Gson, JSON-P, SnakeYAML, and the built-in JSON backend.
- **OBNT Improvements** — Refined node classification, property metadata, value codecs, and traversal semantics across POJOs, JOJOs, collections, and external nodes.
- **Compile-Time Processing** — Extensively refactored and enhanced `@CompiledMapper`, `@CompiledJdbcMapper`, and `@CompiledNavigator`, alongside the new compiled binding and validation capabilities.
- **JSON Schema Engine** — Refactored schema loading, reference resolution, validation contexts, and diagnostics, with improved correctness and more efficient validation execution.

### Performance

- Significantly optimized runtime and compiled JSON binding through backend-specific fast paths, native parser integration, and specialized generated code.
- Reduced allocations and redundant conversions through optimized property matching, metadata caching, reusable buffers, and direct container processing.
- Improved serialization and deserialization of collections, polymorphic objects, value codecs, and common Java temporal types.
- Expanded JMH benchmarks and regression coverage across multiple JSON backends and representative workloads.

### Fixed

- Improved JSONPath RFC 9535 compliance and parsing consistency.
- Fixed numerous edge cases in polymorphic binding, custom value codecs, generic types, and native JSON node handling.
- Improved JSON Schema validation correctness, particularly around references, compound schemas, property evaluation, and error reporting.
- Strengthened JSON parsing, numeric precision, Unicode handling, and cross-backend consistency.

### Breaking Changes

This release includes substantial source and binary compatibility changes:

- Reorganized public packages and artifacts, including the extraction of `sjf4j-core` and dedicated backend modules.
- Renamed and reorganized several public annotations and APIs, including `@CompiledPath` → `@CompiledNavigator`, `@NodeBinding` → `@NodeObject`, and `CompiledNodes` → `CompiledInstances`.
- Redesigned streaming binding interfaces, backend provider contracts, and node/value metadata APIs.
- Removed legacy facade APIs, deprecated runtime mapping APIs, and several obsolete abstractions.
- Replaced the generic `JsonException` with more specific exception types.

**Migration:** Applications upgrading from 1.3.3 should review imports, module dependencies, custom codecs, 
and backend integrations. Previously generated compiled implementations must be regenerated and recompiled against 1.5.0.


## [1.3.3] - 2026.08.13

### Breaking Changes
- Renamed `CompiledNodes.of()` to `CompiledNodes.instanceOf()`.
- Removed the redundant built-in JSONPath `index(n)` function; use `[n]` instead.
- `JsonPath.eval(...)` now returns a list for every non-function multi-match path, including zero or one match; unresolved single-value paths continue to return `null`.
- Public `PathSegment.Slice` bounds and step fields, and its constructor parameters, now use `Long` instead of `Integer`.

### Added
- Added compile-time `@CompiledJdbcMapper` generation under `org.sjf4j.annotation.mapper.jdbc` for direct `ResultSet` mapping to single targets, `List` results, and `Map<String, Object>` rows. POJO mappings use result columns by default and support `@Mapping` result column aliases, JDBC temporal conversions, explicit SQL-`NULL` handling.
- Added JDBC-specific `@JdbcMapperOptions` and its result and column-projection policies under `org.sjf4j.annotation.mapper.jdbc`.
- Added framework-neutral current-row JDBC mapper methods with the signature `T method(ResultSet, int)`. They map the already-positioned row without advancing or checking the cursor.
- Added `@CompiledJdbcMapper` JOJO result support: declared properties use JDBC typed mappings and unconsumed columns are retained as raw dynamic entries.
- Added JMH-only H2, Spring, and MyBatis comparison benchmarks for compiled JDBC mapping; these external benchmark dependencies are not production runtime features.

### Changed
- JSONPath filters now distinguish a missing singular value from JSON `null`; singular `@` paths use direct single-node lookup. Non-singular paths are rejected as direct comparison operands, but terminal functions may reduce multi-match input to a scalar for comparison; non-scalar function results are rejected.
- JSONPath slices now support I-JSON exact-range bounds, clamped bounds, and negative-step ordering; unions retain source order and duplicates, including during descendant traversal. Quoted bracket selectors and quoted union members now reject trailing non-whitespace content.

### Fixed
- Aligned Draft 2020-12 format validation for IDN hostnames and emails, URI templates, and relative JSON Pointers with the official JSON Schema suite.
- Fixed JSONPath quoted bracket selectors rejecting whitespace between the closing quote and bracket.
- Fixed JSONPath descendant name, index, wildcard, and filter selectors to retain RFC 9535 child-before-descendant ordering.


## [1.3.2] - 2026.06.28
### Breaking Changes
- Changed `SchemaRegistry.index(...)` to return `void` instead of `SchemaRegistry`; use separate calls instead of chaining registry indexing.

### Added
- Added method-level `@MappingCreator` support for `@CompiledMapper` methods, allowing per-method target implementation or factory selection that overrides matching interface-level creators.
- Added JSONPath filter `in` / `nin` operators with array literal support for membership checks.
- Added `SchemaRegistry.indexIfAbsent(...)` for idempotent remote/metaschema preload flows.

### Changed
- Changed schema compilation to fail fast when a custom `$schema` metaschema cannot be resolved, since unavailable metaschema vocabulary can otherwise compile the wrong keyword set.
- Changed `sjf4j-schema` official JSON Schema conformance tests to download the upstream test suite into `build/` via Gradle and run it through `officialLatestTest`, keeping regular test resources free of copied official fixtures.

### Fixed
- Fixed generated `@CompiledPath` and `@CompiledMapper` static property resolution for `JsonObject` subclasses so JOJO getter/field/setter properties are generated like POJO access, while unknown names still fall back to dynamic `JsonObject` access.
- Fixed generated mapper/path property discovery to share record, bean getter/setter, renamed-property, and JOJO type checks without treating ordinary fluent methods as properties.
- Improved schema `$ref` / `$dynamicRef` compile-time diagnostics to distinguish missing referenced schema resources from missing fragments inside an existing resource.


## [1.3.1] - 2026.06.09
### Breaking Changes
- Renamed the optional compiled-path accelerator artifact from `sjf4j-bytecode` to `sjf4j-asm`; generated runtime APIs now live under `org.sjf4j.compiled`, while the ASM provider remains under `org.sjf4j.asm`.
- Renamed path/node write helpers to make parent-missing and replace-all semantics explicit, including `putIfPresent` -> `putIfParentPresentByPath`, `remove` -> `removeIfPresent`, `replace` -> `replaceAll`, and `access*` -> read-specific `getAccess*` / write-specific `putAccess*` variants across `Nodes`, `FacadeNodes`, and native facades.
- Removed map-style `JsonObject` mutation shortcuts such as `putNonNull(...)`, `putIfAbsent(...)`, `replace(key, value)`, and matching builder helpers.
- Kept generated schema-validator annotations incubator-only; `@CompiledSchemaValidator` and `@ValidatorOptions` are no longer published from the main source set.

### Added
- Added `@CompiledPath` generation for typed path reads, multi-target finds, strict writes, parent-present writes, ensure writes, and ensure-if-absent writes without runtime path evaluation.
- Added `@CompiledMapper` generation for bean, field, record, constructor, and in-place update mappings, including JSONPath/JSON Pointer sources, computed values, multi-source mapping, target paths, nested mapper conversion, and collection/map update policies.
- Added `Nodes.Access.present` so read paths can distinguish present `null` values from missing locations across simple and facade-backed nodes.
- Added `Nodes.computeIfAbsentInObject(...)` for Map, `JsonObject`, POJO/JOJO, and facade-backed object nodes.

### Changed
- Improved `JsonPath` single-target read/write/eval fast paths and traversal metadata so present-`null` matches are preserved without extra per-segment contains checks.
- Improved generated path and mapper code to reuse common source reads/path prefixes, reduce casts and boxing, emit direct container creation, and fail unsupported intermediate path types during annotation processing.
- `@CompiledMapper` auto-mapping now honors SJF4J `@NodeProperty`, Jackson 2/3 `@JsonProperty`, and Fastjson2 `@JSONField` names without adding runtime dependencies.
- `NullValuePolicy.IGNORE` now skips missing/null source path leaves while still allowing targets and nested target containers to be created when non-null data is available.
- `JsonPath.ensurePutIfAbsent(...)` now treats `null` as absent, returns the existing non-null value when no write occurs, fills null array slots, and appends at `idx == size`.
- Typed `JsonPath.getMap(...)`, `getList(...)`, `getArray(...)`, and `getSet(...)` now use strict conversion instead of lenient conversion.

### Fixed
- Fixed present-`null` JSONPath results, root `contains(...)`, and parent-missing checks for write operations.
- Fixed generic binding for `Nodes.to(..., TypeReference)` and `Sjf4j.fromNode(..., TypeReference)` when source values already match the target raw type.
- Fixed generated mapper compilation and conversion edge cases for primitive targets, mixed structural sources, JOJO dynamic entries, and nested collection/map mapper conversions.


## [1.3.0] - 2026.05.22
### Major Upgrade
- Modularization & Package Split:
  - Added `sjf4j-bytecode` module: ASM-backed `PathCompiler`, JMH benchmarks, dedicated bytecode tests.
  - Added `sjf4j-schema` module: standalone JSON Schema validation, all `org.sjf4j.schema.*` classes, test suites, and fixtures moved here.
  - Core `sjf4j` no longer contains schema validation code; consumers needing JSON Schema support must add `sjf4j-schema` as a dependency.

### Breaking Changes
- Removed `AccessStrategy` and `@NodeBinding(access=...)` in favor of `@NodeBinding(propertyStrategy=PropertyStrategy...)` for property-family discovery.
- `@NodeProperty.valueFormat` renamed to `@NodeProperty.valueFormat`
- New public APIs: `org.sjf4j.asm.BytecodePath` and `PathCompiler` SPI; old `org.sjf4j.path.CompiledPath` no longer active.
- Indexed array replacement semantics tightened: `Nodes.setInArray(...)` no longer append when `idx == size`; use `Nodes.putInArray(...)` or explicit append-path for replace-or-append.
- Removed `ValidationOptions`; `SchemaPlan` and `SchemaValidator` now use explicit boolean parameters for fail-fast and strict-format.
- `SchemaException` moved from `org.sjf4j.exception` to `org.sjf4j.schema`

### Added
- `PropertyStrategy` with modes: `BEAN_ONLY`, `FIELD_ONLY`, `BEAN_FIELD`, `FIELD_BEAN`; `BEAN_FIELD` is default.
- `@NodeIgnore` supports class, field, getter, setter exclusions.
- `PatternedValueCodec<V,R>` interface and `ValueCodec` for `LocalTime` and `Optional`.
- `@NodeProperty.valuePattern` for DateTimeFormatter patterns, supported by `LocalDate`, `LocalDateTime`, `OffsetDateTime`, `ZonedDateTime`.
- `Nodes.putInArray(node, idx, value)` for explicit replace-or-append.
- Compiled-path APIs in `org.sjf4j.asm` with ASM accelerator.

### Changed
- POJO/JOJO binding discovers merged property families across fields, bean accessors, and record components; `BEAN_FIELD` is default.
- `@NodeProperty` supports method-level renames, aliases, value-format metadata.
- Streaming and node-conversion paths unified across Jackson 2/3, Fastjson2, Gson, and simple facade.
- `SchemaPlan.validate(...)` and `SchemaValidator` use explicit failFast / strictFormat booleans.

### Removed
-Old field-oriented `AccessStrategy` and POJO metadata naming.

### Fixed
- `JsonPath.ensurePut(...)` handles null intermediate array slots correctly.
- `Patches.indexedMerge(...)` preserves tail-growth behavior after strict indexed array replacement.
- Property binding consistency for renamed bean properties, `@OneOf`/value-format propagation, and creator-bound property conflicts.
- Draft 2020-12 schema compatibility fixes: `format-assertion`, hostname/IDN, URI/IRI, email, UUID, regex.


## [1.2.3] - 2026.05.11
### Breaking Changes
- Schema validation now runs through compiled `SchemaPlan` instances instead of the old in-place schema compile/validate flow. `JsonSchema.createPlan(...)` is the primary entry point, schema registries separate indexed resources from compiled plans, and post-compile mutable schema runtime state assumptions no longer hold.
- Polymorphic binding annotation naming now uses `@OneOf` in place of `@AnyOf`; the old `@AnyOf` API has been removed with no compatibility alias.
- Patch merge APIs now distinguish RFC 7386 `mergePatch(...)` from SJF4J `indexedMerge(...)`; old `JsonContainer.merge(...)`, `mergeWithCopy(...)`, single-argument `indexedMerge(...)` / `indexedMergeWithCopy(...)`, and the instance `JsonContainer.mergePatch(...)` wrapper have been removed.

### Added
- Added `FacadeNodes.removeIfInObject(...)` with Jackson 2, Jackson 3, and Gson backend support so native facade object nodes can remove matching properties in place.
- Added scalar/container-specific `Nodes.WalkTarget` modes so traversal visitors can target objects, arrays, strings, numbers, booleans, nulls, and unknown values without post-filtering.

### Changed
- Refactored the schema module around compiled `SchemaPlan` instances so schema resources, compiled plans, and runtime validation state are separated cleanly; retrieval/canonical URI handling, deferred remote indexing, `$ref` / `$dynamicRef` resolution, dialect vocabulary activation, and error diagnostics are now consistent across local resources, remotes, refs, and validator-based loading.
- Changed JSON object conversion to separate explicit map wrapping from object-view projection: `Nodes.toJsonObject(...)` now returns existing `JsonObject` instances as-is, wraps `Map` inputs, and materializes other object-like sources through `putAll(Object)`.
- Changed patch merge naming and semantics to distinguish RFC 7386 `mergePatch(...)` from SJF4J `indexedMerge(...)`; indexed array merge now supports sparse index updates with skip-on-null entries and trailing-null tail truncation such as `[null] -> []` and `[1, 2, null] -> [1, 2]`.
- Changed polymorphic binding annotation naming from `@AnyOf` to `@OneOf`, including nested mapping/scope types, diagnostics, and core binding metadata/helper names; the old `@AnyOf` API has been removed with no compatibility alias.
- Changed JSONPath / JSON Pointer factory naming from `compile(...)` to `parse(...)` across the public path APIs and path-based convenience helpers so the entry point matches the operation these methods perform.
- Changed the path function registry type name from `PathFunctionRegistry` to `FunctionRegistry` to keep the path API surface shorter after the surrounding path helpers were renamed.

### Removed
- Removed `JsonContainer` convenience overloads for the old merge naming, including `merge(...)`, `mergeWithCopy(...)`, and the single-argument `indexedMerge(...)` / `indexedMergeWithCopy(...)` variants, and removed the instance `JsonContainer.mergePatch(...)` wrapper in favor of explicit `indexedMerge(patch, overwrite, deepCopy)` and static `Patches.mergePatch(target, patch)` entry points.
- Removed the old path/schema helper type names `Paths`, `PathFunctionRegistry`, and `SchemaCompilers` with no compatibility aliases; use `PathSyntax`, `FunctionRegistry`, and `SchemaPlanner` instead.
- Removed the old in-place schema compile/validate flow in favor of explicit `SchemaPlan` creation and execution, including the former schema/store naming path and mutable post-compile schema state assumptions.
- Removed the mixed-semantics `JsonObject(Object)` constructor plus the `putAll(Map)` / `putAll(JsonObject)` overloads in favor of `new JsonObject(map)` and `putAll(Object)`, and renamed JOJO dynamic-map accessors from `getDynamicMap()` / `setDynamicMap(...)` to `_dynamicMap()` / `_dynamicMap(...)`.
- Removed `Strings.requireNonEmpty(...)`, both `Strings.truncateMiddle(...)` helpers, and the placeholder `LoggerUtil` type.

### Fixed
- Fixed `Nodes.removeIfInObject(...)` to stay property-only: structural POJO fields are preserved, while removable JOJO dynamic entries and facade-backed object properties can still be deleted safely.
- Fixed schema compilation/validation consistency across official remotes and annotation-driven loading, including deferred remote indexing, root relative `$id` handling, classpath/resource lookup, anchor and pointer refs, official `dynamicRef` coverage, and draft 2020-12 `format-assertion` metaschema behavior.


## [1.2.2] - 2026.04.30
### Added
- Added `Nodes.removeIfInObject(...)` for safe in-place object-member removal during traversal against live object-key views.
- Added `Sjf4j.bindNode(...)` plus `JsonContainer.bindNode(...)` so callers can opt into alias-preserving node binding without the deep-copy isolation of `fromNode(...)` / `toNode(...)`.

### Changed
- Changed schema registry naming to use `SchemaRegistry` consistently across schema compilation, export, loading, and validator APIs.
- Changed schema validation diagnostics to report both instance and keyword JSON Pointer paths, and deprecated `ValidationMessage.getPs()` in favor of structured `getInstancePath()` / `getKeywordPath()` accessors.

### Removed
- Removed the old `SchemaStore` type and its legacy `toStore()` / `compile(SchemaStore)` naming in favor of `SchemaRegistry` and `toRegistry()`.

### Fixed
- Fixed `ObjectSchema` post-compile mutation paths to become read-only, preventing schema tree edits from drifting away from compiled evaluator and reference-resolution state.
- Fixed `Nodes.removeInObject(...)` to reject POJO structural field removal with the intended POJO-specific error path.
- Fixed fail-fast schema validation diagnostics so nested failures like `additionalProperties: false`, nested `type`, and `propertyNames` errors retain the offending instance member path alongside the triggering schema keyword path.

## [1.2.1] - 2026.04.27
### Added
- Added `Nodes.shape(...)` and `JsonContainer.shape()` to produce compact inspect-style structural summaries that keep supported container structure while rendering terminal values by simple runtime type name.
- Added Jackson 3 facade-node mutation support for object put/remove, array set/append/insert/remove, and JSONPath writes against Jackson 3 native tree nodes.
- Added `@NodeBinding(readDynamic = ... , writeDynamic = ...)` for JOJO types so unknown-field retention on read and dynamic-property emission on write can be controlled per type.
- Added instance-scoped `NodeConfig`, facade providers, and new `Sjf4j.Builder` hooks so each runtime can build isolated JSON/YAML/properties/node facades with its own streaming mode.
- Added `ValueFormatMapping`, named `ValueCodec` formats, `Sjf4j.Builder.defaultValueFormat(...)`, and `@NodeProperty(valueFormat = ...)` so value-codec selection can be configured per runtime, field, and creator parameter.
- Added `Sjf4j.Builder.includeNulls(...)` so each runtime can choose whether JSON serialization keeps or omits `null` properties across Gson, Jackson 2, Jackson 3, and Fastjson2 facades.

### Changed
- Changed Jackson 2 and Fastjson2 exclusive streaming IO paths to use backend-native typed read/write implementations for POJOs, containers, `AnyOf`, and value-codec flows while keeping shared `StreamingIO` semantics.
- Changed shared and backend-native POJO object writing paths to use dedicated `writePojo(...)` flows, keeping JOJO dynamic fields aligned across shared, Jackson 2, and Fastjson2 serializers.
- Changed snake-case conversion to live in `Strings.toSnakeCase(...)`, with `NamingStrategy.SNAKE_CASE` delegating to the shared helper.
- Changed `SchemaValidator` convention lookup to try `<simple-name>.json` first and then `<snake-name>.json`, instead of probing `<full-class-name>.json`.
- Changed node traversal helper naming from `visit*`/`anyMatchIn*` to `forEach*`/`anyMatch*` across shared node utilities and facade adapters.
- Changed JSONPath missing-container creation to recognize Jackson 3 native object/array node types.
- Changed `Nodes` and `JsonObject` object views to expose readable members only, while keeping direct write paths available for writable-only bindings.
- Changed shared and backend-native facade integrations to route through context-aware `StreamingIO`, with plugin-module fallbacks for SJF4J-managed value-codec and `AnyOf` cases.
- Changed Jackson 2 and Fastjson2 module reader/writer selection to resolve plain `JsonObject`/`JsonArray` separately from JOJO/POJO metadata-backed types, preserving owner type information for generic bindings.
- Changed path/schema traversal internals to use lighter `PathSegment` and `Instance` metadata while standardizing rooted error-path reporting on JSONPath and JSON Pointer expressions.

### Fixed
- Fixed backend-native Jackson/Fastjson2 streaming and module paths to skip formatted value-codec resolution when a type has no registered codecs, reducing unnecessary metadata work and avoiding null-driven fallback drift.
- Fixed `JsonObject` writable traversal so dynamic entries honor `writeDynamic` during backend-native object serialization.
- Fixed `Types` generic substitution and resolution for parameterized types so raw-type preservation no longer depends on unsafe `Class` casts.
- Fixed `Nodes.to(...)` so `@NodeValue` and registered `ValueCodec` target types are converted through the shared node-facade binding path instead of failing as unsupported types.
- Fixed facade-node access metadata so Jackson 2, Jackson 3, and Gson object members report insertable child slots consistently, and array access reports appendable tail positions without forcing out-of-range reads.
- Fixed `JsonPath.ensurePut(...)` so single paths containing append segments (`/-` or `[+]`) can auto-create nested containers while appending new array elements.
- Fixed shared/simple/Jackson/Fastjson2 readable-member serialization and POJO projection paths so write-only bindings no longer leak into object traversal or output.
- Fixed field- and creator-bound non-default value formats so shared IO, exclusive IO, plugin-module reads/writes, node conversion, and `Sjf4j` runtime APIs all honor the same codec selection.
- Fixed deferred parent-scope `AnyOf` binding and runtime node conversion paths to use the owning `Sjf4j` instance instead of process-global facade defaults.


## [1.2.0] - 2026.04.12
### Breaking Changes
- `Sjf4j` is no longer a static facade. Migrate calls like `Sjf4j.fromJson(...)` to `Sjf4j.global().fromJson(...)` for process-wide defaults, or create an isolated instance with `new Sjf4j()` or `Sjf4j.builder().build()`.

### Added
- Added Jackson 3 facade integration with runtime auto-detection, global config entry points, Jackson3 `JsonNode` support, and JDK 17 coverage/JMH evaluation.
- Added container metadata and factory paths in `NodeRegistry` for concrete `Map`/`List`/`Set` target types.
- Added `@NodeBinding` with type-level `naming` and `access = AccessStrategy.BEAN_BASED/FIELD_BASED` so POJO binding semantics are cached per type instead of driven by mutable global defaults.

### Improved
- Improved `Nodes.to(...)`, `NodeFacade.readNode(...)`, and streaming IO binding so concrete `Map`/`List`/`Set` targets are created with their declared container implementations when supported.
- Improved `Nodes.copy(...)` and `deepNode(...)` to preserve concrete container types when possible and fall back to default mutable containers only on unsupported source implementations.
- Improved streaming `AnyOf` binding by caching container element/value `AnyOf` metadata on `PropertyInfo` and avoiding redundant runtime `TypeInfo` lookups on hot read paths.
- Improved Gson facade integration by routing plugin-module reads and writes through shared `StreamingIO`, removing the separate Gson-exclusive streaming path, and aligning `hasAny` write performance with native Gson baselines.
- Improved plain-POJO fallback rules so default binding stays bean-oriented, `@NodeProperty` is the only field-level force-bind signal, and record component accessors continue to work under `BEAN_BASED`.
- Improved shared/Jackson/Gson/Fastjson2 streaming readers by separating raw node reads from typed dispatch, reducing duplicated `Object.class` hot-path work and closing the Fastjson2 JOJO gap against native any-setter baselines.
- Improved JSONPath/JSON Pointer handling so numeric pointer tokens preserve object-key semantics, filter strings unescape consistently, regex flags parse more strictly, and `&&` / `||` short-circuit during filter evaluation.

### Changed
- Changed `@AnyOf.Scope.SELF` to `CURRENT` for discriminator lookup naming.
- Changed `NodeRegistry` POJO routing flags from framework-centric reader/writer naming to `requiresPojoReader` / `requiresPojoWriter`, and removed `PojoInfo.newCreationSession()` in favor of direct `PojoCreationSession` construction.
- Changed POJO metadata analysis to read naming and field-access strategy only from `@NodeBinding`; `@NodeNaming` has been removed.
- Changed JSON Patch and RFC 7386 root-application APIs so `JsonPatch.apply(...)`, `PatchOperation.apply(...)`, `Patches.mergeRfc7386(...)`, and the `JsonContainer` wrappers return the possibly replaced root document.

### Removed
- Breaking: removed `Sjf4j.toPojo(...)` and `Sjf4j.mapperBuilder(...)` from the `Sjf4j` entry point; use `fromNode(...)` and `ObjectMapperBuilder` directly instead.

### Fixed
- Fixed binding consistency for concrete container fields and root targets across shared and exclusive streaming backends.
- Fixed transient-field precedence so transient members are always ignored first, and transient fields annotated with `@NodeProperty` now fail fast during metadata analysis.
- Fixed backend contract drift in tests and plugin-module routing for plain POJOs, including Gson/Fastjson2 private-field behavior under `BEAN_BASED` and `FIELD_BASED`.
- Fixed Jackson/Jackson3 module installation so existing mapper annotation introspectors remain active alongside SJF4J `@NodeProperty` support.
- Fixed JSON Pointer parsing to reject invalid `~` escapes, preserve leading-zero numeric tokens, and route numeric pointer segments to object keys when the runtime container is object-shaped.
- Fixed `stddev()` to return standard deviation instead of variance, and reject terminal descendant paths like `$..` during compile time.
- Fixed JSON Patch / Merge Patch semantics for root replacement, `copy`/`move` of explicit `null`, deep-copy `copy`, atomic `move`, and numeric leaf equality during `diff`.
- Fixed JSON Schema compilation and validation edge cases so unknown keywords and formats are tolerated per draft 2020-12, local schemas without root `$id` retain their retrieval URI base for relative `$ref`, `null` subschemas fail fast, string length uses Unicode code points, and strict format checks cover core hostname / IPv6 / URI-template / relative JSON Pointer cases.
- Fixed JSON Schema resource URI bookkeeping by separating retrieval and canonical URIs during compile time, while keeping store registration keyed by canonical `$id`-resolved resource URIs.


## [1.1.6] - 2026.04.02
### Added
- Added `JsonPath.compute(...)` overloads to update every matched target from its current content.
- Added `NodeConverter`, `ObjectMapper`, and `ObjectMapperBuilder` for path-driven object graph mapping.
- Added `NamingStrategy` and `@NodeNaming` to map JSON property names like `snake_case` to Java fields without per-field annotations.

### Improved
- Improved node conversion extensibility so exact source/target converters can participate in nested POJO and collection binding flows.

### Changed
- Changed `new JsonArray(...)`/`new JsonObject(...)` to `JsonArray.of(...)` and `JsonObject.of(...)` for simpler literal-style container creation.
- Changed `SchemaValidator` to validate `@ValidJsonSchema` along class inheritance chains (parent and child annotations both applied).

### Fixed
- Fixed inherited POJO field resolution when parent and child define the same key, ensuring child field metadata is preserved and parent metadata does not overwrite it.



## [1.1.5] - 2026.03.11
### Added
- Added `JSON-P` facade integration with runtime auto-detection in `FacadeFactory`.
- Added `AnyOf` resolution support in `StreamingFacade` and `NodeFacade`.

### Improved
- Improved streaming read performance with an array container-kind fast path.
- Improved node conversion internals and reduced duplicated conversion paths in `SimpleNodeFacade`.
- Improved consistency of constructor discovery and AnyOf handling across streaming and node conversion pipelines.
### Changed
- Changed `NodeFacade` conversion contract to support `readNode(node, type, deepCopy)` and route deep copy through a unified path.
- Changed `Nodes.toPojo(...)` to delegate POJO materialization to `NodeFacade` for centralized conversion behavior.
- Changed exception mapping to use more unified and compact binding/conversion error messages.
### Fixed
- Fixed several semantic consistency issues across node/path/patch behavior.
- Fixed edge-case conversion mismatches in POJO and dynamic-field binding flows.



## [1.1.4] - 2026.02.24

### Added
- Added `@ValidJsonSchema` and `SchemaValidator` for schema-based validation.
- Added `FacadeNodes` with backend adapters `JacksonNodes` and `GsonNodes`.
- Added/expanded tests for schema/path/facade/JDK17 scenarios.

### Improved
- Optimized JSON Schema validation hot paths and compile/store flow.
- Improved consistency of streaming IO behavior across facades.
- Improved JsonPath internals by moving token model to segment model.
- Improved cross-module behavior consistency across node/path/patch operations.

### Changed
- Renamed `NodeType` -> `NodeKind`.
- Renamed `PathToken` -> `PathSegment`.
- Renamed `PathUtil` -> `Paths`.
- Renamed `PatchUtil` -> `Patches`.
- Renamed annotations:
    - `@Decode` -> `@RawToValue`
    - `@Encode` -> `@ValueToRaw`
    - `@Copy` -> `@ValueCopy`

### Fixed
- Fixed multiple node/path/patch semantic alignment issues.
- Fixed schema loading/compilation edge cases and validation result handling.
- Fixed backend-specific streaming conversion consistency issues.


## [1.1.3] - 2026.02.04
### Added
- Added `skipNode()` method to `StreamingReader` interface, enabling efficient skipping of entire JSON nodes 
  during streaming parsing without fully deserializing them.
- Added `@NodeCreator` annotation to support ***custom object construction with parameterized constructors***. 

### Improved
- Enhanced POJO deserialization to ***automatically support Java records*** (JDK 14+). Record classes are now 
  recognized and handled seamlessly, with their canonical constructors used for instantiation without requiring 
  explicit `@NodeCreator` annotations.
- Improved constructor parameter name resolution for `@NodeCreator` annotated constructors, supporting both 
  `@NodeProperty` explicit naming and automatic parameter name detection (when compiled with `-parameters` flag).

## [1.1.1] - 2026.01.26
### Fixed
- Make `SchemaStore.register` public


## [1.1.0] - 2026.01.25
### Added
- Introduced `JsonSchema` module for ***JSON Schema validation*** (see: [json-schema.org](https://json-schema.org/)).
  Fully implements **JSON Schema Draft 2020-12**, with all official test cases passing.
- Added `@NodeField` annotation to allow ***custom mapping between POJO fields and node/property names***.

### Improved
- Unified and optimized `asMap`, `asList`, and `asArray` APIs across `Node`, 
  `JsonObject`, and `JsonPath` for more consistent structural access.

### Changed
- Renamed: `NodeUtil` to `Nodes`
- Renamed: `FunctionRegistry` to `PathFunctionRegistry`
- Renamed: `@Convertible` to `@NodeValue`

### Fixed
- `@NodeValue` now correctly supports ***annotation overrides in subclasses***, 
  even when the annotation is declared on a superclass.
- Fixed incorrect detection logic for ***missing no-argument constructors in POJO binding*** scenarios.


## [1.0.3] - 2026.01.04
### Improved
- Differentiated the semantics of `equals()` and `nodeEquals()`
- Clarified the distinction between `toNode()` and `deepNode()`
- Improved the output format of `inspect()`

### Changed
- Minor renaming and alignment of core API method names

### Fixed
- Benchmark issues


## [1.0.2] - 2025.12.25
### Added
 - Added support for **JSON Patch (RFC 6902)** via the `JsonPatch` API.
 - Added the `JsonPointer` class, providing an API consistent with `JsonPath` while exclusively 
 supporting **JSON Pointer (RFC 6901)** expressions.
 - Introduced the `@Convertible` annotation and the `NodeRegistry` class to enable a **pluggable custom type conversion mechanism**.
 - Extended **JsonPath filter expressions** with the `=~` operator, providing full regular expression matching support.
 - Added native support for `enum` types.

### Improved
 - Optimized `JsonPath` evaluation performance
 - Improved overall conversion and traversal efficiency

## [1.0.1] - 2025.12.15
### Added
 - A simple build-in JSON reader/writer
 - SJF4J now Fully Supports JSONPath. 
   - Added support for `Filter` and `Function`, including the `eval()` methods.
   - Added support for registering custom functions via `FunctionRegistry`.

--- 
## [1.0.0] - 2025.12.05

### Added
 - All this project.
