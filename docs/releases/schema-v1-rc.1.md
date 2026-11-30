# Schema v1 release candidate — schema-v1-rc.1

Prepared: 2026-11-30. The original JSON descriptor preserves its **PREPARED** snapshot
and is not rewritten on publication. The [GitHub prerelease](https://github.com/Khmelyuk/SOTA-OS/releases/tag/schema-v1-rc.1)
is the publication-status reference; prerelease publication is not production deployment
approval or acceptance of ADR-032. The candidate name
identifies the exact commit and original CI artifacts below. Do not move this name to
a later build: use a new candidate record. The documentation commit containing this
record is intentionally newer than the candidate binary.

## Identity and retained evidence

| Item | Pinned value |
|---|---|
| Candidate | `schema-v1-rc.1` |
| Source commit | `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b` |
| Source tree | `0ecf9c0c8c9bf28ea96efc85b81db51802e0b071` |
| Runtime / schema | JDK 21, local SQLite CLI node / schema **1** |
| Distribution filenames | `api-0.1.0-mvp.zip` and `api-0.1.0-mvp.tar`; filename alone does not identify this candidate |
| CI | [46500961530, attempt 1](https://github.com/Khmelyuk/SOTA-OS/actions/runs/46500961530), final conclusion **success** |
| Evidence artifact | `15419401316`, `release-evidence-c8c286bea1bdee72149ca7ee44a4e2b89b480d2b-1` |
| Raw manifest SHA-256 | `2949cafe67633d5afbc9090f89f061a34fb0d6ef29e611311caaeb6ab7b312d6` |
| Downloaded evidence ZIP SHA-256 | `9555bdd896277472bea226e893c9f80bdc52b3ea81d12e1f5fe9be77f1e915f2` |
| GitHub artifact expiry | 2026-12-30T20:04:54Z; local retained copy is independent of this expiry |

The [machine-readable candidate record](schema-v1-rc.1.json) includes both distribution
hashes/sizes, the source TAR hash, four full source commits and fixture hashes, report
mapping, recovery-document hash, and local evidence-file hashes. These are identifiers
and recorded results, not cryptographic signatures or a grant of authority.

On the preparation host, `.release-archives/schema-v1-rc.1/` retains the original
downloaded evidence ZIP, extracted bundle, `git archive` source TAR and extracted
source, original CI job log, run/artifact metadata, candidate record, verification
result, and the local distribution smoke script/probe/result. Its top-level
`SHA256SUMS` binds the retained assets; the bundle has its own checksum index.
This directory is excluded from Git and is outside Gradle `build` directories.
A second copy on the TRANSCEND USB drive was verified on 2026-11-30: all 581 files
and 74,681,264 data bytes matched, including the pinned bundle and 21 provenance
files. The [backup record](schema-v1-rc.1-backup.json) preserves that completed read-only
check; the drive was disconnected when publication preparation started. This is
separate-media retention, not immutable storage or a guarantee of future media health.
Keep both copies out of cleanup operations and retain the USB copy separately. No keys, live database or deployment
configuration are included. The small candidate record remains versioned in Git.

## Accepted evidence and bounded compatibility

The downloaded bundle was checked with the manifest pin retained from the successful
CI job, and with the exact exported source. All **489 ordinary JUnit tests**, **120
bundle files**, and **21 provenance files** matched. The **51 migration/recovery
tests are a subset of the 489**, not extra tests. CI also passed 32 Node tool tests,
four CLI smoke steps and the two-node Core Loop/signed-exit rehearsal. The retained
job log supplies evidence for those steps outside the JUnit count.

Both original ZIP and TAR distributions were extracted to disposable directories.
Their 19 files matched in content and permissions. On Linux/JDK 21.0.13.1, each
passed `help`, fresh `init`, repeated opening, SQLite integrity/FK checks and the
schema-1 catalog (38 tables, two explicit indexes, 51 triggers). Each rejected a
synthetic version-2 marker without changing database bytes. The scripts and result
are retained with their hashes; no binary was rebuilt or relabeled.

| Supported source profile | Source revision | Target and evidence scope |
|---|---|---|
| `durable-p09` | `ece3ad113fef41be69e632117304e28bfca02708` | Pinned legacy-0 fixture directly to this candidate's schema 1; preserved unsigned history/lockout; no fabricated Decision terms |
| `knowledge-versions` | `3c1a4aa1d20cf77179e3c37580ddd682b329d018` | Pinned legacy-0 fixture directly to schema 1; preserved versions, revocations and audit |
| `runtime-signed` | `3c1a4aa1d20cf77179e3c37580ddd682b329d018` | Pinned legacy-0 fixture directly to schema 1; exact signed history/receipts, governed admission and denials |
| `runtime-p10` | `3c1a4aa1d20cf77179e3c37580ddd682b329d018` | Pinned legacy-0 fixture directly to schema 1; frozen archives, retained duties, pending exit resumption and unrelated Core |

These rows certify only the frozen synthetic profiles and exercised behavior in the
[upgrade matrix](../release-upgrade-matrix.md), not all databases from those revisions.
There is no prior named source release or tested intermediate-release chain. Current
schema-1 fresh/reopen and same-node restore cases are covered; arbitrary schema-1
production data is not automatically certified. Unknown/newer markers remain denied.
Legacy adoption may retain partial progress for retry; it is not globally atomic.
The numbered dispatcher tests use synthetic higher versions, not a real v1→v2 change.

## Offline re-verification

In the retained archive directory, use the verifier from the pinned source export:

```bash
sha256sum -c SHA256SUMS
node source/scripts/verify-release-evidence.mjs evidence \
  --commit c8c286bea1bdee72149ca7ee44a4e2b89b480d2b \
  --repository Khmelyuk/SOTA-OS --run 46500961530 --attempt 1 \
  --manifest-sha256 2949cafe67633d5afbc9090f89f061a34fb0d6ef29e611311caaeb6ab7b312d6 \
  --provenance-root source
```

Obtain this candidate record and its pins through a trusted channel. A checksum index
stored beside files cannot authenticate wholesale replacement of the index and files.
Validate the source TAR against the descriptor before trusting its verifier; use
trusted parent directories and stable files. Reconstruct extracted directories only
at new empty paths, preserving the original ZIP/TAR and evidence. For the optional
distribution smoke, extract the verified CLI ZIP/TAR separately, place the retained
`SchemaProbe.java` beside `distribution-smoke.mjs`, then run with JDK 21:

```bash
JAVA_HOME=/path/to/jdk-21 node distribution-smoke.mjs \
  /path/to/zip-install/api-0.1.0-mvp /path/to/tar-install/api-0.1.0-mvp \
  /path/to/new-disposable-smoke-directory
```

The smoke creates synthetic databases, deliberately sets their marker to 2, and
checks rejection. Never point it at a live database or reuse its test databases.

## Recovery and remaining release gates

Follow the candidate's pinned [stopped-node recovery procedure](../node-backup-recovery.md):
stop and fence writers; retain database plus WAL/other sidecars; make a consistent
SQLite snapshot; verify integrity, foreign keys, marker and hash; restore to a new
path using the matching binary/configuration/protected keys. Preserve historical
signatures, archives and obligations. Reconcile newer facts and current peer/key
policy before resuming one instance of the same logical node. A snapshot alone
cannot supply remote revocations absent from it. Recovery freshness remains an
operator gate in schema 1.

There is **no downgrade contract**, live-writer backup, arbitrary-corruption,
disk-exhaustion or power-loss guarantee. Six stopped/crashed-WAL restore cases test
specific synthetic states; they do not authorize cloning node identities or receipts.
No deployment was changed while preparing this candidate.

The bounded [publication workflow](../../.github/workflows/publish-schema-v1-rc1.yml)
checks the original successful CI run, artifact digest, descriptor, source archive and
all provenance before creating the pinned tag and a draft. It verifies all eight
uploaded asset sizes/digests before publishing as a prerelease, never as latest stable.
Nine publication tests cover identity conflicts, safe retry, incomplete uploads and
refusal to overwrite/delete existing assets. Its job token has repository contents-write
and actions-read only for this publication job; no host token is stored.
See [release notes](schema-v1-rc.1-notes.md). The original candidate JSON and local/USB
archives retain their preparation-time bytes. Confirm the final workflow and release
asset inventory before using publication as evidence. A later rebuild, changed binary or expanded compatibility
claim needs a new candidate and corresponding evidence. Genesis, digital-subject
recognition, multiparty settlement and schema 2 remain outside this candidate;
ADR-032 is still Proposed and the Constitution is unchanged.
