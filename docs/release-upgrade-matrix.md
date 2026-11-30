# SQLite upgrade matrix and release acceptance

Updated: 2026-11-30

The currently verified entry points are the four frozen profiles below. They are
identified by source commit and fixture, not by a release number. The candidate
publication record supplies a pinned target; it does not retroactively name these
historical source releases. `0.1.0-mvp` in the root
Gradle build is an artifact version; it does not identify a unique database layout.
The prepared [schema-v1-rc.1 dossier](releases/schema-v1-rc.1.md) now names a specific
target commit and original CI distributions with these four bounded profiles. It
does not create named source releases; target publication is performed separately
by the bounded prerelease workflow linked from the dossier.
No named release-to-release upgrade is yet certified. [ADR-030](adr/ADR-030-sqlite-schema-baseline.md)
now defines persisted SQLite baseline `1`, legacy `0` adoption and opening paths.
The [canonical inventory](sqlite-schema-inventory.md) now pins the full runtime
catalog and the exact delta from generated SQLDelight declarations.
The [SQLDelight verifier](sqlite-migration-verification.md) now consumes an immutable
empty declared-schema `1.db`; it complements the populated runtime profiles below.
[ADR-031](adr/ADR-031-numbered-sqlite-migrations.md) adds numbered dispatch with one
transaction for all pending steps, data, guards and marker. Its 33 persistence tests
use synthetic higher versions, including DELETE/WAL process termination and commit
contention; they do not certify a real version-2 release. Production stays at `1`.

The target is the exact checkout running acceptance. Retain its commit SHA, clean
working-tree status and test reports with any release evidence. A passing run does
not establish support for every database made by the source revision: each row is
limited to its pinned schema, synthetic history and exercised behavior. Full source
SHAs and resource hashes are in
[HistoricalSchema](../test/src/test/kotlin/sotaos/test/migration/HistoricalFixture.kt).

## Verified direct upgrades

All four rows begin at `user_version = 0` and open directly through the current
`SqlDelightStore` to baseline `1`; no intermediate release or replay of historical
commands is used. `SchemaVersionMigrationTest` also drives each through CLI `init`.

| Source revision / profile | Historical state | Required preserved behavior | Acceptance classes |
|---|---|---|---|
| `ece3ad1` / `durable-p09` | Frozen declared DDL; unsigned journal, credential lockout, consent and unbound Decision | Original rows/cursors, unsigned history, lockout; one unattributed credential baseline; legacy Decision cannot execute | `HistoricalMigrationTest`, `HistoricalMigrationBehaviorTest` |
| `3c1a4aa` / `knowledge-versions` | Frozen declared DDL; Knowledge lineage, revoked credential and delegation | Original versions, revoked state and operator audit; no fabricated Mission snapshot or parent mandate | `HistoricalMigrationTest`, `HistoricalMigrationBehaviorTest` |
| `3c1a4aa` / `runtime-signed` | Captured runtime, 50 guards, 27 rows; retired keys, receipts, exact-record approvals and peer lifecycle | Exact signed history/receipts; approved import and retry; unknown/revoked history and revoked peer remain denied | `RuntimeSchemaMigrationTest`, `RuntimeSignedMigrationTest` |
| `3c1a4aa` / `runtime-p10` | Captured runtime, 50 guards, 68 rows; completed signed exit, pending unsigned exit, retained obligations and unrelated Core | Archive bytes, signatures and terms; governed idempotent resumption/fulfillment; unrelated Core preserved | `P10HistoryMigrationTest`, `P10ResumeMigrationTest`, `P10ObligationMigrationTest` |

`OpeningRetryMigrationTest` additionally exercises **each row at three opening
boundaries** below: twelve separately named cases. The existing seven classes contain
20 tests, some of which cover more than one profile. Profile construction and vector
checks remain hash-pinned; see [fixture provenance](../test/src/test/resources/migrations/README.md).
Four `SchemaVersionMigrationTest` cases reject negative and newer markers without
changing file bytes via both direct opening and CLI `init`, then upgrade legacy history.

## Failure and retry contract

| Boundary | Verified result and retry requirement |
|---|---|
| After successful Decision snapshot-column DDL, before its guard is installed | Construction throws; the new column remains, every original row and historical guard remains intact, integrity/FKs pass. A new driver retries successfully, including the previously unfinished guard installation |
| After successful credential-baseline statement, before later signing-key setup | Construction throws; the completed audit matches uninterrupted migration. Retry adds no duplicate baseline and fabricates no operator attribution |
| Before the completion marker is written, after all compatibility steps | Construction throws and `user_version` remains `0`; retry completes at `1` without changing the resulting rows or guards |
| Credential-baseline insert rejected by a SQLite trigger (`durable-p09`) | Construction throws, original rows remain, no baseline is inserted; removing the injected trigger permits exactly one baseline |
| Approved signed import receipt insertion rejected (`runtime-signed`) | Event, journal and checkpoint writes roll back; removing the fault permits the independently approved import |
| P10 archive insert, termination Event or obligation audit rejected (`runtime-p10`) | All pre-call rows remain; restart/retry adds each transition once under its existing actor, digest and authority checks |

