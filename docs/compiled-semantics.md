# Compiled Semantics

Internal implementation reference for the five Compiled APIs. This document records
the current execution boundaries, not a promise to compile every Runtime feature.
Keep it in sync when a change moves a boundary.

Runtime owns general JSON semantics. Compiled specializes statically known
operations and reuses Runtime semantics at explicit boundaries. A generated
method need not be free of Runtime utility calls to be useful.

## Execution vocabulary

| Mode | Meaning | Example |
| --- | --- | --- |
| DIRECT | The operation and its Java representation are selected at compilation time. | Public member access, typed parser read, generated predicate, JDBC typed getter. |
| DYNAMIC | Generated code retains the operation but resolves a value's shape, members or conversion at execution time. | `Nodes`, `NodeWalker`, raw parser reads, adapter calls. |
| FALLBACK | A semantic unit is delegated to a general Runtime implementation. | `OneOfIO.readOneOf`, structural `NodeMapper.convert`, `StreamingIO.readNode`, `SchemaPlan`. |
| ERROR | The declaration cannot be accepted under the Compiled API's contract. | Invalid path, ambiguous creator, incompatible mapping, unsupported schema without permission. |

DIRECT may call shared helpers such as `Numbers` or format validators. DYNAMIC
may use a statically selected local adapter. Neither implies a whole-operation
fallback. Conversely, a cached Runtime plan or metadata object does not turn
a delegated operation into direct execution.

A method can contain multiple modes. Record both the delegated unit (value,
property, predicate, object, row, or method) and its reason. The presence of a
helper call or a class named `RUNTIME` in an internal plan is not sufficient to
classify its execution.

## Summary

| API | Compiled unit | Dynamic boundary | Runtime fallback unit | Explicit fallback switch |
| --- | --- | --- | --- | --- |
| CompiledBinder | Typed value read/write and structural traversal | Untyped values, dynamic members, codecs, local external reads | Value, selected subtype, containing POJO; some whole writes | No |
| CompiledMapper | Structural mapping and recursive conversion | Runtime source entries, dynamic member access, scalar conversion | Individual conversion (possibly a structural subtree) | No |
| CompiledJdbcMapper | Row mapping and column layout | Result metadata, raw/driver-provided column values | Individual column conversion | No |
| CompiledNavigator | Static path traversal and filter plan | Unknown node access, traversal and function dispatch | Unsupported filter predicate | `fallback=false` by default |
| CompiledValidator | Schema predicate and Java projection | Dynamic node projection and JSON operations | Entire validation method | `fallback=false` by default |

This table describes implementation boundaries rather than a feature checklist.
The sections below distinguish intentional dynamic behavior from current
optimization limitations.

## Shared model and registration

- `CompilationContext` establishes one generated interface's view of types,
  annotations, properties, paths, interface methods, codecs and external nodes.
  `TypeSystem`, `PropertyResolver`, `NodeAccessResolver`, and
  `StaticPathResolver` are shared by operation-specific compilers.
- Creator resolution is operation-specific where the public contracts differ.
  Binding and mapping must not silently adopt each other's constructor rules.
- A known `@NodeValue` or ValueCodec is a logical value, not a traversable
  POJO merely because its Java type has fields. Its raw representation may be
  a container; that does not make the logical value a container.
- Discovered ValueCodec and ExternalNode declarations belong to the generated
  interface's metadata view. A statically selected adapter/codec can be
  referenced directly. Discovery does not register it in Runtime registries.
- A dynamic value declared as `Object`, an ordinary Runtime call, or a fallback
  subtree does not automatically inherit the interface's local registrations.
  Runtime uses its own metadata and configuration unless generated code passes
  a selected codec/adapter explicitly. Such an operation can fail at execution
  time if the required Runtime registration is absent.
- Invalid declarations, ambiguous selection, and known unsafe writes should be
  diagnosed during annotation processing. An explicit fallback is not a general
  mechanism for hiding declaration errors. Current coverage of these diagnostics
  differs by compiler.

Primary implementation: [CompilationContext][context], [TypeSystem][types],
[CompiledMetadata][metadata], [PropertyResolver][properties],
[NodeAccessResolver][access].

