# Compiled Semantics

This is the internal contract and support inventory of the Compiled APIs.
It governs processor changes and review, not just documentation of generated code.
The Runtime model is the semantic reference; Compiled APIs specialize operations
on that model within their own public operation contracts.

The contract below is normative. The support matrices describe the current
implementation, including known gaps. A gap is not permission to silently
change semantics, and it is not automatically a request for optimization.

## Raw and ValueRaw conversion

Raw OBNT representations are String, Number, Boolean, null, Map and List.
A raw node kind describes the current representation, not whether every
descendant is raw. A ValueCodec's Map/List encoding belongs to the logical
atomic Value and is not a structural traversal target.

- `NodeMapper.convertToRaw` recursively converts structural nodes; codec
  encodings are returned as supplied by their codec.
- `NodeMapper.toValueRaw` encodes only codec-backed values using the selected
  format; Optional wrappers are transparent. All other nodes retain
  their stored representation, including Character, Enum, external scalars and
  external nulls and unknown values. Unknown values retain identity and UNKNOWN
  kind; they are not rejected. This is not recursive Raw conversion, nor a guarantee of a raw result.
- `NodeWalker.valueRawInObject` reads and converts a selected member to ValueRaw.
  Named declared properties prefer their explicit codec/format/pattern;
  other values use NodeConfig/default format. Missing members and Java null
  or empty Optional values return Java null; native external nulls retain their
  representation. Ordinary access keeps the stored value.
- `NodeWalker.accessForValueRawInObject` and `tryAccessForValueRawInObject`
  fill `Access.node` with the converted value, `present` with physical presence,
  and `kind` with the actual selected logical kind. A missing member has
  null node and UNKNOWN kind; a present unknown value retains its node and UNKNOWN
  kind with `present=true`; a present logical null has VALUE_NULL kind.
  Codec kinds retain the declared encoding shape (even for a null encoding),
  including atomic VALUE_CODEC_MAP/LIST. Do not infer structural shape from
  the converted Java object. Array elements and root nodes use
  `NodeMapper.toValueRaw(node, null, access, config)` after ordinary access if needed;
  the method returns `access.node` directly; pass an explicit property codec
  instead of `null` when required. `PathSupport` only provides
  selector-based traversal, not standalone value conversion. RFC 9535 `match()`
  and `search()` helpers (including invalid-pattern handling) live in
  `FunctionRegistry`; generated typed regex paths retain direct matching.
  The conversion method changes only `node` and `kind`. For absent array
  elements, skip conversion. Ordinary access does not populate `kind`.
- Path filter comparisons and built-in value-consuming functions convert only the
  terminal singular value to ValueRaw, honoring property codecs. Existence and ordinary
  structural navigation retain stored nodes. Singular reads that need an
  Object-only absence result share `NodeWalker.MISSING`; it is not an OBNT node.
  Known missing ValueRaw selections skip conversion via `Access.missingValueRaw()`,
  clearing node/presence and setting kind to `NodeKind.MISSING`. A present
  unclassified value remains `UNKNOWN`; missing has no JSON shape (maps to
  `JsonType.UNKNOWN`) and is not a compile-time Java representation. `Access.present` remains
  the independent presence contract. Generated filters retain direct
  property/codec access and use a shared precomputed String/Integer selector array
  for dynamic suffixes and exact-class fallbacks, without per-candidate path arrays.
  Registered external scalars remain native until consumption, avoiding eager
  scalar boxing in Access.node. Locally declared compiled adapters may still
  directly extract scalar values because they need not be runtime-registered. Atomic
  Map/List encodings and null-returning codecs retain their codec kinds;
  same-kind encoded values compare by raw equivalence, but never become
  structural arrays/objects or logical null. Runtime and generated comparisons
  pass the raw values and their resolved NodeKind explicitly to shared comparison
  operations. Resolved ordinary numeric ordering uses the shared `Numbers.compare`
  fast path; other representations use the general comparison contract.
  Singular scalar evaluation reports its kind in Access.kind; the
  caller captures it before reusing Access. FilterExpr.evalValueRaw returns the
  converted value and its kind; eval preserves stored-node semantics and evalTruth
  handles logical contexts, including query existence. No encoded-value wrapper is needed.
  The value() function preserves this kind, size and regex functions consume it,
  and dynamic array literals retain element kinds using the existing Access
  carrier. Custom function arguments retain stored-node semantics; non-singular
  selections retain their node lists.
- `@MappingOptions(dynamics = DynamicPolicy.STRICT)` configures conversion of a source
  whose node kind is not known at compile time. It does not imply Raw OBNT.

These APIs establish the Runtime contract. Compiled Schema uses
`NodeWalker.accessForValueRawInObject` for dynamic members, retaining the
resolved kind in a local before reusing Access. Applicator helpers borrow
the caller's Access only when they perform dynamic member reads; recursive
reference helpers retain an independent scratch scope. Type and keyword
applicability use `kind.jsonType()`; nested predicates carry the resolved kind.
Optional dynamic members that need a value check reuse `Access.present` from
the same read. Presence-only checks, statically selected codecs and local
external adapters keep their existing paths.
Dynamic member literal comparisons retain their existing atomic Map/List
codec exclusion; Runtime and statically encoded literals are unchanged.

Runtime schema `Instance` retains the original node and its ValueRaw representation,
with `NodeKind` as the source of logical shape and codec classification.
Plain OBNT, POJO and external nodes need classification only. A selected
`ValueInfo` caches its atomic `nodeKind` derived from the declared `rawJsonType`.
Runtime classification, ValueRaw conversion, and Schema consume this same
metadata; Schema encodes through `ValueInfo.valueToRaw` without an Access
holder. Optional layers are unwrapped by `Optionals.unwrapAll` before
classifying the content, retaining the original node and the content's metadata.
Declared type metadata and encoded-child caches avoid redundant metadata lookup
and repeated codec encoding.

## 1. Responsibilities

| Layer | Owns | Must not own |
| --- | --- | --- |
| Runtime semantic model | Node classification, portable values, properties, codecs, external adapters, OneOf meaning, general execution | Compiled optimization eligibility or generated code |
| Shared processor semantics | Compile-time counterpart of classification, annotation/registry discovery, access resolution, declaration checks and static type facts | Backend optimizations or operation-specific execution |
| Operation compiler | Operation contract, recursive value/access/check plans, execution mode and delegation boundary | Another general Runtime engine; backend-specific Java emission |
| Emitter | Translation of the selected plan to Java and backend primitives | Independent declaration validation, silent semantic strategy changes |
| Backend implementation | Parser/generator mechanics, native fast paths and backend-specific feasibility | Node/Codec/OneOf/Creator semantics |

Compile-time decisions must preserve the Runtime meaning of shared concepts.
Where an operation intentionally has a narrower contract (e.g. Mapper reuse,
JDBC rows, public-only member access), its own documented contract applies.

The processor cannot discover arbitrary Runtime registrations. It must not
pretend to know them, or register local declarations globally.

Shared implementation already exists in [CompilationContext][context],
[TypeSystem][types], [CompiledMetadata][metadata], [PropertyResolver][properties]
and [NodeAccessResolver][access]. Creator selection remains operation-specific
when the public construction contracts differ. The table specifies ownership,
not a requirement to merge all plans into a universal IR.

`NodeReadEmitter` and `NodeWriteEmitter` own direct Java member expressions
for resolved `PropertyAccess`, including Binder-specific properties and Validator
static projections. Schema check plans retain the resolved property metadata,
not Java source fragments. Structural member presence, bounds and the
consequences of missing/null remain operation-specific. A logical-null
expression is shared by `NodeReadEmitter.logicalNull`: statically resolved
non-wrapper values use Java null checks; known single-layer wrappers use
direct presence checks; unknown or nested wrappers use Runtime Optionals.
This is not a member-presence predicate.

### Runtime facade and algorithms

`Nodes` is the default-configuration facade. `NodeWalker` owns structural
access, traversal, mutation, equality/hash, duplicate detection and inspection.
`NodeMapper` owns conversion (including Raw and ValueRaw) and shallow copy. Internal
Runtime path, patch and schema operations call these implementations directly.
Walker semantic algorithms accept `NodeConfig`. Equality/hash and duplicate
checks honor the selected type-level format and explicit property codecs
recursively. Non-null scalar codec encodings compare with equivalent ordinary
scalar nodes. Map/List encodings and null-returning codecs remain opaque:
only matching codec kinds compare by encoded value, never by equivalence to a
structural node or logical null. Optional wrappers are transparent. The `equals` / `hash` overloads accepting `NodeKind` consume ValueRaw nodes
and their resolved kinds; Path passes these directly, without encoded-value wrappers. Schema const/enum retain their own
raw-literal comparison policy. NodeConfig does not turn equality into
serialization (for example, includeNulls does not omit members).

### Structural access

Runtime `NodeWalker` owns strict access, tolerant value reads and tolerant
presence-aware reads. The read result preserves the stored representation,
including Optional wrappers and external null nodes. Unwrapping an Optional owner does
not convert a stored leaf to ValueRaw. Presence is physical location existence, not
logical non-nullness. Strict access retains its existing invalid-owner
errors; tolerant navigation collapses unsupported shapes to absence, not
getter or adapter failures.

A read of a declared POJO member requires a gettable property. A JOJO
also has its own dynamic member view: when no gettable declared property
matches a name, its dynamic members remain readable, including a dynamic
entry with the name of a write-only property.

Runtime Navigator can reuse query-local Access and TravAccess frames.
Compiled Navigator and Mapper emit direct access for resolved types and
delegate unknown representations to NodeWalker. Mapper distinguishes
value-only reads, reached-parent reads for converter invocation, and
physical presence reads for missing-sensitive assignments. Its strict
access semantics are not interchangeable with tolerant navigation.
A value-first presence check needs a separate lookup only for physical
Java null. Do not introduce a generated Access allocation solely for
presence; use existing metadata holders where their reuse is beneficial.

Validator owns Schema required, properties and logical-value checks
independently of Mapper assignment semantics. Required-only checks
must not invoke a value getter merely to establish presence. Known
adapters retain their direct structural and strict scalar contracts.


### Portable streaming cursor

The shared streaming contract is the runtime `StreamingParser` and
`StreamingGenerator` API, not a second polymorphic code-generation API.
Compiled input Navigator and Validator should emit logical API calls directly;
extract small shared generation utilities only when actual reuse warrants it.

`binding.NativeReadOperations` and `binding.NativeWriteOperations`
are implementation details of Compiled Binder. Native read instructions reside in `binding.jackson` and `binding.fastjson2`; Portable reads do not instantiate Native strategies. They reuse structural
generation across logical and backend-specific strategies without exposing
Binding metadata or native cursor requirements to other compiled modules.

