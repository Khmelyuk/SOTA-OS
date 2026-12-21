# Decision Knowledge provenance (local candidate)

The optional link records the exact local Knowledge ID/version and its ordinary
P07 validation Event alongside the existing Decision. Actor, time and Mission
come from the Decision. Validation was true at selection; later revisions or
deprecation never rewrite that link. Old Decisions remain unlinked.

Use goes through the existing independently authorized local Decision service
and an explicit rights check. Knowledge must be currently validated, match the
mandate domain and any mission restriction, and match the persisted validation
Event snapshot. Decision and provenance commit together. Knowledge is not a
mandate, and earlier execution rules remain unchanged. Deprecation rules for
already queued actions, signed-P07 input, sync, and GUI are outside this change.

The target is schema 2, with a numbered `1.sqm`, no backfill, and immutable
local link. The released rc.2 remains a schema-1 executable. Use a verified
SQLite backup and a separate copy for migration, never the only active file.
The prototype exposes `demo learning --db PATH` for a disposable local database;
it is a synthetic demonstration, not a general read/write interface.
