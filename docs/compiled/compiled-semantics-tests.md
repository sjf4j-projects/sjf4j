# Compiled Semantics Test Inventory

Companion to [Compiled Semantics](compiled-semantics.md). This inventory links
matrix rows to representative existing and new tests. It is not a claim of
exhaustive cross-product coverage or a substitute for running the tests.

Use the processor's existing NavigatorTestCompiler for generated-source
assertions and execution with the generated implementation. Use testbench for
existing multi-backend, JDBC-driver, Runtime comparison and official Schema
fixtures. Do not duplicate a specialized test merely to place it in a common
directory.

## Shared baseline

[SemanticsModels][models] and [CompiledSemanticsTest][baseline] share a Row
model across Binder, Mapper, JdbcMapper, Navigator and Validator. Envelope
composes a typed POJO, typed List, Object, JSON Type OneOf and path-based OneOf.
The test asserts generated direct access, dynamic access and explicit
delegation, then executes the same model through each operation. It also checks
that invalid static navigation and unsupported JDBC row shapes are rejected.

[CompiledSemanticsCodecTest][codec] probes multiple raw shapes and explicit
property codec format across Binder, Mapper, Navigator and Validator.
The expected operation-specific behavior is asserted in both source and
execution. Local registration is not installed globally. The initial baseline passed Java CI in PR #518.

[CompiledSemanticsBoundaryTest][boundary] adds probes for JAJO, unknown-shape
OneOf, nearest-POJO PARENT delegation, member-level Mapper and JDBC polymorphic
boundaries, and Runtime-only codec registration. The non-Binding boundary probes are supplemented by the Runtime-only
ExternalNode and ignored-property Validator cases.

## Packaged execution contract gate

The normal Java CI runs [ci-compiled-contract.sh](../../scripts/ci-compiled-contract.sh)
after the build. It compiles a small shared fixture with the actual core,
schema and processor JARs and runs the generated implementations in a fresh
JVM with only core, schema and fixture classes/resources (Simple backend).
No processor, Dynamic Compiler or third-party JSON backend is on the runtime
classpath. Both direct reference validation and whole-method fallback load
and validate a root schema with a relative external reference.

Each representative positive case checks an execution outcome and specific
generated-source evidence for D, Y or F, with separate interfaces to avoid
confusing evidence from neighboring methods. Negative cases must fail with
the expected diagnostics and no implementation files. CI prints an
API/row/mode/boundary report; any mismatch fails the build. In particular the
Navigator checks distinguish compiled typed filters, generated descendant
traversal and explicit predicate-only fallback. The existing processor
and testbench suites remain authoritative for specialized boundaries,
backend realization and the official Validator fallback allowlist.

This is a representative fixture gate, not an exhaustive matrix or an
opt-in report from every operation plan. It intentionally adds no
production reporting framework or runtime instrumentation.

## Coverage index

P = processor generated-code / diagnostic tests (some also execute the generated
implementation); T = testbench semantic tests. Names refer to test classes in
the respective module. Existing targeted tests retain their current location.