`NativeReadOperations` handles Binding's name matching, container traversal and
scalar/enum instruction generation. `ReadEmitter` owns construction,
property assignment, OneOf, codec selection and recursive helper planning.
A native cursor read strategy is selected when the recursive read plan is
supported, with guards for runtime-selected codec metadata where necessary. Jackson 2, Jackson 3,
and Fastjson2 support owned byte/stream and String/Reader inputs,
native scalar/enum roots, Optional, Java arrays, List, Set, typed Map,
raw OBNT graphs, plain JsonObject/JsonArray (adopting owned raw storage), and statically
resolved POJO/creator and no-args JOJO plans, including recursive
references. JOJO uses the same declared-property instructions and reads dynamic extras
as raw OBNT values, respecting ignored names and readDynamic. Statically compiled JSON-type and discriminator-key OneOf plans may also own the native cursor when every subtype is eligible.
Key dispatch uses a prepared discriminator name where available, otherwise ordinary member-name matching; both preserve prefix replay and duplicate-discriminator checks.
UUID and selected temporal codecs may use specialized native instructions only
when the initialized ValueInfo is the original built-in codec and no alternate
JSON shape is selectable (or the format is explicit). Other codecs with a
statically known supported raw scalar, Map or List use the native raw reader
and the initialized ValueInfo.rawToValue; their raw class must match and they
must not own a streaming parser. Unknown raw types, automatic multi-shape
selection and incompatible initialized metadata retain the existing fallback
before acquiring the native cursor. Ineligible
Fastjson2 plans retain packed-name and native scalar optimizations;
ineligible Jackson plans retain portable traversal. Gson always uses Portable compiled reads. Native cursor
helpers pass the cursor throughout the supported graph. Generated helpers,
name matchers, prepared member names, packed-name guards and enum metadata
are retained only when referenced by reachable members. Shared matcher
metadata remains available to both strategies. Fastjson2 retains enum
encodings only for the output modes that actually use them. Native denotes
backend-specialized execution, not a requirement to bypass concrete backend
adapters or eliminate every semantic fallback. Explicit
`Implementation.PORTABLE` disables native specialization.
Fastjson2 packed-name matches compare complete encoded names; hash fallback
confirms the decoded property name (including aliases) before assignment.
Enum names use exact `Enum.valueOf` semantics; ordinal and null handling
remain unchanged. Array loops validate pending value boundaries.

Native Jackson 2 retains its expected-name fast path and inline fallback.
Native Jackson 3 selects byte or character helpers at compile time. Byte
helpers use the native matcher directly; character helpers probe prepared
names along the ordered prefix, then switch to normal matching for the rest
of that object after the first miss. Both advance to the value once after
primary-name or alias resolution. Unknown names are skipped and malformed name
tokens rejected. Public read input types are unchanged.

`NativeWriteOperations` handles Binding output tokens, separators, encoded names,
scalars, enums and typed raw writes. Jackson native compiled writes use the
concrete Jackson2Generator / Jackson3Generator adapters for structure, prepared
names, encoded enum strings, scalars and typed raw values, retaining
null-specialized string member helpers and indexed list traversal. This
backend-specific strategy is independent of PORTABLE; use measured performance,
correctness and simplicity rather than cursor exposure to choose native code.
Fastjson2 retains its specialized native writer and UTF-8/UTF-16 encoded names,
including direct built-in codec and Number writes. JSON-P uses its native writer
instructions; Gson uses Portable writes in both implementation modes. Backends with direct native writer strategies
acquire the writer once and pass it through the structural helpers. Built-in
codec shortcuts require identity guards; custom codecs and dynamic values
retain semantic streaming fallback.
`PortableWriteEmitter` owns Portable traversal and null inclusion; `StructuralWriteEmitter` owns Native traversal. `TypeWriteSupport` shares Optional member omission, OneOf dispatch, raw codec guards and Runtime delegation during annotation processing. `WriteEmitter`
owns value dispatch, recursive helpers, codec selection and runtime fallback.
`@CompiledBinder(implementation = Implementation.NATIVE_FIRST)` (default)
selects backend-specialized generation where supported. `Implementation.PORTABLE`
selects common `StreamingParser` and `StreamingGenerator` operations for both
read and write; prepared name metadata and ordinary child plans remain compiled.
No native cursor helpers, raw-name dispatch, encoded enum tables or native writer
instructions are generated in PORTABLE mode. Backend selection and existing
semantic fallbacks are independent of the implementation policy.
Native output capabilities are internal to Binding; no new runtime dispatch
layer is introduced. Fastjson2's exact-number policy is fixed when its native
reader is created; other backends may select raw numeric precision per pending
value.

Runtime and future shared streaming code generation use a portable value
cursor, not a physical token cursor. Backend lookahead and token position
are private implementation details. A root value, a member selected by
`nextName` / `nextNameMatch`, or an element selected by `nextElement`
is pending until consumed.

- `peek` returns the type without consuming the pending portable value; `readIfNull`
  consumes it only when it is null. Both require a pending value; neither
  reports EOF, a member name or a container end as a value.
- `beginObject` / `beginArray` enter the corresponding container and
  return true, consume a null and return false, or reject another type.
- `nextName` / `nextNameMatch` and `nextElement` select a child without
  consuming its value, or consume the enclosing end marker and report end.
- A typed scalar read, `readRaw` or `skip` consumes one complete
  pending value. Nested traversal consumes a complete container by reaching
  its end. A child must be consumed before selecting the next sibling.
- `beginDocument` prepares the root value; `endDocument` completes the document.
  Backends must verify completion if not already enforced during value consumption.
  The default document hooks are no-ops. The contract does not provide
  recovery from malformed input or invalid caller sequencing. An unexpected
  EOF or invalid value position fails with an exception, not a type sentinel.

Runtime Binding and generated wrapper calls use the same value-oriented
operations. Inspection returns a JSON type only for a pending value; EOF,
member names and container ends are not value types. Native generated
readers retain their specialized physical cursor paths for complete native
reads. Jackson wrapper reads no longer transfer token ownership between
native and portable cursors; native name matching and fused scalar reads are
internal to the adapter. Upper-level operation emitters must not depend on
physical lookahead.

The generator uses the corresponding `beginObject` / `beginArray` and
explicit `endObject` / `endArray` scope operations. Unlike a reader, the
generator chooses when a container ends. Value and name writes retain the
`write` prefix; native output operations and separator handling are unchanged.

### Compile-time type and codec queries

`TypeSystem.nodeKind` is the sole compile-time node classification. It returns
`CompiledNodeKind`, a processor-owned representation independent of Runtime
`NodeKind`. Both classifications map to the shared JSON-semantic `JsonType`.
The compile-time classification always uses the current compiled interface's metadata. Native OBNT types
take precedence, followed by external nodes, logical codec values, OneOf
and ordinary POJOs. Native representation classification is an internal
implementation detail, not a second public classification.

Native Optional wrappers have distinct representation kinds, all with
unknown JSON shape. `TypeSystem.optionalReadType` and `optionalWriteType`
resolve one layer's content, with primitive content types for primitive
wrappers. `unwrapOptionalType` resolves the statically known readable layers;
it is not a statement about presence or nullability. `OptionalEmitter`
emits direct JDK presence, unwrap and wrap expressions for one resolved
layer. Operation compilers own recursive plans, missing/null distinctions,
and eligibility; shared classification alone does not establish support.

Object, external and OneOf declared types have an unknown concrete
representation at compilation time (`COMPILE_TIME_UNKNOWN`). OneOf dispatch remains a distinct
operation strategy, selected only when its declaration is not shadowed
by an earlier representation. JOJO and JAJO keep their native representation
kind while subclass OneOf metadata can select a polymorphic construction
strategy, as in Runtime TypeRegistry. A known codec with an unresolved raw type
is UNKNOWN, not an ordinary POJO.

`CompiledMetadata` provides field and class-level codec information;
`codecRawType(type, format)` describes one selected encoding, while
`stableCodecRawType` describes a uniform raw type across selectable
formats. `hasFieldCodec` queries field declarations, not logical node kind.
Field codec declarations reject native domains and unsupported raw types
at discovery. Encoded raw Map/List types must erase to Map/List themselves,
not concrete collection implementations. Adapter matching cannot override a
native representation even through a registered supertype. Automatic Mapper
codec decoding checks the actual shape-selected format, not any compatible
format within that shape.
Operation-specific choices (e.g. JDBC typed getters and Binder's
token-dependent format selection) do not redefine the classification.

Local ExternalNode declarations are resolved once through
`CompiledMetadata.externalNode(type)`, which supplies the declared node type,
child type and adapter field reference. TypeSystem uses the same local match
for classification; recognized backend representations without a local adapter
remain dynamic. Access plans consume adapter metadata, not the reverse.

`TypeSystem.readElementType` and `writeElementType` own native array element
types (including inherited generic bindings). `NodeAccessResolver` consumes
these queries for indexed and append access and supplies dynamic object and
external child access types. Mapping and Navigator reuse those access types;
Binder and Validator reuse native element queries. Selection, iteration,
construction, and write eligibility remain operation-specific.

`CompiledMetadata.oneOf` resolves and validates a consumed Java OneOf
declaration. Its cases carry the resolved subtype, discriminator values,
and statically known raw JSON shape for shape-based dispatch. The shared
resolver checks declaration legality, not backend eligibility. An unknown
raw shape remains eligible for the existing Runtime delegation.

Binder consumes the resolved declaration for read/write plans, including
member and creator overrides; member/creator source selection remains
operation-specific. Mapper validates a type-level declaration only when
it selects OneOf conversion, after assignable reuse and explicit converter
selection. Validator uses valid Java OneOf metadata only as a specialization
hint; an invalid hint does not invalidate the independent Schema oneOf
and cannot be used to specialize it. Schema branch counting and proof of
disjointness remain Validator responsibilities.

