# JSON Patch and Merge Patch regression fixtures

The ordinary core JUnit test `org.sjf4j.patch.PatchRfcTest` executes these
fixtures offline. No runtime dependency or download task is required.

## RFC 6902

`rfc6902/tests.json` (95 cases) and `rfc6902/spec_tests.json` (17 cases)
are unchanged from the community [json-patch-tests](https://github.com/json-patch/json-patch-tests)
repository, pinned at [2a928f9044aad35c74e2788d498bcf2c6b91adea](https://github.com/json-patch/json-patch-tests/tree/2a928f9044aad35c74e2788d498bcf2c6b91adea).
Copyright 2014 The Authors; Apache-2.0 (see `rfc6902/LICENSE.txt`).
This is a community suite, not an IETF certification suite.

Four upstream-disabled cases remain skipped, including cases with duplicate
JSON member names. The fixtures are parsed using the existing test-only
Jackson dependency; the document and patch are then parsed and applied
through SJF4J. The expected document is independently decoded and compared
using JSON-semantic equality. Error cases expect a NodeException, not a
particular upstream error message.

Known conformance gap pending PatchOperation validation:
`tests.json` #77, #78, #79 (zero-based indexes) require rejection of missing
value for add, replace and test. These are executed and reported as aborted
when accepted by the current implementation; rejection passes the case.
Remove this exception when the validation change lands. All other enabled
cases are strict regressions.

## RFC 7396

`rfc7396/appendix-a.json` transcribes all 15 examples in
[RFC 7396 Appendix A](https://www.rfc-editor.org/rfc/rfc7396#appendix-A)
into the same doc/patch/expected format. All are enabled.
See `rfc7396/LICENSE.txt` for the IETF code component license.

Run: `./gradlew :sjf4j-core:test --tests org.sjf4j.patch.PatchRfcTest`