| Matrix rows | P | T | Remaining scope |
| --- | --- | --- | --- |
| N01-N02 | CompiledSemanticsTest, CompiledMapperEnumCodegenTest | JdbcTypedGetterTest | Additional per-operation scalar edges use existing suites |
| N03, M03 | CompiledBinderRecordTest, CompiledBinderNodeCreatorTest, CompiledMapperSharedHelperTest | JdbcMappingCreatorTest | Creator contract differences remain operation-specific |
| N04-N07 | CompiledBinderObntTest, CompiledNativeObntReadTest, CompiledValidatorContractProcessorTest | MapperJojoPathTest, MapperArrayTest, CompiledObntCodecTest | Native and Portable plain containers and JOJO declared/dynamic members across Jackson2/3 and Fastjson2, owned input sources; verify all representation/operation cells, not only successful projections |
| N08 | CompiledSemanticsBoundaryTest | MapperArrayTest, MixedModelCompiledComparisonTest | Binder error and Validator execution probe added |
| N09-N12 | CompiledSemanticsTest, CompiledBinderArrayWriteTest, CompiledFindBoundaryTest, CompiledMapperDynamicPolicyTest | MapperArrayTest, JdbcResultMappingTest | Generic read/write and unsupported implementation constraints are not exhaustively enumerated |
| N13 | CompiledSemanticsTest, NavigatorOperationsIntegrationTest, CompiledMapperDynamicPolicyTest, CompiledValidatorNullPolicyTest | DynamicCompiledComparisonTest | Unknown typed external case also N15 |
| N14-N15, M09, X01-X03, X08-X09 | CompiledBinderExternalReadTest, CompiledExternalTargetGenerationTest, CompiledExternalNodeGenerationTest, CompiledValidatorExternalNodeProcessorTest | MapperExternalNodeTest, ExternalNodeCompiledComparisonTest | Audit explicit local write fallback and heterogeneous descendant error separately |
| N16, M04-M06, X04-X05, X16-X17 | CompiledSemanticsCodecTest, CompiledValueCodecDiscoveryTest, CompiledValueCodecReviewTest, CompiledMapperValueCodecTest, CompiledRegistryConsumersTest, CompiledFilterExtensionsGenerationTest | JdbcDirectCodecTest, JdbcTemporalCodecTest, CompiledValidatorRegistryCodecTest | Map/List codec conversion, atomic path rejection and schema projection covered; explicit patterns not exhaustively covered |
| N17, X15 | CompiledBinderOptionalReadTest, CompiledBinderOptionalWriteTest, CompiledOptionalTypesTest, CompiledOptionalReadTest, CompiledOptionalWriteTest, CompiledMapperOptionalTest, CompiledValidatorOptionalTest | OptionalBackendTest, JdbcOptionalTest, MapperOneOfTest | Mapper recursive conversion, physical presence, Navigator read/write/ensure and Validator content projection covered; Binder read/write composition and native cursor/output paths (including CompiledJacksonNativeReadTest (Jackson 2/3, all four owned input types, ordered-prefix misses, aliases, duplicate and unknown members), CompiledFastjson2NativeReadTest (including colliding unknown names, malformed hybrid arrays, native arrays and maps, raw OBNT graphs, built-in UUID/temporal codecs and alternate codec shape fallback), CompiledFastjson2EnumReadTest (exact enum names, including trailing NUL), and CompiledBinderConformanceTest portable cases); direct Runtime/Compiled read parity for missing/explicit-null POJO and Creator members and typed read-back of both null inclusion policies; dynamic member omission covered; direct codec, type-level CURRENT OneOf and local ExternalNode read / registered ExternalNode write composition covered by Binder Optional and ExternalRead fixtures; compile errors for wrapper-level OneOf/codec annotations, wildcard read targets and unsupported type-level OneOf scopes, plus the ordinary external Runtime read rejection, covered; performance audit pending |
| M01-M02 | CompiledBinderNamingTest, CompiledBinderPropertyStrategyTest, CompiledValidatorOneOfProcessorTest, CompiledOneOfDiagnosticsTest, CompiledSemanticsBoundaryTest | JdbcColumnNamingTest, CompiledFilterPojoAccessTest | Shared ignored-property probe spans all five APIs; naming and alias policies remain operation-specific |
| M07-M08, X06-X07 | CompiledSemanticsBoundaryTest, CompiledSemanticsTest, CompiledOneOfDiagnosticsTest, CompiledOneOfJsonTypeTest | MapperOneOfTest, CompiledCreatorOneOfTest | Mapper dispatch validates malformed declarations; assignable reuse bypasses dispatch; X07 member reuse and JDBC boundaries covered |
| M10, X02, X18 | CompiledSemanticsBoundaryTest, CompiledValueCodecDiscoveryTest, CompiledMapperValueCodecTest, RegistryDiscoveryTest | — | Runtime-only codec and service-discovered external adapter probes distinguish statically resolved access from Object-boundary dispatch |
| M11 | CompiledFilterExtensionsGenerationTest, CompiledValidatorRegexEngineProcessorTest | CompiledRegexEngineTest, CompiledValidatorRegexEngineTest | Engine selection and fallback tested separately from node metadata |
| B01 | CompiledOneOfJsonTypeTest, CompiledSemanticsTest | CompiledCreatorOneOfTest | Seven-backend dispatch; Jackson2/3 and Fastjson2 native-cursor generation checked |
| B02 | CompiledSemanticsBoundaryTest, CompiledOneOfDiagnosticsTest | CompiledOneOfFallbackTest (adjacent fallback cases) | Unknown local codec raw-shape delegation probe added |
| B03-B05 | CompiledOneOfComplexPrefixTest, CompiledOneOfDiagnosticsTest | CompiledOneOfOrderedReadTest, CompiledOneOfBoundaryTest | All seven backends: recursive subtypes, discriminator order/escaping and duplicate handling, direct streaming codec raw-prefix/streaming-suffix contract and nulls; Jackson2/3 and Fastjson2 additionally check native cursor, alternate codec guard and Creator local collisions |
| B06-B08 | CompiledSemanticsBoundaryTest, CompiledSemanticsTest (path), CompiledOneOfDiagnosticsTest | CompiledOneOfBoundaryTest, CompiledOneOfFallbackTest | Key writable-discriminator, merged alias conflicts and PARENT subtree delegation probes; other ineligible key shapes retain specialized tests |
| B09-B10 | CompiledOneOfWriteTest | CompiledOneOfWriteTest | Compare generated, cached PojoInfo and unmapped Runtime branches |
| X10 | CompiledValidatorOneOfProcessorTest, CompiledOneOfDiagnosticsTest | CompiledValidatorOneOfTest, CompiledValidatorOneOfGetterTest | Schema exactly-one-match is independent of binding OneOf; malformed Java hints cannot specialize it |
| X11-X14 | CompiledValidatorRemainingKeywordsProcessorTest, CompiledValidatorContractProcessorTest, CompiledValidatorApplicatorProcessorTest, CompiledValidatorExternalSchemasTest, SchemaPlanningResourceLoaderTest, SchemaCompilerTest | CompiledValidatorStaticAllOfCoverageTest, OfficialCompiledTest | Official fallback allowlist remains the exact schema group inventory; default dialect direct/fallback parity, external resources, and explicit $schema precedence |
| X15 | CompiledSemanticsTest, CompiledOneOfComplexPrefixTest, CompiledMapperSharedHelperTest | MapperNestedAutoTest, CompiledOneOfFallbackTest, MapperOneOfTest | Optional/container/OneOf recursive mapping and assignable reuse covered; Binding-specific delegation remains separate |