PropertyResolver owns resolved property-family metadata (name, selected
accessors, aliases, codec format and pattern). Its ordinary and Binder
discovery policies remain distinct; both use the same metadata merge.
OneOf key preflight and Binder read plans use the same resolved aliases.
Codec option conflicts are diagnosed at the property-family merge, not
again by individual compilers. Creator parameter metadata is normalized
through NodeAnnotations; parameter selection and access eligibility remain
operation-specific. `CreatorPlan` represents no-args construction, a constructor,
or a factory for Mapper, JDBC, Binder and Navigator ensure (no-args only). `CreatorEmitter` generates the call
from that resolved plan; a static factory is qualified by its actual declaring
type, not by the interface declaring the selection rule.
Direct no-args allocation checks type, enclosing instance and constructor
accessibility through `StandardCreatorResolver`, from the actual generated
interface's package. Mapper default collection implementations must be
assignable to the declared target before source emission. A root Map update
operates on the existing target and does not require an allocation strategy.
Binder and Navigator retain their own narrower construction selection rules.
Mapper Ensure and Navigator Ensure share intermediate read/write type
reconciliation and no-arg creator selection. A compatible concrete writable
Optional may refine a wildcard read representation; materialization creates
its innermost content and restores the selected wrapper through the write
access. Each operation still owns path eligibility and missing/read-only
behavior. JDBC target paths are strict and never materialize owners.
The default List, Set and Map implementations have one shared declaration;
operation eligibility and allocation sizing remain separate. Checked creator
exceptions must fit the emitted invocation boundary: declared throws for direct
Mapper construction, SQLException for JDBC row construction, IOException for
Binder read helpers, and no checked exceptions for Navigator ensure or shared
mapping conversion helpers. All compiled operations share the Runtime-oriented
property family resolver, including naming, property strategy, ignored sources
and inherited declarations. The selected read/write members are retained even
when inaccessible. Binder diagnoses inaccessible selected members; structural
access uses only directly accessible members; Validator specializes a final
POJO/JOJO's declared projection only when every selected read is direct and
cannot throw checked exceptions. Binding aliases remain input metadata, not
additional structural property names.

No Runtime registry is consulted by these queries.

## 2. Execution contract

### 2.1 Modes

| Symbol | Mode | Contract |
| --- | --- | --- |
| D | DIRECT | The operation and access/conversion strategy are statically selected; generate typed operations or call a specific shared primitive. |
| Y | DYNAMIC | Generated code owns traversal/control flow, but resolves shape, access, dispatch or scalar adaptation at execution time. |
| F | FALLBACK | Delegate a complete semantic unit to a general Runtime operation. |
| E | ERROR | Reject the declaration at compile time. Distinguish invalid declarations from valid operations outside the Compiled contract. |
| — | N/A | Not an operation or concept consumed by this API; not a claim of support. |
| ? | UNVERIFIED | Current behavior has not been established; must be investigated before relying on it. |

A cell describes the execution of the named operation at the named boundary,
not the transitive mode of every descendant. Multiple symbols denote
conditional modes; the accompanying condition is part of the cell.

DIRECT is not synonymous with inlining. A typed Numbers conversion, selected
codec call, or direct adapter access is D. A generated switch on runtime
JSON shape or actual class can be D for dispatch when its cases are fully
resolved at compile time; resolving a new shape/type/access at execution
time is Y. Nodes/NodeWalker access, raw reads and strict dynamic scalar
conversion are Y when the generated enclosing operation remains in control.
An invocation of a general structural conversion or semantic evaluator is F,
even if metadata has been cached.

The intended optimization progression is F -> Y -> D. It is not a ranking
of correctness, and no change is justified by that progression alone.

### 2.2 Decision and delegation rules

1. Validate the declaration before selecting an optimization. Invalid
   declarations must be rejected when statically knowable, even if execution
   would otherwise fall back. Do not make an illegal combination legal by
   returning a fallback plan.
2. Select D if the operation's relevant static facts suffice, Y if the
   generated operation can retain control with shared dynamic primitives,
   or F at an explicit semantic boundary. E is appropriate for a valid
   operation outside the API's supported contract or when fallback requires
   permission and is disabled.
3. Delegate only a complete semantic unit. The unit may be one value,
   property conversion, selected subtype, containing object, predicate or
   whole method. A larger unit is necessary when state cannot safely be
   separated (e.g. PARENT binding or schema evaluated-location tracking).
4. Do not silently omit constraints, members, policies or invalid input
   checks to claim a higher mode. Runtime fallback may fail normally for
   invalid input or missing Runtime registration. It must not silently
   produce a different successful interpretation under identical semantics
   and metadata.
5. Do not catch a failure of a direct operation and retry via Runtime as a
   substitute for planning. Runtime guards for explicitly planned conditional
   modes are allowed. An emitter must not introduce a new undocumented
   semantic fallback.
6. Compilation must not add Runtime dispatch, registry lookups, allocations
   or diagnostic bookkeeping to an existing unrelated fast path.

### 2.3 Metadata and composition

- A native OBNT representation is not overridden by a codec registration.
  A discovered portable value is atomic for ordinary node traversal, even
  when its encoding is a Map/List. Operations on the encoding must be explicit.
- Local ValueCodec and ExternalNode declarations belong to the generated
  interface. D/Y operations may reference a statically selected local
  declaration. Object-typed unknown values and general Runtime calls use
  Runtime registrations. Do not implicitly propagate a local registry
  through fallback. A local-only codec/adapter may consequently be unavailable
  at that boundary. Explicit codec metadata passed to an existing helper
  is not global registration.
- Composite plans recurse by operation, not by concept combinations. A
  POJO property, a Creator parameter, a container element/value, or a
  selected subtype uses the normal child operation plan, unless an explicit
  interaction rule below changes the semantic boundary.
- Do not invent separate implementations for e.g. OneOf + List + Codec,
  OneOf + Map + Creator, or ExternalNode + List + POJO. Resolve the parent
  strategy and recursively resolve its child strategies. A cycle in a
  supported graph must reuse its plan/helper instead of expanding indefinitely.
- An unsupported child does not invalidate a valid compiled ancestor unless
  that ancestor requires shared semantic state or the API contract demands
  complete compilation. The fallback unit must be stated.

## 3. Support matrix

### How to read the matrix

The independent axes are **operation**, **node representation**, and
**semantic modifier / placement**. Start with the representation matrix,
then apply the operation-specific constraints and the interaction matrix.
No Backend dimension is multiplied into these tables. Backend overrides are
listed separately in section 6.

A D parent plus an F child is a D parent with an F child, not an entirely
F graph. A parent-level F overrides descendant optimization inside that unit.
A whole-method validator fallback overrides all child checks.

Rows are stable review identifiers. The matrices cover supported families
and known exceptions; they do not assert exhaustive testing of every
permutation. A question mark is a tracked audit gap, not implicit fallback.
An unlisted modifier interaction must follow the recursive rule or be
added as an explicit row before a change relies on it.

### 3.1 Node representation × operation

Here Binder R/W means read/write, Mapper C/U means create/update, Navigator
R/W means get/find vs put/ensure, and Validator V means validation. The
ordinary compatible declared-type case is assumed. Operation-level limits
in section 4 and interaction rules in section 5 qualify these cells.

| ID | Node representation | Binder R | Binder W | Mapper C/U | JDBC row / column | Navigator R/W | Validator V |
| --- | --- | --- | --- | --- | --- | --- | --- |
| N01 | Native scalar / enum | D | D | D typed conversion | D column; E row | D value; E child traversal | D |
| N02 | POJO, declared public properties | D | D | D | D row; driver-specific typed column otherwise | D | D/Y projection |
| N03 | Record / creator-constructed POJO | D | D | D create; E unavailable writes | D row | D read; E immutable writes | D/Y projection |
| N04 | JOJO declared members | D | D | D | D row | D | D/Y projection |
| N05 | JOJO dynamic extras | Y raw read | F value writes within generated object | Y shallow entries | Y raw extra columns | Y | Y |
| N06 | Plain JsonObject | Y structural read | D/Y or F per writer | D/Y shallow create/property update; E automatic root update | E row/structural column | Y member access | Y |
| N07 | Plain JsonArray | Y structural read | D/Y or F per writer | D/Y shallow projection/update | E row/structural column | Y element access | Y |
| N08 | JAJO (JsonArray subtype) | E current Binder kind | E current Binder kind | D/Y shallow projection/update | E row/structural column | D/Y element access | D/Y |
| N09 | Map<String,T> | D typed values; Y raw Map | D typed values | D typed mapping; Y dynamic source entries | D/Y only Map<String,Object> row; E other structural column | D/Y keys/values | D/Y |
| N10 | List<T>, Set<T> | D typed elements; Y raw List | D typed elements | D typed mapping | E row/structural column | D/Y; D empty Find for Set index/slice; E indexed structural get/write | D/Y |
| N11 | Java array | D typed elements | D; streaming backend override | D typed mapping / bounded update | E structural row/column except byte[] column D | D | D/Y |
| N12 | Raw Map/List/Set | D/Y according to declared container | D traversal, dynamic children | D reuse / Y untyped members | Map<String,Object> row only; E other structural targets | D/Y | Y children |
| N13 | Object / unknown representation | Y raw Object; F typed unknown | F value | Y scalar or supported dynamic structural source; F selected conversions | Y column; E row | Y | Y |
| N14 | Statically known local ExternalNode | D/Y adapter construction (native cursor when the complete plan is eligible) | F Runtime write (local adapter not inherited) | D/Y supported mutable create; E immutable create and automatic root external update | — adapter not consumed | D/Y adapter access | D/Y adapter projection |
| N15 | ExternalNode known only to Runtime | F if delegated as unknown type; otherwise ordinary declared-type plan | F if delegated as unknown type; otherwise ordinary declared-type plan | Y/F at dynamic boundaries; no static adapter | — | Y at dynamic boundary | Y at dynamic boundary |
| N16 | Known logical ValueCodec / NodeValue | D/Y selected codec | D/Y selected codec | D/Y selected conversion; F Runtime codec conversion | D compatible codec column; F Runtime codec column; E logical row not a supported row shape | D/Y value projection; E ordinary child traversal | D/Y encoded projection |
| N17 | Native Optional wrappers | D wrapper with ordinary recursive content plan; E unresolved target; D/Y/F/E according to content eligibility | D transparent recursive content write; F existing backend and content fallback | D typed value conversion and source/target paths; Y dynamic content; E Optional root target update or unresolved construction | D/Y/F according to content column plan and typed target paths; E row or unsupported content | D typed reads/writes and ensure; Y dynamic suffix/descendants; E unresolved construction | D/Y/F according to content schema plan |