## CompiledBinder

### Normal binding

| Situation | Read | Write |
| --- | --- | --- |
| Native scalars, boxed primitives, enums | DIRECT typed read/conversion | DIRECT typed write |
| Known ValueCodec / NodeValue | DIRECT selected metadata; dynamic raw-shape selection when necessary | DIRECT selected metadata/raw writer |
| Explicit runtime-only codec format or pattern | Runtime metadata resolution; typed or generic codec read | Runtime metadata resolution; codec write |
| POJO, record, supported creator | DIRECT construction and member binding | DIRECT readable members |
| JOJO | DIRECT declared members, DYNAMIC extras | DIRECT declared members, dynamic extras delegated as needed |
| Compatible typed List/Set/Map | DIRECT traversal and recursive value plans | DIRECT traversal, subject to backend boundaries |
| Java array | DIRECT typed element loop | DIRECT on native JSON backends; FALLBACK on Simple/Snake |
| Raw List/Map and supported Object containers | DYNAMIC raw container read when eligible | Generated container traversal or streaming fallback |
| Plain JsonObject/JsonArray | Shared structural helper | Backend-dependent structural or Runtime write |
| Object | DYNAMIC raw value read | FALLBACK value serialization |
| ExternalNode with a discovered local adapter | Generated recursive adapter-based construction | Runtime serialization |
| Other compile-time-unknown external representation | FALLBACK typed Runtime read | FALLBACK Runtime write |

A local external read constructs scalar/object/array nodes through the selected
adapter and uses its declared child type's ordinary read plan. The current
write compiler does not select that local-adapter read plan for writing.
Do not assume a locally readable external representation is also writable
without Runtime registration.

Known unsupported shapes are not automatically delegated. Examples include
unsafe collection generic arguments or implementation types, unsupported Map
keys, inaccessible selected POJO members, invalid creators, and an unsupported
node kind. Unresolved or explicitly runtime-only codec metadata is a separate
case and can fail during generated-instance initialization or execution.

### OneOf read

| Declaration / condition | Current execution |
| --- | --- |
| CURRENT, no discriminator, all raw JSON shapes statically known | DIRECT JSON-type switch on all seven backends, then normal candidate read plans |
| Any candidate raw shape unknown | FALLBACK entire OneOf value; no partial shape table |
| CURRENT, discriminatorKey, eligible POJO candidates, Jackson2 | DIRECT discriminator switch; generated subtype-content reader |
| Same key mapping on other backends | FALLBACK entire OneOf value |
| CURRENT, discriminatorPath | FALLBACK entire OneOf value |
| PARENT property | FALLBACK containing POJO/JOJO (including other properties in that object) |

For Jackson2 key dispatch, every candidate must pass the current preflight:
accessible class/record, ordinary OBJECT_POJO, resolvable Creator, no direct
PARENT OneOf or class-level OneOf on the subtype. A writable discriminator
property (including aliases) still prevents this optimization. A consumed
Creator argument may currently be bound directly only if it is String.
JOJO candidates still use Runtime. Neither final classes nor exactly one
public constructor are required.

After dispatch, the selected subtype reuses normal compiled reads. Before
dispatch, names and raw values are buffered in input order, lazily allocated
only if needed. Scalar replay is direct; codec replay uses selected metadata;
complex replay uses `NodeMapper.convert` (including generic target type).
Explicit member/creator OneOf replay uses `OneOfIO.convertRawOneOf` with
Runtime member metadata. Class-level OneOf replay uses NodeMapper. Consequently
local registration behavior can differ between a complex buffered prefix and
a directly compiled suffix. This is a property-level fallback, not a whole
object fallback. Nested CURRENT OneOf and recursive subtype graphs can compile
without a scalar-only preflight restriction.

The declaration validator rejects empty cases, self-cases, incompatible
candidate types, simultaneous key/path discriminators, non-POJO key cases,
empty/duplicate discriminator values, duplicate statically known raw shapes,
invalid ROOT/PARENT usage, selected subtype class-level OneOf, and selected
subtype direct PARENT fields (including inherited fields). Creator
scope/codec/annotation conflicts are also checked. These checks apply to
encountered declarations; they are not a proof that every Runtime-only nested
declaration has been analyzed.

