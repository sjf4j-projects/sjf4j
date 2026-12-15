# Jackson at benchmark

Separate end-to-end Jackson comparison. The cross-backend suite remains
[Streaming Navigator](streaming-navigator-benchmark.md).

Both Jackson 2 and 3 receive identical String documents from the streaming
fixture (10/100/1024 KiB, selected users at head/tail). JSON Pointer and
JSONPath expressions, mappers and generated instances are prepared before
timing. Scalar returns String; POJO returns the same User record.

- Native Jackson: readTree(input).at(precompiledPointer).textValue() (Jackson 2) or
  stringValue() (Jackson 3) for scalars, and
  treeToValue(selected, User.class).
- Streaming Navigator: fullScan=true and default fullScan=false separately.

Jackson at alone on a prebuilt JsonNode is not an end-to-end competitor.
Native Jackson and full scan materialize/consume the root; early completion
has different suffix semantics. Both Streaming modes select the first named
member, whereas Jackson's tree may retain the last; fixtures have unique
members. Trial setup asserts
equal selected outputs. Quick is diagnostic; raw JMH JSON and allocation
metrics are stored with runner metadata. No performance baseline claimed.