Mapper supports root create and property/element Optional conversion, including
recursive wrapper and content conversion. Assignable wrapper reuse retains
physical values, with Java null normalized to empty for an Optional target.
Object targets retain the wrapper. Assignable reuse checks declared container
and Optional content recursively, rejecting unchecked assignment that would
skip required child conversion. A compatible declared OneOf or ExternalNode
type is not a raw Object merely because its JSON shape is unknown.
Missing members are not assigned; explicit
null becomes empty for an Optional target. IGNORE skips logically empty
source values for automatic mutable property assignments, including native
Optional values stored in Object-typed identity assignments. SET retains
their physical representation. Constructors do not apply IGNORE. Null root input returns empty for an Optional create target;
an empty source converted to a primitive root uses the existing primitive
default. Source paths resolve through Optional owners without consuming an
extra path segment. Target paths also traverse present Optional owners;
EnsureMapping may materialize a concrete missing content type and rewrap it.
Root Optional **target** in-place updates remain unsupported; an Optional
source can update a mutable POJO/JOJO or a supported root Map/array target.
Empty source owners cause no update; absent source members do not overwrite
existing values even when the selected leaf conversion is not Optional.
Object-typed path owners can also hold native wrappers: guard their logical
null before reading or writing a mapped member. Automatic single-source object
mapping checks root logical presence once and reuses that proof for root
property access and dynamic enumeration. Nested owners still have independent
presence checks. Unknown structural conversion
subjects project native wrappers before identity reuse, container access or
Creator invocation, including nested Map/List members. An empty subject
produces null (or no root update), not a synthetic object. Explicit converters,
raw CAST and compatible Object results retain their physical-value contracts.
Optional-valued target properties are assigned as complete Java values, not
implicitly updated as inner containers. Explicit per-property container
policies on those targets are rejected. Conditional Map update policies test
logical null, including empty Optional values, in both direct and materialized
update plans. A raw CAST to Optional is a Java cast, including a null result,
not wrapper construction. Root self-selection uses the same built-in
conversion resolver as nested conversion. Unresolved target content requires
assignable reuse or an explicit converter. JDBC columns compose the existing content
read plan with Optional construction: SQL NULL maps to an empty outer
wrapper, and non-null values are wrapped to the declared depth. Primitive
wrappers use a typed getter and immediate wasNull without boxing. The
existing concrete-type, column projection, compute-input and row-target
restrictions still apply; Optional is not a row-result container. Navigator
reads use the same transparent owner projection for name/index selection and
typed find traversal. Raw Object and compatible wrapper results retain the
stored value; compatible ordinary typed results project the contents through
the same result projection rule. Get requires a statically assignable projected
type; Find additionally permits dynamic leaf casts. A terminal primitive
Optional can feed a primitive Get without boxing. Missing intermediate
wrappers (including wrappers stored in Object slots) select nothing, while a
selected empty wrapper remains a present match (null for an ordinary
reference result). Filters preserve this
presence distinction and use the existing OBNT suffix and descendant traversal.
Writes traverse present wrapped owners directly. Ensure creates missing
intermediate content and restores every declared wrapper layer through the
owning writable access. An empty root or read-only intermediate cannot be
replaced; unresolved writable construction is rejected. EnsurePutIfAbsent
treats empty wrappers as logical null, while ordinary writes and old-value
returns retain their declared Java assignment types. Dynamic Object slots
use their declared Object creation strategy rather than inferring erased
generic wrapper types. Validator projects nullable content before applying the
same schema; wrapper layers add neither schema depth nor instance path
segments. Empty wrappers are JSON null, not missing members. Typed contents
retain the existing codec, shape, reference and applicator plans. Wrapper
projection does not re-enter schema resource scope. Object-typed contents
project any remaining runtime wrapper layers once before the same logical
shape checks. Existing fallback and ValidationResult
restrictions are unchanged.

All D container entries assume compatible construction/access and safe generic
arguments. The child can independently be D, Y or F. Java arrays and Set
semantics differ by operation; container support is not a promise that every
collection implementation can be constructed or mutated. Invalid known generic
writes are errors rather than dynamic assumptions.

### 3.2 Semantic modifier × operation

| ID | Modifier / operation boundary | Binder R/W | Mapper C/U | JdbcMapper | Navigator | Validator |
| --- | --- | --- | --- | --- | --- | --- |
| M01 | NodeProperty name / aliases, property strategy | D selected binding names/access | D mapping properties under mapping contract | D column/target selection under JDBC contract | D/Y resolved access | D/Y JSON projection |
| M02 | NodeIgnore | D exclusion | D property resolution | D property resolution | D/Y resolved visibility | D/Y JSON projection |
| M03 | Creator | D read; — write | D mapping creator; — update | D row creator | — constructor selection outside ensure's own allocation rules | — |
| M04 | Known local codec, stable raw type | D selected metadata/raw operation | D compatible conversion, otherwise F/E | D compatible JDBC raw read; otherwise F/E | D/Y scalar projection | D/Y encoded projection |
| M05 | Multiple codec raw shapes / runtime-only codec selection | Y selected codec; Runtime metadata where needed | Y/F codec conversion; E known incompatible raw types | D if compatible codec selected, otherwise F/E | D selected default projection for supported scalar codec; no input-shape dispatch | D/Y default encoded projection; unsupported projection F/E |
| M06 | Explicit property codec format/pattern | D/Y selected codec; Runtime lookup when needed | — binding format not a Mapping rule; default codec conversion | D/F selected format; E known unsupported format | D/Y ordinary access or default codec projection; not the property binding format | D/Y supported property projection; F/E unsupported |
| M07 | Type-level OneOf | See B01-B08 | F target conversion when selected, E invalid declaration; D reuse/explicit conversion may precede it | — no dedicated polymorphic row/column dispatch | Y dynamic declared OneOf access; no subtype dispatch | D optional specialization of schema oneOf, otherwise D/Y generic predicate |
| M08 | Member/Creator OneOf override | See B01-B08 | — no dedicated member-level OneOf strategy; target type strategy still applies | — no dedicated member-level dispatch | — no member-level dispatch | — no dedicated member-level subtype specialization |
| M09 | Local ExternalNode adapter | See N14, X01-X03 | D/Y supported source/target operations; E immutable container creation | — | D/Y | D/Y |
| M10 | Runtime-only extension registration | Y/F only where runtime resolution is selected | Y/F at Runtime conversion | F Runtime codec column | Y dynamic node access | Y dynamic projection or F method |
| M11 | RegexEngine | — | — | — | D/Y generated predicates, F cached predicate if enabled | D/Y predicates, F method if enabled |

A dash on an annotation does not mean an operation rejects a Java class
bearing it, nor does it imply that the annotation's meaning is enforced.
For example, Mapper is not a polymorphic JSON binder. Verify the selected
mapping strategy rather than inferring support from Binder's annotation model.

## 4. Operation contracts and constraints

### CompiledBinder

Compiled unit: value read/write. Backend/format, includeNulls, exactNumbers,
allowUnknownProperties and allowNullProperties are selected by the annotation,
not inferred from an injected backend binder.
Both property read policies default to true. With allowUnknownProperties=false,
unknown POJO members (or JOJO members with dynamic reads disabled) fail binding;
known read-only members are ignored and enabled JOJO dynamic members are retained.
With allowNullProperties=false, explicit JSON null for a declared writable member
or Creator argument fails binding. Missing members, root null, array elements,
Map entries and JOJO dynamic members are unaffected. The checks apply recursively
in native, portable and runtime value reads; default generated reads omit them.
Read and write use ordinary typed plans, not two general JSON engines.
`TypeCompiler` constructs recursive `TypePlan` graphs for streaming reads and writes using the shared `TypeSystem`. `TypeNames` assigns helper names during compilation. Write capabilities are supplied as compile-time options; no backend operation object enters the type package. After recursive graphs are complete, `BindingCompiler` selects native read eligibility,
codec guard members, write helper eligibility and the streaming-only whole-root
write delegation boundary. Emitters render those decisions; backend cursor/output
selection and runtime feature guards remain realization details.

Known incompatible declared node kind, unsafe Map key or container generic,
inaccessible selected public-binding member, invalid Creator, or invalid
codec declaration results in E when analyzed by the normal compiler.
A known explicit codec may initialize Runtime metadata; unregistered formats
can fail during initialization or execution. See B01-B08 for current
OneOf exceptions to normal POJO eligibility. Unknown nodes delegate at
their own value boundary, not automatically at the document root.

Optional read plans resolve one native wrapper layer at a time. Explicit
JSON null produces an empty outer wrapper; a present value delegates to
its ordinary content plan and is wrapped directly. Missing POJO members
retain their initial value; missing Creator arguments retain the ordinary
Java default (null for an Optional reference). Primitive wrappers consume
non-null scalar values without boxing. Wrapper and native cursors use
their existing null and consumption contracts. Optional composes the ordinary
content plan, including type-level CURRENT OneOf, ValueCodec and local
ExternalNode reads. OneOf/codec declarations on the wrapper itself remain
unsupported. ExternalNode writes retain Runtime delegation; external reads
without a usable local adapter retain the ordinary Runtime boundary (non-null
external targets are not supported by Runtime streaming binding).
Optional writes use the ordinary recursive child plan. Java null and an empty
wrapper produce JSON null; nested wrappers are transparent. With
includeNulls=false, declared Optional members (including Map entries) are
omitted before emitting the name or separator when any wrapper layer is empty.
Root and array positions still emit null. Primitive wrappers write their
unboxed content directly. Existing Simple/Snake whole-root fallback and
Fastjson2 feature fallback remain unchanged. Object-typed properties and Map values, as well as JOJO dynamic members,
check logical emptiness before writing the name when includeNulls=false.
Statically non-Optional members retain the original null checks.

### CompiledMapper

Compiled unit: structural mapping with recursive child conversions.
Reference reuse, explicit mapper/compute selection, mapping policies and
typed target construction are its own contract. It is not a replacement for
NodeMapper. A declared Object source for root Map/JsonObject/JOJO
projection accepts a runtime Map; for array-like projection a runtime List.
This is not arbitrary Runtime POJO/container projection.

A dynamic strict scalar conversion is Y; a structural NodeMapper
conversion (including selected target OneOf) is F at that conversion.
A raw cast is a Java operation, not Runtime semantic conversion.
Scalar and codec leaf strategies (including selected codec declarations,
raw adaptation and Runtime delegation) are resolved by ConversionCompiler.
Emitters consume the leaf plans without selecting a codec or changing the
conversion boundary. Collection and structural plans also retain resolved
node kinds, local adapters, index access and target allocation choices.
MappingCompiler selects the root operation and ExternalNode null/shape guards. Ordinary mapper leaf helpers use NodeConfig.DEFAULT. Automatic root
ExternalNode/ValueCodec/JsonObject/OneOf updates, unsafe target generics, incompatible or
ambiguous converters, inaccessible members and unsupported structural plans
are E. No general whole-method mapper fallback exists.
See [CompiledMapper][mapperannotation] for reuse, create/update and shallow
projection details.

### CompiledJdbcMapper

Compiled unit: a row and its column reads. A prepared mapper resolves the
column layout from ResultSetMetaData once. Cursor methods consume rows;
prepared row mappers do not. Typed JDBC getters, enum String conversion,
raw getObject and driver typed getObject(Class) are planned column
strategies. Direct codec column reads also retain the resolved wire getter
strategy (including exact BigInteger conversion). The emitter only renders
that strategy and the selected codec invocation. Runtime codec conversion
via NodeMapper is F at the column.