### OneOf write

Write dispatch is based on the actual Java class, not the order or presence of
a JSON discriminator. All backends can emit eligible mapped subtype branches.
The current writer preflights each candidate graph, including visibility,
property access, object strategy and container compatibility. A mapped
constant String may be inlined under its existing special rules.

- Eligible candidate: normal compiled write plan.
- Visible POJO candidate that fails the graph preflight: cached Runtime
  `PojoInfo` and `StreamingIO.writePojo`.
- Other candidate or unmapped actual class: ordinary Runtime write of the
  value. Runtime can serialize classes not listed in the read mapping.

The write preflight is more conservative than ordinary POJO write compilation
(e.g. custom property naming/strategy, ignore annotations and inaccessible
members). This is a current optimization boundary, not a new JSON contract.

### Backend boundaries

| Backend | Structural read/write strategy | JSON-type OneOf read | Key OneOf read |
| --- | --- | --- | --- |
| Jackson2 | Native traversal/name matching plus typed wrapper reads; native write | DIRECT dispatch | DIRECT eligible POJO dispatch |
| Jackson3 | Native traversal; additional native read specialization for supported graphs; native write | DIRECT dispatch | FALLBACK |
| Fastjson2 | Native raw-name fast paths, generic matcher continuation; native UTF-8/UTF-16 write | DIRECT dispatch | FALLBACK |
| Gson | Streaming read; shared structural JSON write | DIRECT dispatch | FALLBACK |
| JSON-P | Streaming read; shared structural JSON write | DIRECT dispatch | FALLBACK |
| Simple | Streaming read/write | DIRECT dispatch | FALLBACK |
| Snake (YAML) | Streaming read/write | DIRECT dispatch | FALLBACK |

AUTO is a compile-time backend selection, not runtime backend dispatch.
The JSON priority is Jackson3, Jackson2, Gson, Fastjson2, JSON-P, Simple.
YAML selects Snake. An unavailable or incompatible explicit backend is an
error.

Additional write boundaries:

- Simple/Snake use the streaming writer. With `includeNulls=false`, a
  non-codec root delegates to Runtime. With nulls included, a graph that is
  not fully concrete and has no adapted descendant also delegates at the
  root. Graph eligibility is determined by `fullyConcreteGraph` and
  `containsAdaptedValue` in StreamingWriteEmitter, not just the root type.
- Fastjson2 falls back for an entire write when native writer features do not
  permit its raw-name path. Generic field-name matching on read is not the
  same as a Runtime binding fallback.
- Backend and annotation-fixed `includeNulls` / `exactNumbers` policies
  remain in effect where generated code delegates. An injected backend binder
  customizes native settings, not the compiled interface's semantic policies.

Primary implementation: [BindingCompiler][binding], [ReadEmitter][read],
[BindingHelperEmitter][bindinghelper], [WriteEmitter][write],
[StreamingWriteEmitter][streamwrite], [Fastjson2WriteEmitter][fastwrite],
[BackendCatalog][backends].

## CompiledMapper

CompiledMapper generates mappings between declared Java types; it is not a
general replacement for NodeMapper. The compiler selects a conversion strategy
for each root or nested value.

| Situation | Current execution |
| --- | --- |
| Assignable value under reuse policy | DIRECT reference reuse |
| Explicit / preferred / selected mapper or compute method | DIRECT invocation |
| POJO/record/creator mapping | DIRECT property reads, construction and writes |
| Typed List/Set/array/Map conversion | DIRECT generated traversal, recursive conversion plans |
| Plain JsonObject/JsonArray and dynamic JOJO extras | Shallow projection as specified by the mapping contract |
| Map/JsonObject or unknown source member access | DYNAMIC access and generated conversion |
| Known local ExternalNode source/target | Adapter operations for supported scalar and structural create mappings |
| Known codec | Direct codec conversion where raw types and declarations permit |
| Runtime value codec / dynamic strict scalar adaptation | Runtime NodeMapper leaf conversion |
| Type-level OneOf target selected as conversion strategy | FALLBACK individual conversion through NodeMapper |
| RawPolicy.CAST | Java cast, not a Runtime semantic conversion |

