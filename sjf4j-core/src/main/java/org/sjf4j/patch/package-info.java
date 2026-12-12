/**
 * JSON Patch models plus diff and apply utilities for OBNT documents.
 *
 * <p>{@link Patches#diff(Object, Object)} creates a JSON Patch document.
 * {@link JsonPatch} applies RFC 6902 operations in order and can replace the
 * document root. Always use the returned root. {@link JsonPatch#validate()}
 * checks target-independent structure, not target mutability, member existence
 * or execution success. Application is not transactional; earlier writes may
 * survive later failures. {@link JsonPatch#copyApply(Object)} isolates supported
 * target and payload representations according to the ordinary deep-copy contract.
 *
 * <p>JSON-level operations use OBNT semantics, but writes also require the
 * capabilities of the physical representation. Record components and other
 * read-only properties cannot be replaced in place; mutable descendants can be
 * edited. Fixed-size arrays cannot be resized in place, and sets do not support
 * positional edits. Backend-native trees follow their adapters' mutation contracts:
 * a payload bound from ordinary JSON is not automatically converted to the
 * adapter's physical child type. Supply an accepted native value (or explicitly
 * convert the payload) before applying a write.
 *
 * <p>{@link Patches#merge(Object, Object)} implements RFC 7396, where null
 * object members remove keys and arrays replace values. In contrast,
 * {@link Patches#mergeIndexed(Object, Object, boolean, boolean)} merges existing
 * containers by key or index, never replaces the root, and uses array nulls as
 * skip/truncate instructions.
 *
 * <p>{@link OperationRegistry} supports custom operation names, with optional
 * target-independent validation. Existing names cannot be registered again.
 */
package org.sjf4j.patch;