Supported row targets are POJO/JOJO, record, supported Creator and
Map<String,Object>. Map rows use dynamic result metadata; Map mapping
rules and PRESENT_ONLY on Map are E. Updates, nested JDBC source paths,
unsupported structural column targets, invalid target paths and unsafe
types are E. Existing mutable target parents may be traversed but are not
automatically allocated. A general Runtime row mapper is not a fallback.
See [CompiledJdbcMapper][jdbcannotation].

### CompiledNavigator

Serialized input navigation: a Reader or InputStream first parameter
(including subtypes) selects streaming navigation automatically; String and
byte[] require the shared `@Input` parameter annotation to disambiguate from
ordinary nodes. Explicit `@Input` is also accepted for Reader and InputStream.
`InputPathCompiler` produces an independent `InputPathPlan`, and
`InputPathEmitter` generates direct Portable StreamingParser calls. Backend
(default AUTO) and format (default JSON) are resolved together only for input
methods; node-only interfaces never resolve them. JSON and YAML (SnakeYAML
event parser) use the same Portable path emission. Get directly streams Name,
nonnegative Index, String/int Param and non-root JSON Pointer. Null String keys
match no member. Numeric Pointer tokens select object keys or
array indexes according to the input shape; "-" is an object key, never an
array append during a read. Find accepts the root ($) as one terminal match,
including explicit null according to the target type. Find also accepts single-target JSON Pointer and returns List<T> (raw List is Object, wildcard element types are
rejected) and supports Name/nonnegative Index, object/array Wildcard, and
forward Slice with nonnegative bounds and positive step. Selectors compose
in encounter order; slice end is exclusive. All matched targets bind directly
using the shared TypeCompiler and PortableReadEmitter, including recursive
helpers and metadata.
The Binder R matrix applies to terminal reads (including Scalar, POJO/JOJO,
Creator, collections/maps/arrays, Optional, ValueCodec, OneOf and external
nodes). Terminal binding boundaries are restricted to selected subtrees;
selector fallback may materialize the document root. Optional targets distinguish a missing path (Java null) from
selected JSON null (empty Optional), preserving the node Get absence contract.
Unselected subtrees are skipped, not materialized. By default earlyTerminate=true:
stop when the query is decided, without `endDocument()` or a guarantee of validating
the unconsumed suffix. Direct streaming named selection uses the first occurrence,
including a missing descendant; within a multi-match traversal, each child is
consumed before proceeding to the next. earlyTerminate=false retains complete-document
consumption and `endDocument()`, without changing selection semantics.
Both modes close the parser without owning the input;
backend read-ahead means the caller's input position is not a resume boundary.
Missing or inapplicable traversal returns null; missing/null primitive results
fail. Find returns an empty list when no branch matches; selected null is
included using target binding semantics. Direct streaming Object Wildcard visits every member occurrence in input order,
without deduplicating names. Malformed or incompatible selected values may
fail immediately. Writes, Find dynamic selectors and
Get root-only paths are compile-time errors even with fallback enabled.
Find streams Name, nonnegative Index, Wildcard and forward Slice with
nonnegative bounds. The first Descendant, Union, Filter, negative Index or
other Slice is the local materialization boundary: readRaw consumes that
subtree and the existing Node Find compiler emits the remaining traversal.
Materialization requires fallback=true (default false); otherwise static selectors
fail compilation with an opt-in diagnostic. Get negative indexes use the same
local boundary; dynamic int indexes use it only when negative and fallback is
enabled; otherwise negative runtime arguments fail. A predicate referencing
the document root moves the boundary to the root to preserve its context.
Only compiled predicates are supported; runtime predicate fallback is not used.
Outer streaming selectors still skip unrelated subtrees. Selected nodes are
converted to the declared return or List element type using shared raw binding
conversion; Object
results are returned directly. This preserves Node result order and uses
raw OBNT duplicate-key semantics within the materialized subtree. Outside that
boundary, streaming named selection uses the first occurrence and wildcards
visit each original member. A root-level materialization boundary necessarily
materializes the document. There is no runtime path interpretation or Native
navigator. Unsupported terminal types follow the shared TypeCompiler diagnostics.
The node representation and modifier support matrices are unchanged.
D5 verifies static annotation processing across all seven backends and AUTO,
with differential runtime comparisons on unique-member documents and
malformed skipped-subtree / trailing-document regression tests. Streaming
method parameter names are internal to generated implementations; declared
names cannot shadow metadata or static type references.

Compiled unit: typed path access and find traversal. Get/put support
Name/Index/Param; find additionally supports wildcard, union, slice,
descendant and filter. Unknown nodes use Y rather than whole JsonPath
fallback. Get and ordinary Put parent lookup use value-only tolerant dynamic
selection via `NodeWalker.tryGetInObject/Array` without an Access holder:
a missing or inapplicable intermediate selector terminates lookup, without
swallowing accessor exceptions. Once a write parent is present, the final
structural write remains strict. Ensure probes intermediate values and uses
strict write access for materialization. Java null and empty Optional denote
structural absence; native JSON null is an existing scalar and cannot be
traversed or implicitly replaced.
Dynamic intermediate creation uses Runtime write metadata, including the
actual child type and writability, rather than assuming a Java Map/List.
NodeWalker provides strict and tolerant value reads. External child creation
uses the adapter's declared child type. Dynamic Ensure uses value-only
intermediate reads on the existing-container path.
A missing child enters a single slow continuation per consecutive dynamic run.
It resolves write metadata once per selector using one Access, reuses already-read
owners without invoking getters again, and creates and writes missing children.
Runtime Ensure retains its single-pass write-metadata traversal.
Known external child types use their native container factories; local
adapters remain direct calls. Known ordinary Java types still use resolved
constructors. Unsupported static access, invalid path/signature, impossible
write/ensure allocation and unsafe Map keys are E when detected. A find
selector inapplicable to a known shape can correctly select nothing.
Set supports wildcard/filter traversal, not index or slice selection; this
also applies to union alternatives and descendant selection. Known Set
index/slice Find steps compile to empty results; dynamic Find uses tolerant
read access. Descendant traversal still visits children of Set. Indexed
structural reads and writes remain strict.

Find traversal strategy and query-local Access requirements are selected in
FindCompiler. Dynamic descendants bind one reusable traversal frame per depth,
sharing the resolved shape between selection and traversal. A query-local
visitor implements both object and array callbacks and restores the parent
frame after recursion, avoiding a capturing callback allocation per visited
container. Name scans retain direct Map/List paths. Dynamic slices use bound indexed applicability instead
of inspecting Set or Optional representations in generated source. Local
ExternalNode adapters retain direct compiled calls. Find and filter distinguish
missing from present-null using direct adapter reads plus key membership or
array bounds, without adapter-specific Access callbacks. FilterCompiler selects
exact-class guards and typed regex
specialization; emitters render those decisions without reclassifying nodes.
These are compile-time plans, not generated runtime plan objects.

Unsupported filter predicate: F cached FilterExpr only with fallback=true
(default false). The enclosing traversal remains generated. Get/put and
unsupported traversal steps do not gain a fallback from the flag.
Examples: dynamic filter array literal or unsupported filter path selector.
RegexEngine selection is explicitly shared with fallback predicates and `format: regex` syntax validation. Syntax checks compile through the same engine without matching input; compile errors are format mismatches, while guard rejections and unexpected engine failures propagate. The ECMA-262 adapter uses the same existing escape whitelist for schema patterns and regex format values. `Regex.expression()` retains the original expression before dialect translation; scalar patterns and patternProperties lowering use it directly. Custom engines must implement this contract. Planned property maps retain declaration order for deterministic generation.

### CompiledValidator

