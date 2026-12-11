# JSON Patch and Merge Patch regression fixtures

The ordinary testbench JUnit test `org.sjf4j.testbench.patch.PatchRfcTest` executes these
fixtures offline. No runtime dependency or download task is required.

## RFC 6902

`rfc6902/tests.json` (95 cases) and `rfc6902/spec_tests.json` (17 cases)
are unchanged from the community [json-patch-tests](https://github.com/json-patch/json-patch-tests)
repository, pinned at [2a928f9044aad35c74e2788d498bcf2c6b91adea](https://github.com/json-patch/json-patch-tests/tree/2a928f9044aad35c74e2788d498bcf2c6b91adea).
Copyright 2014 The Authors; Apache-2.0 (see `rfc6902/LICENSE.txt`).
This is a community suite, not an IETF certification suite.

All 112 cases are executed, including the four upstream-disabled cases:
scalar root replacement, whole-document test (expected original document),
and two duplicate-op documents. The original fixture files are unchanged.
The fixture reader preserves the original patch JSON text, so duplicate
members reach SJF4J intact; duplicate-op cases must fail during parsing.
Other error cases must fail during parsing or application. Each successful
case exercises both apply and copyApply and checks source isolation.

## RFC 7396

`rfc7396/appendix-a.json` transcribes all 15 examples in
[RFC 7396 Appendix A](https://www.rfc-editor.org/rfc/rfc7396#appendix-A)
into the same doc/patch/expected format. All are enabled.
See `rfc7396/LICENSE.txt` for the IETF code component license.

## Run and debug

JUnit: `./gradlew :sjf4j-testbench:test --tests org.sjf4j.testbench.patch.PatchRfcTest`

Run `org.sjf4j.testbench.patch.PatchRfcMain` from the IDE with the testbench
test runtime classpath. With no arguments it runs all files. Optional program
arguments are `[file.json [caseIndex]]`, using zero-based fixture indexes.

Examples:

- `tests.json`: community cases only
- `tests.json 77`: one missing-value case
- `spec_tests.json 14`: RFC 6902 escape ordering case
- `appendix-a.json 14`: final RFC 7396 example

JUnit and the standalone main share one runner. Both print per-file and
total pass, fail, error and skip counts, including non-passing case details.
The ordinary Gradle test task forwards this suite's output to CI.
Unexpected failures fail the JUnit test or standalone run.
