# Ansible Meta (full corpus)

Unmodified schema and corpus from [jsonschema-benchmark](https://github.com/sourcemeta-research/jsonschema-benchmark/tree/4e25ddef8a72527defc24eb939af0e2b5f362023/schemas/ansible-meta) (333 instances).

`AnsibleMetaSchemaBenchmark` compares validation-only operations on prebuilt instances (manual POJO, manual and Compiled on the same typed JOJO, raw Map Compiled/Runtime, NetworkNT and Corvus) separately from the `bytes_*` operations, which include parsing/binding and validation. `bytes_corvus` uses Corvus's direct byte validator and `bytes_networknt` parses a fresh Jackson tree for NetworkNT. These two paths validate original JSON; they do not construct a typed application model. One operation processes the entire corpus.

The schema-derived `AnsibleMetaTypedModel` uses typed declared fields and JOJO dynamic members to retain open properties and unconstrained `cloud_platforms`. The typed validator is compiled with fallback disabled. Benchmark setup verifies every fixture against the original schema and checks JSON round-trip preservation. The manual model is the original Jackson-based projection, with explicit-null rejection on constrained fields.

The `jojo_isValid_manual` and `pojo_isValid_compiled` methods validate the exact same prebuilt JOJO instances. Setup checks both against all 333 fixtures and positive/negative projected probes. This isolates validator code from differences in object representation and binding.

The valid corpus contains no explicit nulls. The typed pipeline is not a substitute for validating arbitrary raw JSON: a constrained declared field bound to physical Java null is interpreted as missing, so an explicit JSON null can be lost. Untrusted input requiring original-document semantics should use raw or streaming validation. The typed pipeline measures binding plus validation of the resulting Java model. Streaming allows fallback.

Run manually with the JMH jar:

```sh
java -jar sjf4j-testbench/build/libs/*-jmh.jar 'AnsibleMetaSchemaBenchmark\..*$' -f 3 -wi 5 -i 5 -w 1s -r 1s -t 1 -foe true -prof gc
```