Scalar checks (type, const/enum, string length, pattern, format, numeric
bounds and multipleOf) are lowered from the Registry's planned Evaluators,
not reinterpreted from keyword JSON. SchemaPlan remains the Runtime execution
plan and exposes shallow defensive evaluator arrays for compile-time consumers.
The shared Planner discovers references as it builds and binds the plan graph;
Registry accepts a per-resolution missing-document loader. The processor owns
only resource I/O and fallback source retention, not dialect, URI or subschema
discovery. On explicit JSON Pointer misses the shared Planner may plan an
unindexed object or boolean target without modifying published fragment maps.
The ordinary pending and published plan indexes also accept explicit pointer
keys, so the same binding lifecycle and cycle handling apply. Context comes
from the original recognized schema ancestors of a locally planned resource;
cross-resource pointer fallback, global-only fallback, new resource IDs and
newly discovered named anchors are unsupported.
This is a planning-only compatibility path, not a generated validation fallback.
The processor inspects published plans' original schema nodes for
explicit meta-schema/vocabulary declarations and their effective planned
vocabulary for format assertions; it does not walk raw schema trees.
Annotations (including unrecognized keywords planned as annotations)
are not assertions. Unknown active evaluator kinds fail closed. Lowering failures
are recorded at the actual unsupported evaluator or Java projection boundary.
Reference targets and applicator branches are consumed directly from the
bound Evaluators and child SchemaPlans, including dynamic scope selection.
Boolean representation-neutral references reuse completed compiled targets within
a binding, keyed by schema, Java projection and enclosing dynamic resource scope.
Repeated structural targets share emitted predicates; simple scalar targets remain
inline. Node predicates reuse caller scratch access, with separate raw-kind
variants. Throwing and typed-specialized paths retain their original lowering.
OneOf discriminator proofs use the same planned type, required, property
and enum constraints. No synthetic sibling or isolated oneOf schema is built.
Array and object constraints likewise lower planned evaluator parameters and
child plans, including normalized legacy tuples and dependencies. Static
POJO/JOJO, ExternalNode and property-codec projection remain compiler decisions.
Static cross-schema coverage is derived from planned evaluators along
same-instance applicator and bound static-reference edges and passed as
compile-time NONE/STATIC/ALL/DYNAMIC metadata rather than synthetic subschemas.
Object coverage additionally accepts anyOf/oneOf with identical coverage on
each successful branch, if/then/else when successful if + then and else
coverage agree, and coverage-neutral dependent schemas. Only coverage beyond
local unconditional property names needs to agree. The original assertions
are retained. For boolean methods under the default regex engine, a literal
unevaluatedProperties:false also accepts named coverage selected by local
deterministic if/then/else and dependentSchemas/dependencies guards. The proof
combines the coverage alternatives of a name across same-instance allOf and
static references. Unconditional names and matching unconditional patterns
dominate guarded coverage. The ordinary assertions still run; each conditionally
covered present name additionally requires at least one active coverage path.
These checks reuse dependent-schema lowering, not an evaluated-location set.
Admitted scalar selectors and assertions share the existing Streaming member
state; otherwise the object may need V04 compiled local materialization.
Conditional pattern coverage, unequal anyOf/oneOf coverage, non-false
unevaluated assertions and throwing diagnostics retain their original boundary.
Active reference cycles and unproved dynamic coverage remain fallback; array
coverage retains its original allOf/static-reference boundary.
Boolean dynamic Node methods lower pure required-based applicators to direct
presence predicates with one shape guard; boolean Streaming methods share
presence bits with sibling object checks and defer the predicate until object
end. Presence-only dependent schemas, dependent required checks, and forbidden
member names are supported as implications or negative presence predicates.
For the default regex engine, forbidden patterns in boolean Streaming predicates
record whether any name matches; no member value needs to be read. Custom regex
engines retain the existing conditional execution boundary. Node regex checks
retain their direct compiled name scans. Neither path assumes any property order.
Boolean Streaming predicates also admit named scalar member checks (type,
scalar const/enum, length and numeric constraints). Shared reads evaluate the
ordinary member assertion and record independent boolean results for the
conditional branches; missing members initially satisfy properties. A repeated
observed name replaces its previous conditional result, preserving the materialized
predicate's last-value semantics. When the checks only need container shape,
skip the container. Boolean object alternatives and guards can also keep
branch-local closed-property scopes and, under the default regex engine,
deferred named-member checks. Each closed scope records independently whether all observed names are covered;
coverage-only patterns use the default engine. Independent, side-effect-free
structural predicates on the same named member can recursively share one
consuming traversal. Object members preserve separate presence, closed-scope
and boolean results; array scopes preserve separate prefix/items results,
length bounds and contains counts. This also admits a compatible ordinary
structural assertion on the same member. A failed candidate does not prevent
the remaining candidates from consuming the value. No container nodes are
retained by this projection. Value regex, format, uniqueness, unresolved references and
other unproved predicates retain the previous deferred member boundary: keep
only the last observed value and invoke the compiled predicate lazily when the
enclosing logical branch is selected. Structural checks requiring the member
node use V04 at that member, with fallback enabled. Deferred oneOf stops after
a second success. Compatible conjunctive structural allOf plans keep their
direct consuming path. Under the default regex engine, boolean branch-local
properties, patternProperties and additionalProperties can share a recursive
value projection when their selected checks are side-effect-free. Each scope
retains its own name coverage, including all matching patterns; additional
properties are selected only outside that scope's own names and patterns.
Identical pattern expressions are matched once per name. Compatible intersecting
ordinary selectors use the same projection. Failing member names
are tracked lazily per branch scope so duplicate names replace earlier
results without retaining any member values. Ordinary assertions still fail
immediately. Unsupported competing selectors, branch-local propertyNames,
object counts, and checks that cannot be projected retain the existing
fallback boundary. Node methods and
throwing methods retain their original applicator emission.
A pure projection can follow a statically bound reference target (including
a statically specialized dynamic-reference context). The compiler binds
projection nodes by their independent check set before descending into child
values; recursive back edges reuse generated helpers. Same-instance cycles
are not admitted. These helpers return all verdicts after consuming one
complete value, even on failure, using a packed long for up to 64 checks
and a long array only for wider result sets. Distinct reference contexts
remain distinct checks, and repeated oneOf branches retain their multiplicity.
Competing recursive container candidates and adjacent reference assertions
can replace an otherwise materialized pure predicate. Compatible recursive
contains and positional item predicates share the same local candidate
projection without removing the ordinary contains short-circuit. Existing
single-result fail-fast reference helpers remain on their direct path.
For representation-neutral boolean validators under the default regex engine,
same-instance object assertions can exclude impossible anyOf/oneOf branches
before emission. Required names conflict with false named properties or
pattern-free closed property scopes only when the combined assertions require
an object. Pairwise contradictions also prove oneOf alternatives mutually
exclusive; the generated predicate then short-circuits on the first success
instead of counting matches. Overlapping alternatives retain exactly-one
counting, and coverage is proved independently before branch simplification.
The proof adds no runtime state or lookups. It does not select a Streaming
container branch before consumption: remaining competing structural assertions
use V04 at their planned boundary.
Coverage describes successful branches; their assertions remain intact. A literal
false property or pattern predicate cannot cover a present member on a successful
path, so its contribution to a static conditional coverage proof is empty. Local
additionalProperties/items boundaries are never expanded by projected coverage.
Coverage-only patterns without a local unmatched assertion are removed from
compiled predicates; this does not remove their semantic evaluated coverage.
Unproved cross-schema coverage at the root retains whole-method fallback. Both boolean and throwing Node and Streaming validators may delegate an independent nested subschema as described in V12. Mandatory format assertions continue to fall back.
Compiled string checks resolve each format validator once per emitted schema
binding and invoke it only when `strictFormat` is enabled.

Serialized input uses the same parameter rules as input Navigator. Only
methods that create a parser resolve a backend. A `StreamingParser` overload
operates on the caller's parser; matching serialized-input methods without
their own schema binding delegate to it. The processor groups compiled checks
by pending value before consuming it. Each successful step consumes exactly
one value. A terminal failure may leave the suffix unread. Successful calls
complete the document. Caller-owned sources stay open.

The shared `SchemaCompiler` produces `SchemaCheck` for both compiled modes.
For serialized input, `InputSchemaCompiler` selects direct consumption,
dispatch, and materialization boundaries, and owns the per-compilation reference
bindings. `InputPredicateCompiler` admits independent verdicts and builds
their recursive member, selector and positional projection graphs. The
`InputSchemaPlan`, `InputPredicatePlan` and `InputSelectorPlan` nodes describe
those decisions; they do not retain compiler configuration or graph-building
caches. Nodes are linked during compilation, then read by `InputSchemaEmitter`,
which owns the pending-value dispatch, scalar consumption and helper emission
context. `InputObjectEmitter` and `InputArrayEmitter` emit their respective
container traversals for both ordinary assertions and projected verdicts.
`InputPredicateEmitter` emits independent results, shared observations and
packed recursive projection helpers. All use the same emission context and the
shared node emitter where needed; recursive helpers fork the output scope while
retaining helper bindings and name allocation. Neither compiler generates Java
source or introduces a runtime execution layer.

| ID | Serialized input validation | Mode and boundary |
| --- | --- | --- |
| V01 | Type, scalar constraints and scalar literals | D/Y token dispatch, skip or one scalar read. Standalone scalar `const`/`enum` compare typed reads directly; numeric checks use exact reads. |
| V02 | Object member dispatch, counts, presence and name predicates | D/Y one pass over member occurrences. Required/dependency names and boolean object applicators share presence bits; forbidden patterns record a name-match flag under the default engine. Supported scalar member predicates share one scalar read and record branch results. |
| V03 | Array bounds, prefix and suffix | D/Y one pass with per-item child plans. |
| V04 | Repeated access to the same value, including deep equality, overlapping patterns and remaining applicators | E by default. With fallback enabled, read that value once and run D/Y compiled node checks. Parent traversal resumes at the next sibling. |
| V05 | Runtime-only semantics or aggregated errors | F whole document with fallback enabled, otherwise E, except V12. |
| V06 | Invalid input type or misplaced `@Input` | E regardless of fallback. |
| V07 | Bound references | D/Y inline acyclic targets for same-instance composition. Repeated standalone structural targets and recursive edges use shared boolean helpers that consume one pending value and forward strictFormat. Pure competing reference checks share complete-consumption projection helpers with independent packed verdicts; reject reachable compiled reference cycles without instance descent before selecting direct or deferred emission. |
| V08 | Standalone anyOf / oneOf | Y select a unique candidate by token shape. Object contradictions may prune impossible alternatives or prove oneOf mutually exclusive. Overlapping scalar candidates use the compiled predicate on one scalar read. Competing container candidates use V04, except admitted object predicates (V09) and pure recursive reference projections (V07). |
| V09 | Compatible allOf branches, object presence, closed scopes and named-member applicators | D/Y combine compatible checks in one pass or evaluate the complete scalar predicate. Boolean alternatives and guards retain independent local coverage and member predicates; compatible pure structural member predicates recursively share one traversal, including branch-local named, pattern and additional selectors. Ordinary value assertions retain per-occurrence checks; speculative predicates keep independent last-value member verdicts. F materialize only a needed structural member, or use V04 for unproved selectors and unsupported object scopes. |
| V10 | Proven evaluated coverage, including nested references, allOf, equal-coverage object applicators and guarded object names | D/Y compose named and positional child checks. Boolean literal unevaluatedProperties:false may admit guarded names using dependent-schema predicates; complex branches use V04. Preserve each scope's additionalProperties/items boundary. Coverage-only patterns do not compete for a value: named checks with statically known applicability and single remaining value assertions consume directly. For competing value assertions, Y select applicable checks and F read only the selected member with fallback enabled. |
| V11 | contains and adjacent unevaluatedItems | D/Y count token/scalar matches and check the remaining suffix using the existing compiled predicates. Pure recursive contains and positional predicates can share one consuming projection (V07). F read one candidate if container matching needs its node; competing contains counts and unproved sibling coverage retain their larger boundaries. |
| V12 | Dynamic evaluated coverage inside a boolean or throwing method | With fallback enabled and a single binding, F evaluate the complete local subschema using its cached registry plan. Throwing validation can recover diagnostics on failure by reevaluating the same node at its enclosing instance path. Outer coverage is never inferred from this predicate. For cross-resource dynamic references, cache the original outer-to-inner resource scope and restore it only on local evaluation. Aggregated diagnostics and unproved root coverage use V05. |

Fallback eligibility is decided from the finalized reachable consuming plan,
not from provisional child plans replaced by a projection.
The input contract assumes unique member names for node equivalence.
`InputValidatorProcessorTest` checks these boundaries in generated source
and in executions of the generated validators.
`OfficialStreamingTest` validates every required official case in all three
supported drafts through the Simple JSON backend using boolean document methods.
It compiles without fallback first and retries groups whose compilation requires
fallback. `StreamingValidatorBackendTest` exercises direct and hybrid
execution boundaries across all six JSON adapters, including explicitly direct
bindings and fallback-enabled bindings. These conformance tests do not infer
pure-streaming coverage from the success of a fallback-enabled call.

Compiled unit for node runtime delegation: a complete validation method. Java projection is an
optimization of a schema predicate; dynamic Nodes access does not imply F.
`SchemaValue` selects Java execution projections from `CompiledNodeKind`;
its numeric and direct collection eligibility checks are not a second OBNT
classification. `Collection` is not itself an OBNT array representation;
its declared type does not guarantee the runtime value is an array node. Direct array,
List and Set item types use `TypeSystem.readElementType`. Specialized UUID
and URI format predicates require the selected built-in default codec, and
must not bypass local external adapter selection.
Schema oneOf is an exactly-one-match assertion, not Java @OneOf dispatch.
A Java subtype mapping can optimize the predicate only if the schema
justifies it; otherwise evaluate the generic compiled branch count.

