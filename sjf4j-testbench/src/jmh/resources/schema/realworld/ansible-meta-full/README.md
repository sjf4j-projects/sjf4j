# Ansible Meta (full corpus)

Unmodified schema and corpus from [jsonschema-benchmark](https://github.com/sourcemeta-research/jsonschema-benchmark/tree/4e25ddef8a72527defc24eb939af0e2b5f362023/schemas/ansible-meta) (333 instances).

`AnsibleMetaSchemaBenchmark` compares validation-only operations on prebuilt instances (manual POJO, raw Map Compiled/Runtime, NetworkNT and Corvus) separately from the `bytes_*` operations, which include parsing/binding and validation. `bytes_corvus` uses Corvus's direct byte validator and `bytes_networknt` parses a fresh Jackson tree for NetworkNT. These two paths validate original JSON; they do not construct a typed application model. One operation processes the entire corpus.

The hand-written POJO benchmark uses the original Jackson model and a separate manual validator. Ordinary Runtime and Compiled validation of declared POJO members uses the same JSON-null semantics as raw JSON; a null field is not silently treated as missing. The corpus contains no explicit nulls, but omitted optional fields can still collapse into Java null during binding, so this manual POJO path is not used as a substitute for original-document validation.

Schema-to-model generation is measured separately by `SchemaModelBenchmark`, which exercises the experimental dynamic-compiler reader and validator. Streaming continues to validate the original input.

Run manually with the JMH jar:

```sh
java -jar sjf4j-testbench/build/libs/*-jmh.jar 'AnsibleMetaSchemaBenchmark\..*$' -f 3 -wi 5 -i 5 -w 1s -r 1s -t 1 -foe true -prof gc
```