For the first two boundaries, a test-only driver throws **after** the real SQLite
statement succeeds; the third throws **before** writing the version marker. All
three leave legacy version `0` until retry succeeds. The test closes that driver, checks the on-disk state and opens
a new driver. The retried store's complete rows, table/column/FK shape and trigger
definitions must equal an uninterrupted upgrade of the same profile, including
after three further reopens. This verifies partial-progress recovery; it is not a
process-kill, disk-full, filesystem-corruption or power-loss simulation.

Original columns are compared as raw SQLite values, including JSON strings,
timestamps, IDs and journal positions. Existing receipts remain local verification
evidence; neither upgrade nor fixture restoration authorizes transferring them to
another node. Detailed behavioral assertions and schema-comparison limits are in
[migration acceptance](persistence-migrations.md).

## Run and retain evidence

From the repository root with JDK 21:

```bash
git rev-parse HEAD
git status --short
./gradlew :persistence:check :test:migrationAcceptance :test:detekt --continue --console=plain
```

The focused task runs all 51 tests in `sotaos.test.migration` using classpath fixtures
and temporary SQLite files. Two recovery cases launch a bounded disposable JVM with
the same tested classes and SQLite driver. The suite needs no Git history, Node, running node or production
database. Its independent HTML report is
`test/build/reports/tests/migrationAcceptance/index.html`; XML results are under
`test/build/test-results/migrationAcceptance/`. Confirm zero failures/errors/skips
and all twelve profile/boundary cases before recording this matrix as passing.
Gradle may reuse unchanged results; use `--rerun-tasks` when fresh execution is
required for a release evidence bundle.

Four of the cases are [stopped-node restore rehearsals](node-backup-recovery.md):
runtime-signed/runtime-P10 × DELETE/WAL. They verify a consistent snapshot and exact
restored history, current signature admission and idempotent P10 continuation. These
are recovery of the same synthetic logical node, not authorization to clone trust
receipts into a new node or certification of live-writer backups.
Two additional `CrashedWalRecoveryTest` cases halt a child JVM after committed P10
export/completion, demonstrate loss from copying only the main file, and restore all
committed WAL state through SQLite before verifying history and idempotent continuation.

The same tests remain in ordinary `./gradlew build` and GitHub CI. The focused task
does not replace the full build, other compatibility tests, CLI smoke or rehearsals
required for a release. CI now retains the distributions, exact commit/tree, JUnit
reports and artifact/file hashes in a [build-evidence bundle](release-evidence.md)
after all checks and smoke steps pass. Retention is 30 days; archive evidence before
expiry when selecting a release. Local collection alone does not prove a fresh build.

## Unverified paths and next implementation

| Path or condition | Current status / evidence needed |
|---|---|
| Named release → named release | Prepared schema-v1-rc.1 pins target c8c286b, original distributions, retained CI/source evidence and the four profile rows. USB backup verification is recorded and target publication uses the bounded prerelease workflow. Open: establish each named source profile and test its exact source-to-target path; no downgrade is certified |
| Versioned `.sqm` migration chain | Frozen `1.db`, checksum protection, real SQLDelight verification and isolated numbered-migration canary implemented. Transactional dispatcher and 33 exception/process-recovery tests implemented under ADR-031. Next: a real domain-motivated schema change and declared release upgrade paths |
| Unknown version or non-SOTA layout | Markers other than `0`/`1`, missing core tables and an empty versioned catalog now fail before schema writes; byte preservation tested. This is not full validation of arbitrary malformed databases that contain the required table names |
| Current database → older binary (downgrade) | Unverified. Additive retry is not a downgrade contract. Recovery planning must use a stopped-node backup and matching binary/configuration; restored state needs separate acceptance |
| Abrupt process death, disk exhaustion, every intermediate statement | ADR-031 tests child-JVM halt at seven numbered-upgrade boundaries and after commit in DELETE/WAL modes. Two P10 recovery cases additionally restore committed uncheckpointed WAL after process halt. Disk exhaustion, power loss, corruption and every-statement coverage remain unverified |
| Additional historical states or production-scale data | Open: capture immutable profiles and exercise their semantics, size and recovery constraints independently |

The canonical version-one inventory now reconciles the exact generated/runtime delta
in acceptance tests. SQLDelight verification now has an immutable input and a tested
positive/negative canary. Numbered dispatch now has transaction/retry and runtime-guard
ordering coverage under ADR-031. Next is acceptance of an actual release migration; direct
placement of the conditional guards in `.sq` failed with the configured generator.
The persisted baseline and opening inventory are
implemented under ADR-030; do not infer compatibility from the Gradle artifact version.
The populated legacy compatibility sequence still is not globally atomic, and pre-ADR-030 binaries
cannot enforce the new version boundary retroactively.