Except for the explicit V12 coverage boundary, if any child or inherited schema binding cannot compile completely, delegate the entire method to SchemaPlan with fallback=true; otherwise E.
ValidationResult always delegates and requires fallback=true.
SchemaMethodCompiler resolves CONSTANT, COMPILED or RUNTIME before emission.
SchemaEmitter receives complete check trees only. V12 is an explicit planned check whose subplan is cached by SchemaFallbackEmitter; there is no speculative runtime delegation during emission.
Invalid signature, schema resource, binding or schema-analysis errors
remain E. The original schema resources must be available for F.
See [CompiledValidator reference](compiled-validator.md) for exact keyword
coverage and the tested official fallback allowlist.

### Dynamic schema model projection (internal)

The dynamic compiler's `codegen` package plans Java representations from the
bound SchemaPlan, then emits a model, validation-preserving reader and typed CompiledValidator
in one compilation unit. The original schema is the only source of assertions;
model planning never dispatches or accepts a schema branch. This is an internal
validation experiment, not a public schema-to-Java or customizable binding API.

- A declared property must have a proven non-null presence contract and a
  safely inferred representation. Prefer POJO when all observed names are
  represented by declared fields; otherwise use JOJO, storing nullable or
  unproved members dynamically. No generated Optional fields
  or bare Object-typed declared fields. Null values at roots and list elements
  use the same nullable typed plan; a dynamic member retains physical presence.
- Conditional, negative and schema-dependency assertions do not establish
  unconditional shape or closure. Analyze them as observers: retain known
  scalar fields and unaffected structured members. Schema-valued unevaluated
  constraints and independently observed structured children retain raw OBNT.
- Unconditional same-instance constraints merge at each named member and array
  item: allOf intersects representation possibilities, anyOf/oneOf unions them.
  Compatible branches share ordinary POJO/JOJO models rather than dispatching
  or introducing union wrappers. Heterogeneous types, unanalysed structured
  patterns and positional arrays retain their local raw boundary. Merged
  child scopes containing unevaluated* retain physical membership because a
  delegated local subplan cannot use another scope's absence projection.
- Unknown root/item types, whole-value equality and unresolved dynamic
  reference scopes retain raw OBNT.
  Static references reuse model graph nodes; anonymous generic array cycles
  retain a raw edge. Neither raw members nor typed validator-internal fallback
  are counted as full document replay.
- An open object may omit unobserved keys if every same-instance assertion,
  including alternatives, negation, conditions, dependencies and references,
  is insensitive to those keys. Retain named observations; cardinality,
  pattern/name checks, nontrivial additionalProperties, unevaluatedProperties
  and whole-value assertions prevent elision. A provably impossible named
  member triggers replay if present. Elision is reader-only metadata, not
  generated model state.
- A closed object with multiple declared members and just one optional,
  unconstrained named member may retain a POJO and replay the original
  document if that member occurs. Explicit heterogeneous or nullable types
  and required members retain dynamic representation. This sparse-object
  heuristic does not prove that replay is rare; benchmarks require direct
  reads for every valid fixture. Generated readers distinguish the planned
  guard from ordinary binding failures, and the official suite reports
  planned and unexpected valid replays separately.
- Reads must preserve observed JSON shape and exact numeric values without binding
  coercion. String and byte-array entry points replay the original document
  on projection failure. Reader and InputStream retain raw validation because
  a consumed non-replayable input cannot be recovered. No validation assertion
  is skipped, including for a null root.
- The standalone official model suite checks raw equivalence and replay
  accounting; real-schema benchmarks separately measure validation-only and
  parse-plus-validation, with compilation and fixture setup outside timing.

## 5. Interaction matrix

The rows below override ordinary composition. They identify the specific
interaction, current mode, and delegation unit. They are not an optimization
backlog. D/Y/F changes require an explicit decision.

### 5.1 OneOf binding

| ID | Combination | Current mode and boundary |
| --- | --- | --- |
| B01 | CURRENT + JSON Type + all candidate raw shapes known | D dispatch; recurse into normal read plan per subtype; native cursor when all subtypes are eligible |
| B02 | CURRENT + JSON Type + unknown raw shape (including dynamic codec/external shape) | F entire OneOf value |
| B03 | CURRENT + discriminatorKey + accessible ordinary POJO/record, resolvable Creator, no conflicting discriminator property | D dispatch on all backends; normal subtype-content plan after selection, native cursor when all subtypes are eligible |
| B04 | B03 + complex/recursive POJO, collection, codec, nested CURRENT or unknown child after discriminator | D/Y/F per normal child plan; no separate subtype restriction |
| B05 | B03 + discriminator not first | D raw-prefix loop; Y raw buffering; D scalar/selected codec replay; F complex property conversion via NodeMapper; F explicit member/Creator OneOf via Runtime member metadata |
| B06 | CURRENT + key + JOJO, ineligible Creator/access, writable discriminator name/alias, non-String discriminator Creator argument | F entire OneOf value under current key preflight |
| B07 | CURRENT + discriminatorPath | F entire OneOf value |
| B08 | PARENT property in ordinary POJO/JOJO | F containing object read, not just property; write has its own subtype plan |
| B09 | Selected subtype write | D statically emitted actual-class branch when eligible; F cached PojoInfo write for eligible visible noncompiled POJO, otherwise F value write |
| B10 | Unmapped actual write class | F ordinary Runtime value write; read mapping is not a write whitelist |

B03/B05: the discriminator-first path allocates no prefix buffer. Generic
prefix conversion preserves the declared target Type. Selected direct
ValueCodecs decode buffered raw values through `ValueInfo.rawToValue`;
values after the discriminator may use `streamParser`. Runtime key
dispatch has the same raw-prefix/streaming-suffix boundary. Streaming
codecs should return equivalent logical values in both directions of
this read optimization; the prefix is not replayed as original tokens.
A streaming decoder with different raw-decoder semantics may therefore
observe discriminator order. Complex prefix conversion can use different
metadata visibility from the compiled suffix; no implicit local registry
propagation. A String Creator discriminator can
be bound directly today; ordinary property/alias binding and non-String
Creator cases are B06.

The selected subtype's class-level OneOf or direct PARENT property is invalid,
not B06. The Binder validator also rejects empty cases, self-cases,
unassignable candidates, simultaneous key/path, non-POJO key cases,
empty when lists, duplicate when values/known raw shapes, invalid
ROOT/PARENT scopes, and conflicting Creator annotations/codec selection.
The current validation applies to encountered declarations, not arbitrary
Runtime-only nested types.

B09 has a conservative preflight over candidate visibility, property access,
object strategy, ignore annotations and nested graph compatibility.
Some mapped constant String properties can be inlined. This eligibility
differs from ordinary POJO compilation; do not extend it without reviewing
the contract. A visible subtype lacking a direct plan can still use a
cached Runtime writer.

### 5.2 Other composition boundaries

| ID | Combination | Current mode and boundary |
| --- | --- | --- |
| X01 | ExternalNode + known local child type | Binder read and supported Mapper/Navigator/Validator operations recurse with the selected adapter where the type remains known |
| X02 | Local ExternalNode / Codec + Object-typed child or general Runtime conversion | Y/F with Runtime metadata; local registration not implicitly inherited |
| X03 | ExternalNode + Binder write | F Runtime serialization, even if local adapter was sufficient for read |
| X04 | Known logical codec + container encoding + ordinary path traversal | E direct traversal into portable value; inapplicable find selections can be empty |
| X05 | Known logical codec + schema constraints on raw representation | D/Y supported projection; unsupported projection F/E whole method |
| X06 | OneOf target + Mapper create/nested conversion | F value conversion when valid OneOf strategy selected, E invalid declaration; explicit mapper/reuse precedence may bypass it |
| X07 | OneOf + Mapper member override / JDBC polymorphic target | Mapper uses ordinary declared-type conversion (D reuse for assignable Object); JDBC column uses driver typed getObject (Y), interface row without creator E. No dedicated member or JDBC subtype dispatch. |
| X08 | ExternalNode + descendant find | D/Y homogeneous local child type; E heterogeneous local traversal |
| X09 | ExternalNode + deep JSON equality in Validator (container const/enum, uniqueItems) | F/E whole method |
| X10 | Schema oneOf + known Java CURRENT key candidates | D typed specialization if available; D/Y generic branch count; F/E if complete predicate cannot compile |
| X11 | Schema unevaluatedProperties/items + cross-schema evaluated-location state | F/E whole method, except supported statically provable/local coverage and the local boundary V12 |
| X12 | Schema dynamic/recursive refs + unresolved scope, adjacent assertions or specialization limit | F/E whole method; supported references use D helper calls |
| X13 | Schema custom vocabularies / unsupported active dialect assertions | F/E whole method |
| X14 | Inherited schema bindings + unsupported child check | F/E whole method |
| X15 | Supported parent + recursive typed child (POJO, containers, Optional, Creator, CURRENT OneOf) | Compose ordinary child plan; no special compiler per permutation. Optional changes the representation, not child selection or Creator/codec eligibility. Explicit B/X boundaries override this rule. |
| X16 | Local codecs with multiple raw shapes + Navigator/Validator projection | Navigator supported scalar predicate uses selected default codec (D); Validator projects selected default raw shape (D/Y). Neither selects an input format by JSON token. |
| X17 | Explicit property codec + Navigator/Mapper property access | Navigator get returns stored value; predicates honor explicit property codec (D/Y), while ordinary Mapper conversion still uses the default codec. Validator supports explicit property format. |
| X18 | Runtime-only registered concrete class not statically recognized as an extension | Typed Binder/Mapper/Navigator continue ordinary declared POJO plans (D); Object/runtime boundaries see registered codec (Y/F). JDBC custom typed column uses driver (Y). Validator dynamic projection uses Runtime metadata (Y); typed static projection follows compile-time facts. A service-discovered Runtime-only ExternalNode follows the same visibility rule; the typed plan does not consult the Runtime registry. |

For X13, `@CompiledValidator.defaultDialect` defaults to Draft 2020-12
and is used for resource discovery, planning and generated runtime fallback.
The Dynamic Compiler forwards the same option to the annotation.
An explicit document `$schema` or inherited subschema dialect takes
precedence; custom vocabulary handling and fallback eligibility are unchanged.
The schema annotations reside in the schema artifact (unchanged package).

For X15, support is operation-specific: e.g. JDBC is not a recursive
JSON mapping engine; an immutable target cannot be updated; a Validator
child F promotes to method F. The rule is not permission to ignore these
constraints. Unknown rows are audit work, not feature work. X07/X18 have explicit boundary probes in CompiledSemanticsBoundaryTest; their new test results must be confirmed in CI. X16/X17 scalar format behavior is covered by the merged CompiledSemanticsCodecTest. Other raw shapes and patterns retain their operation-specific constraints.