An assignable reuse or selected explicit conversion may precede OneOf or
codec conversion. The automatic strategy is not applied when a different
strategy has already been selected.

A declared Object source does not imply arbitrary Runtime structural mapping:
for generated root Map/JsonObject/JOJO projections it must be a runtime Map,
and for generated array-like projections a runtime List. Statically known
local external sources use their adapter-specific path. Runtime leaf
conversion uses NodeConfig.DEFAULT and Runtime registrations; it is not
equivalent to compiling a full nested structural mapper.

Unsupported automatic root ExternalNode updates, root ValueCodec updates,
unsafe target generics, ambiguous/incompatible converters, impossible
constructor/property access and unsupported structural shapes produce
diagnostics. A failed plan is not silently replaced with a general mapper.
Private Runtime binding properties are outside CompiledMapper's contract.

Primary implementation: [ConverterResolver][converter],
[ConversionCompiler][conversion], [ConversionEmitter][conversionemitter],
[MappingCompiler][mapping], [CompiledMapper][mapperannotation].

## CompiledJdbcMapper

JDBC mapping has a different source model: a JDBC row, not an arbitrary JSON
object graph. Column discovery and driver conversion are expected execution
behavior, not failed Java specialization.

| Situation | Current execution |
| --- | --- |
| Known POJO/JOJO, record, selected Creator | DIRECT compiled row construction |
| ResultSetMetaData / prepared JdbcRowMapper | DYNAMIC column layout resolution; typed generated row mapper |
| Map<String, Object> row | DYNAMIC column enumeration and raw JDBC values |
| JOJO extras | DYNAMIC unconsumed columns |
| Standard scalar/SQL types | DIRECT typed ResultSet getters, with null handling |
| Enum | DIRECT string read and enum conversion |
| Object column | DYNAMIC getObject |
| Local compatible ValueCodec | DIRECT read of codec raw JDBC type and codec call |
| NodeValue or codec requiring Runtime conversion | FALLBACK column conversion via getObject and NodeMapper.to |
| Other driver-supported/custom scalar types | DYNAMIC JDBC typed getObject(Class), not NodeMapper |

Prepared mappers capture column layout, not the ResultSet. Ordinary cursor
methods consume rows; prepared row mappers do not. The driver determines
support for JDBC typed conversions. Built-in JSON codecs do not by themselves
change JDBC's typed read strategy.

ERROR: non-concrete row/column types; unsupported row targets; Map row
targets other than Map<String,Object>; rules or PRESENT_ONLY on Map row
targets; updates, nested JDBC source paths, unsupported nested structural
column targets, invalid target paths/creators and inaccessible members.
Mutable target property paths can traverse existing parents; parents are
not allocated automatically. No generic Runtime row-mapper fallback exists.

Primary implementation: [JdbcCompiler][jdbc], [JdbcEmitter][jdbcemitter],
[CompiledJdbcMapper][jdbcannotation].

## CompiledNavigator

Get/put paths and find paths have different plans.

| Situation | Current execution |
| --- | --- |
| Static Name/Index/Param get and put | DIRECT path plan and typed access |
| Statically known local ExternalNode | Generated adapter access |
| Unknown node or dynamic JOJO/JsonObject member | DYNAMIC Nodes/NodeWalker access |
| Find name/index, wildcard, slice, union, descendant | Generated selection/traversal; dynamic iteration where needed |
| Supported filter expressions | Generated predicate and shared semantic helpers |
| Registered/custom filter function | Generated call with runtime function dispatch as needed |
| Unsupported filter expression | FALLBACK cached FilterExpr, only with fallback=true |

A fallback predicate does not replace the enclosing find traversal with
JsonPath execution. Get and put do not gain a Runtime fallback from the
flag. Descendant traversal of an open graph uses dynamic traversal;
a homogeneous local ExternalNode can retain the adapter's child type.
Non-homogeneous local ExternalNode descendant traversal is rejected.

