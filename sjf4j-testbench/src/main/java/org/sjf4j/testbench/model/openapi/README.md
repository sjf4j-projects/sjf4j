# OpenAPI 3.1 handwritten experiment — P0/P1

Source: [pinned OpenAPI schema](https://github.com/sjf4j-projects/sjf4j/blob/main/sjf4j-testbench/src/jmh/resources/schema/realworld/openapi/schema.json), id https://spec.openapis.org/oas/3.1/schema/2022-10-07.
Creek's TestModel / PolyBase is the design reference, not a generator dependency.

## Schema-to-POJO mapping

| Schema location | Java representation | Validation |
| --- | --- | --- |
| root object | `OpenApiDocument` | `instanceof` |
| root `openapi` | `Object` | String + version pattern |
| root `info` | `Info` | required; direct typed dispatch |
| `info.title/version` | `Object` | required String |
| `info.summary/description/termsOfService` | `Object` | optional String |
| `info.contact` | `Contact` | optional object |
| `info.license` | `License` | optional object |
| `contact.name/url/email` | `Object` | optional String |
| `license.name` | `Object` | required String |
| `license.identifier/url` | `Object` | optional String; mutually exclusive |
| OpenAPI specification extensions | inherited `ExtensibleObject.extensions` | keys must start with `x-` |
| not-yet-modeled root children | `Object` | P0 root type checks only |

`Object` is intentional at scalar/union boundaries: the reader preserves invalid JSON types
and explicit null, while a local `Missing.VALUE` sentinel preserves absence. Child object
schemas are materialized as concrete Java classes and validated with `instanceof`.
`ExtensibleObject` shares the common extension-property layout only; validators still dispatch on the
concrete `Info`, `Contact` and `License` types. No NodeWalker, reflection, or generic node
traversal is used in the handwritten path.

P0/P1 tests derive an oracle from the pinned OpenAPI schema, retaining the complete Info,
Contact and License definitions while simplifying only unrelated root children. The
20 pinned instances and targeted invalid cases are compared against that oracle.

URI/email formats remain annotations under the current validation configuration; P1
enforces the declared JSON types and the License `dependentSchemas` rule. Do not
benchmark this partial validator against full-schema validators.

Next: model Server, ServerVariable and Tag, then typed arrays/maps and polymorphic branches.