## 6. Binder backend realization (separate axis)

`PortableReadEmitter` in `processor.streaming` owns recursive `Implementation.PORTABLE` reads: scalar/enum, POJO/JOJO/Creator, arrays/collections/maps, Optional, ExternalNode, codecs, raw/runtime values and OneOf. It consumes the shared `TypePlan` and emits only the common `StreamingParser` contract, including prepared `NameMatcher` dispatch for declared properties, and ordinary `nextName()` for dynamic maps and keyed OneOf discriminator scans. A keyed OneOf must retain every preceding member name for prefix replay, so matching then materializing those names is unnecessary. Both Runtime and Portable use the single `StreamingParser.createNameMatcher(names, aliases)` factory; Runtime extracts declared names/aliases only on a cache miss, and creator/discriminator matchers pass null aliases when their names are already flattened. Portable matchers are created through this factory and cached once per generated instance and plan, with a local reference per traversal. `StreamingMetadataEmitter` registers codec and Runtime OneOf metadata, and `TypeReadSupport` shares Creator construction and buffered OneOf replay with Native reads. Binding retains Native cursor selection and backend realization. Jackson `NATIVE_FIRST` retains prepared-name wrapper reads, and Fastjson2 retains wrapper-native container/packed-name reads; these are Native optimizations, not distinct Portable implementations. The semantic matrix is independent of native parser/generator choices.
`PortableWriteEmitter` in `processor.streaming` owns recursive Portable writes through `StreamingGenerator`, including scalar/enum, POJO/JOJO, arrays/collections/maps, Optional, selected codecs, OneOf and Runtime value delegation. It also serves Gson in `NATIVE_FIRST`. Prepared `CompiledName` fields and codec/OneOf metadata are shared streaming metadata, not Native-only capabilities. Portable direct writes share a compact String-member helper with the appropriate null/separator policy. Lists use indexed traversal for `RandomAccess` and iterator traversal otherwise; Sets use iterator traversal. Native write output strategies and Simple/Snake `NATIVE_FIRST` fallback boundaries are unchanged. Native write operations are not instantiated for Portable emission; Jackson and Fastjson2 implementations live alongside their Native read strategies. Simple/Snake retain the concrete generator signature for legacy `NATIVE_FIRST` wrappers, while `Implementation.PORTABLE` uses only `StreamingGenerator`.

`BackendDescriptor` provides backend adapter metadata independently of Compiled features. `BindingBackendPlan` selects Binding-specific Native/Portable read/write strategies and binder initialization.
Binding planning queries operation capabilities (native output, buffered
output, optimized name matching) rather than concrete backend identities.
Both OneOf dispatch forms are common compiled semantics, independent of the backend; only the cursor instructions differ.
This preserves the existing realization boundaries below.
Backend capability can lower a supported binding plan's execution mode but
must not redefine the declaration contract. Do not duplicate B/X rows
for each backend.

Current overrides to the semantic matrix:

| Boundary | Binding backend realization |
| --- | --- |
| JSON Type OneOf | All seven backends compile dispatch where B01 applies |
| CURRENT key OneOf | All seven backends compile dispatch where B03-B05 apply |
| Local ExternalNode read | Jackson2/3 and Fastjson2: native scalar and structural traversal with the statically selected adapter when the child plan is eligible; otherwise portable traversal |
| Known ValueCodec read | Jackson2/3 and Fastjson2: native raw scalar/Map/List with compatible initialized codec metadata; specialized built-in instructions where identity guards pass; otherwise normal read fallback |
| Java array write | Native JSON backends direct; Simple/Snake delegate |
| Simple/Snake streaming writer | F root with includeNulls=false (non-codec root), or graph not fully concrete and without adapted descendants; see WriteEmitter graph checks |
| Fastjson2 write | F whole write if native writer features disallow raw-name fast path |

JSON AUTO selection occurs at compile time: Jackson3, Jackson2, Gson,
Fastjson2, JSON-P, Simple; YAML uses Snake. Other native traversal,
name-matching, cursor handoff and output optimizations are implementation
details to audit separately. Their presence is not proof of D semantic
execution; their absence is not a semantic gap.

## 7. Change and verification contract

See [Compiled Semantics Test Inventory](compiled-semantics-tests.md) for
representative test coverage and remaining audit gaps.

For each processor change affecting shared concepts or execution modes:

1. Identify the relevant N/M/B/X rows and operation. Specify the old and
   proposed mode, delegation unit, metadata visibility and reason. If a
   combination is not covered, first determine whether ordinary composition
   suffices or a new interaction row is necessary.
2. Update the matrix in the same PR as a changed boundary. A D -> Y/F,
   Y -> F, or accepted -> E change must be explicitly justified; potential
   performance regressions require approval under [AGENTS.md](../../AGENTS.md).
   Do not upgrade a cell merely because a generator now emits some code.
3. Test the declared behavior and the execution boundary. For D, assert
   the typed/direct path; for Y, assert generated control flow and the
   intended dynamic primitive; for F, assert the exact delegation unit
   and preserved compiled siblings/ancestors where promised; for E, assert
   the diagnostic. Compare semantic outcomes to Runtime where the same
   operation contract and registrations apply.
4. Test composition by representative nested/recursive fixtures and each
   exception row, rather than a Cartesian product of all annotations.
   Add separate backend fixtures only when backend realization differs.
5. Prefer optimizing a generic plan strategy from F to Y to D over
   specializing a new concept pair. A remaining documented F is acceptable.
   No optimization may reimplement general Runtime semantic state merely
   to change a matrix label.

### Enforcement roadmap

The following is required direction, not machinery already implemented:

- Consolidate duplicated shared classification/validation at the shared
  processor layer where contracts match. Do not build a universal IR.
- Make semantic execution decisions explicit in operation plans. Move
  implicit emitter-only delegation decisions into planning, or expose
  backend realization decisions separately. Existing mixed decisions
  remain visible until migrated.
- Provide an opt-in compile-time report of method, semantic location,
  row/boundary, mode, delegation unit and reason from actual plans and
  backend realization. No generated runtime instrumentation.
- Add a shared test inventory of declared matrix cases and expected modes.
  Reject unrecorded mode changes and stale fallback allowances in CI.
  Keep the Markdown matrix a readable contract; do not rely on manually
  maintained claims as the only verification.

The current implementation has source-generation assertions and execution
tests, plus the Validator official fallback allowlist, but no uniform
cross-API plan report or matrix CI gate. Until those exist, review must
check actual generated code and explicitly disclose unverified cases.
Completeness means every in-scope operation has a deliberate, inspectable
mode and defined composition boundary, not that every cell becomes D.

## Source ownership index

| Area | Implementation |
| --- | --- |
| Shared model | [CompilationContext][context], [TypeSystem][types], [CompiledMetadata][metadata], [PropertyResolver][properties], [NodeAccessResolver][access] |
| Shared type plans | [TypeCompiler][typecompiler], [TypePlan][typeplan], [OneOfEmitter][oneof-emitter] |
| Shared streaming emission | [PortableReadEmitter][portable-read], [PortableWriteEmitter][portable-write], [StreamingMetadataEmitter][streaming-metadata], [TypeReadSupport][type-read-support], [TypeWriteSupport][type-write-support] |
| Binding | [BindingCompiler][binding], [ReadEmitter][read], [BindingHelperEmitter][bindinghelper], [WriteEmitter][write] |
| Backend resolution and Binding realization | [BackendResolver][backendresolver], [BackendCatalog][backends], [BackendDescriptor][backenddescriptor], [BindingBackendPlan][bindingbackendplan], [ReadOperations][readops], [NativeWriteOperations][writeops] |
| Mapping | [ConverterResolver][converter], [ConversionCompiler][conversion], [ConversionEmitter][conversionemitter], [MappingCompiler][mapping] |
| JDBC | [JdbcCompiler][jdbc], [JdbcEmitter][jdbcemitter] |
| Navigating | [NavigatorMethodAnalyzer][navanalyzer], [PathCompiler][pathcompiler], [FindCompiler][find], [FilterCompiler][filter], [FindEmitter][findemitter] |
| Validating | [SchemaCompiler][schema], [SchemaMethodGenerator][schemamethod], [SchemaCheck][schemacheck], [SchemaEmitter][schemaemitter] |

[context]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/CompilationContext.java
[types]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/type/TypeSystem.java
[metadata]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/discovery/CompiledMetadata.java
[properties]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/property/PropertyResolver.java
[access]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/access/NodeAccessResolver.java
[typecompiler]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/type/TypeCompiler.java
[typeplan]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/type/TypePlan.java
[portable-read]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/streaming/PortableReadEmitter.java
[portable-write]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/streaming/PortableWriteEmitter.java
[type-write-support]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/streaming/TypeWriteSupport.java
[streaming-metadata]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/streaming/StreamingMetadataEmitter.java
[type-read-support]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/streaming/TypeReadSupport.java
[oneof-emitter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/type/OneOfEmitter.java
[binding]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BindingCompiler.java
[read]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/ReadEmitter.java
[bindinghelper]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BindingHelperEmitter.java
[write]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/WriteEmitter.java
[readops]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/ReadOperations.java
[writeops]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/NativeWriteOperations.java
[backendresolver]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/backend/BackendResolver.java
[backenddescriptor]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/backend/BackendDescriptor.java
[bindingbackendplan]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/binding/BindingBackendPlan.java
[backends]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/backend/BackendCatalog.java
[converter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConverterResolver.java
[conversion]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConversionCompiler.java
[conversionemitter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/ConversionEmitter.java
[mapping]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/MappingCompiler.java
[mapperannotation]: ../../sjf4j-core/src/main/java/org/sjf4j/annotation/mapping/CompiledMapper.java
[jdbc]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/jdbc/JdbcCompiler.java
[jdbcemitter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/mapping/jdbc/JdbcEmitter.java
[jdbcannotation]: ../../sjf4j-core/src/main/java/org/sjf4j/annotation/mapping/jdbc/CompiledJdbcMapper.java
[navanalyzer]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/path/NavigatorMethodAnalyzer.java
[pathcompiler]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/path/PathCompiler.java
[find]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FindCompiler.java
[filter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FilterCompiler.java
[findemitter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/path/FindEmitter.java
[navannotation]: ../../sjf4j-core/src/main/java/org/sjf4j/annotation/path/CompiledNavigator.java
[schema]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaCompiler.java
[schemamethod]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaMethodGenerator.java
[schemacheck]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaCheck.java
[schemaemitter]: ../../sjf4j-processor/src/main/java/org/sjf4j/processor/schema/SchemaEmitter.java