Invalid static access, invalid operation signatures/paths, impossible target
writes, unsupported ensure allocation, unsafe Map keys, and traversal into
logical values are compile errors when detected (some inapplicable find
selectors instead select nothing by JSONPath semantics).
Unsupported filter expressions fail compilation by default; examples include
dynamic array literals, unsupported path selectors or scalar operations on
container-encoded logical values. A filter may still fail at execution for
invalid dynamic input or an unavailable function.

Regex engine selection applies to both compiled regex predicates and cached
fallback predicates; it is explicitly supported, unlike arbitrary local
node registrations crossing a fallback boundary.

Primary implementation: [NavigatorMethodAnalyzer][navanalyzer],
[PathCompiler][pathcompiler], [FindCompiler][find], [FilterCompiler][filter],
[FindEmitter][findemitter], [CompiledNavigator][navannotation].

## CompiledValidator

The schema predicate is compiled independently of the fastest available
Java projection. Boolean and void methods can be compiled without SchemaPlan
evaluation; dynamic Nodes access does not disqualify them.

| Situation | Current execution |
| --- | --- |
| Standard supported assertions (draft-07, 2019-09, 2020-12) | DIRECT generated predicates |
| Known POJO fields/getters | DIRECT access when semantically safe |
| Object/Map/JSON tree, dynamic POJO projection | DYNAMIC Nodes traversal within compiled predicates |
| Known local ExternalNode | Adapter-based projection for supported assertions |
| NodeValue / codec | Logical value projection, not POJO member traversal |
| Schema oneOf with known Java candidates | Optional typed specialization; generic compiled branch count where needed |
| Static references / supported dynamic-reference specialization | Generated helper calls |
| Unsupported schema or unsupported Java projection | FALLBACK entire method if allowed; otherwise ERROR |
| ValidationResult return | FALLBACK entire method; requires fallback=true |

Important Runtime-only cases:

- Cross-schema evaluated-location tracking for unevaluatedProperties/items,
  beyond supported isolated and statically provable coverage.
- Unsupported adjacent reference assertions, unresolved dynamic scope or
  specialization limit; custom vocabulary/meta-schema semantics and
  unsupported active dialect keywords.
- Unsupported projection of codec representations, or deep JSON equality
  (container const/enum and uniqueItems) on local external representations.
- Aggregated ValidationResult diagnostics.

A child check with a fallback, including a oneOf without a complete generic
compiled predicate, propagates to method planning. For inherited schema
bindings, a single unsupported binding delegates the entire method. The
presence of subplan machinery in the emitter does not imply that the public
method compiler currently mixes unsupported checks into an otherwise direct
validator.

Invalid signatures, invalid or missing schema resources/bindings, and
schema-analysis errors are not repaired by fallback. Runtime fallback requires
the original schema resources at deployment. The existing
[CompiledValidator reference](compiled-validator.md) describes exact keyword
coverage and the official test-suite allowlist; avoid maintaining a second
independent keyword inventory here.

Primary implementation: [SchemaCompiler][schema], [SchemaMethodGenerator][schemamethod],
[SchemaCheck][schemacheck], [SchemaEmitter][schemaemitter].

## Convergence policy (proposed maintenance rules)

The preceding sections describe current code; this section describes the
recommended direction, not additional implemented behavior.

1. Optimize operations, not the Cartesian product of concepts. Let normal
   recursive plans handle nested combinations. Do not implement a second
   raw-to-node converter or a second schema evaluator in generated code.
2. Share classification, metadata discovery, access resolution and declaration
   validation where the semantic contract is the same. Keep operation-specific
   plans, Backend emitters and Creator rules where contracts genuinely differ.
   A universal execution IR is not required.
3. Prefer the smallest semantic delegation that retains correctness. A larger
   boundary is appropriate when evaluation state must remain shared (PARENT
   OneOf, complex Schema evaluation). Do not force finer fallback at the
   expense of another implementation of that state.