The remaining scope column is an audit backlog, not a list of optimizations.
A test of an adjacent representation is not evidence for the untested cell.
The current source-level assertions are deliberately tied to semantic execution
boundaries (direct access, dynamic primitive, semantic delegation) rather than
generated helper names wherever possible.

## Running

```shell
./gradlew :sjf4j-processor:test --tests '*CompiledSemantics*'
./gradlew :sjf4j-processor:test :sjf4j-testbench:test
```

Run the official compiled schema suite for schema-specific matrix changes.
The baseline does not alter production code, introduce a new test framework,
or enforce a machine-readable matrix. The non-Binding final review focuses on concrete semantic boundaries and
existing generated-code assertions, not exhaustive permutation tests. The new
probes require CI confirmation. Binding final review adds Creator naming and OneOf streaming codec
boundary probes; the packaged execution contract gate checks representative mode changes in CI.
An exhaustive plan-based report remains separate work.

[models]: ../../sjf4j-processor/src/test/java/org/sjf4j/processor/SemanticsModels.java
[baseline]: ../../sjf4j-processor/src/test/java/org/sjf4j/processor/CompiledSemanticsTest.java
[codec]: ../../sjf4j-processor/src/test/java/org/sjf4j/processor/CompiledSemanticsCodecTest.java
[boundary]: ../../sjf4j-processor/src/test/java/org/sjf4j/processor/CompiledSemanticsBoundaryTest.java