4. Report invalid static declarations early. Distinguish a valid but
   unsupported optimization from an invalid declaration. Do not add special
   preflight exceptions merely to preserve historical fallback behavior.
5. Treat local metadata visibility as explicit. Do not propagate local
   registries through arbitrary Runtime calls or add global registration
   side effects to make every combination work.
6. New direct paths must justify their maintenance cost with a representative
   usage or measured benefit. Preserve existing hot paths and disclose
   potential regressions as required by AGENTS.md. Fallback itself is not a bug.

### Open boundaries to review, not a feature backlog

| Boundary | Question |
| --- | --- |
| Binder OneOf | Are key dispatch differences, prefix/suffix local metadata differences and conservative writer eligibility acceptable and documented? |
| Binder backends | Is whole-root streaming/Fastjson2 fallback still necessary for each condition? |
| Shared metadata | Which static classifications and OneOf diagnostics are duplicated or inconsistent across operations? |
| ExternalNode | Which local read/write/conversion boundaries are intentionally asymmetric? |
| Validator | Which official fallback groups are intentional long-term evaluation boundaries? |
| Diagnostics | Which Runtime handoffs remain implicit in emitters rather than explicit in a compiler plan? |

Do not interpret this table as a mandate to implement each missing direct
path. First decide whether the existing boundary is acceptable.

### Verification and observability

Today the fallback flags and diagnostics differ by API. There is no single
cross-API report. Existing generated-source assertions, execution tests and
the Validator official fallback allowlist provide partial visibility.

A future opt-in annotation-processing report should record method, semantic
location, mode, delegated unit and reason, based on the actual compiler plan
and emitter decisions. Do not introduce runtime counters, per-call checks or
a public API option solely to produce this report. Before adding a shared
abstraction, inventory the existing decision sites.

Keep tests focused on both outcomes and boundaries:

- For direct optimizations, assert the intended generated path and execute
  representative inputs, including nested and recursive values.
- For intentional fallback, verify the delegated unit, Runtime equivalence
  where the same registrations/configuration apply, and preservation of
  compiled ancestors or siblings where promised.
- For invalid declarations, assert the compiler diagnostic rather than
  a later Runtime exception.
- Test backend-specific decisions only where semantics or execution differ.
  Share fixtures rather than enumerating every theoretical combination.

Suggested completion criterion: each supported declaration has a deliberate
execution boundary, invalid cases are diagnosed when statically knowable,
and direct/fallback decisions can be inspected and tested. Zero Runtime calls
is not a completion criterion.

[context]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/CompilationContext.java
[types]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/type/TypeSystem.java
[metadata]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/discovery/CompiledMetadata.java
[properties]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/property/PropertyResolver.java
[access]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/access/NodeAccessResolver.java
[binding]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BindingCompiler.java
[read]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/ReadEmitter.java
[bindinghelper]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BindingHelperEmitter.java
[write]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/WriteEmitter.java
[streamwrite]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/StreamingWriteEmitter.java
[fastwrite]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/Fastjson2WriteEmitter.java
[backends]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BackendCatalog.java
[converter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConverterResolver.java
[conversion]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConversionCompiler.java
[conversionemitter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConversionEmitter.java
[mapping]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/MappingCompiler.java
[mapperannotation]: ../sjf4j-core/src/main/java/org/sjf4j/annotation/mapping/CompiledMapper.java
[jdbc]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/jdbc/JdbcCompiler.java
[jdbcemitter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/jdbc/JdbcEmitter.java
[jdbcannotation]: ../sjf4j-core/src/main/java/org/sjf4j/annotation/mapping/jdbc/CompiledJdbcMapper.java
[navanalyzer]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/path/NavigatorMethodAnalyzer.java
[pathcompiler]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/path/PathCompiler.java
[find]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FindCompiler.java
[filter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FilterCompiler.java
[findemitter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FindEmitter.java
[navannotation]: ../sjf4j-core/src/main/java/org/sjf4j/annotation/path/CompiledNavigator.java
[schema]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaCompiler.java
[schemamethod]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaMethodGenerator.java
[schemacheck]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaCheck.java
[schemaemitter]: ../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaEmitter.java
