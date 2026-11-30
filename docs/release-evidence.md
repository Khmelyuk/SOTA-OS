# Build identity and retained release evidence

Updated: 2026-11-30

CI now retains a `release-evidence-<full commit SHA>-<run attempt>` artifact after
its build, lint, tests, four CLI smoke checks and two-node rehearsal all succeed.
The artifact contains the CLI ZIP/TAR distributions, Gradle JUnit reports,
`manifest.json` and `SHA256SUMS`. The upload action is pinned by commit and retains
bundles for 30 days; an expiring CI artifact is not permanent release storage.

The manifest records the full checked-out commit and tree, GitHub run ID/attempt/link,
collection time, collector Node version, test totals, and the size/SHA-256 of every
copied distribution/report. It additionally records hashes of the wrapper properties,
frozen SQLDelight `1.db`, canonical catalogs and eight historical schema/data inputs.
Those fixture/database inputs are identified by hash, not copied into the bundle.
The Genesis proposal, ADR-032 review package/source manifest,
[Q01–Q09 decision package](core-genesis-mandate-decision-package.md) and stopped-node recovery
runbook are also identified in provenance by hash. Their status remains Proposed;
hashing review inputs neither accepts the ADR nor proves its planned tests pass.
Only explicit distributions and ordinary `test` JUnit reports are copied; the
collector does not walk the workspace or include configuration, credentials, live
SQLite files, Gradle caches or unrelated files. The focused migration task's reports
are not counted again because its cases also run in the ordinary test suite.

The prepared [schema-v1-rc.1 candidate](releases/schema-v1-rc.1.md) demonstrates
retention of an original CI bundle and exact source export outside the CI expiry
window, including independent pin verification and downloaded-distribution smoke.
A second USB copy has now passed full verification. The candidate publication
workflow verifies original CI/artifact/source identities before attaching eight assets
and publishing a prerelease; publication status and limits are in its dossier.

## Produce and inspect a bundle

From a clean, committed checkout with completed build outputs:

```bash
node --test scripts/release-evidence.test.mjs
node scripts/release-evidence.mjs
cd build/release-evidence
sha256sum -c SHA256SUMS
```

Output is fixed at `build/release-evidence/`; an existing bundle is never overwritten.
Move a previous bundle to its archive location before collecting another. The
collector requires one nonempty matching CLI ZIP/TAR pair and nonempty passing
Gradle reports from persistence, agent, API and the integration-test module. Other
modules' ordinary test reports are included when present. Failures, errors, skipped
tests, inconsistent testcase counts, missing provenance files, symlinks and a dirty
checkout cause failure. In GitHub Actions, the checked-out SHA must equal `GITHUB_SHA`;
the run identity must be complete. PR runs identify the tested merge commit.

Eleven native Node tests exercise digest/copy equality, Git/CI identity, dirty source,
missing reports, missing/ambiguous/empty distributions, failed/skipped/inconsistent
reports, no partial output on report rejection, symlink rejection and overwrite refusal.
They need Node and Git, use only disposable temporary repositories, and run before
Gradle in CI. No added package installation is required.

## Verify a retained or downloaded bundle

Use the verifier from a trusted checkout, and obtain the full expected commit from
the selected workflow run. For a GitHub bundle, also pin repository, run and attempt:

```bash
node scripts/verify-release-evidence.mjs /path/to/extracted/release-evidence \
  --commit FULL_COMMIT_SHA --repository Khmelyuk/SOTA-OS --run RUN_ID --attempt ATTEMPT
```

For a local bundle, omit all three CI options; `--commit` is always required. The
verifier runs without Git, network access, a build or a source checkout alongside
the bundle. Keep the two repository scripts together because it imports the existing
Gradle report parser. It reads files without modifying them and does not extract ZIP/TAR
contents, install the distribution or run bundled code.

For a retained package, supply an independently retained manifest SHA-256 as well:

```bash
node scripts/verify-release-evidence.mjs /path/to/extracted/release-evidence \
  --commit FULL_COMMIT_SHA --repository Khmelyuk/SOTA-OS --run RUN_ID --attempt ATTEMPT \
  --manifest-sha256 TRUSTED_MANIFEST_SHA256
```

The collector prints `Manifest SHA-256: ...` in the **Collect release evidence** CI
step. Take that exact 64-character lowercase hexadecimal value from the trusted run's
log and retain it separately with the repository, commit, run ID and attempt. Verify
the final successful run conclusion and artifact upload before treating that reference
as CI evidence. This is the digest of raw `manifest.json` bytes, including its final
newline; it is different from GitHub's digest of the uploaded artifact ZIP.

The verifier compares this external pin before parsing the manifest or reading payload
bytes, then performs all normal identity, inventory, report and file checks. A mismatch
or malformed pin fails without modifying the bundle. Even a whitespace-only manifest
change fails. The CLI reports the observed digest and whether an external pin matched
or was not supplied. The option also works with local bundles; that does not turn them
into CI evidence. Do not derive the expected pin from the package being checked and
call it independent authentication. Without a pin the existing consistency-only mode
remains available. No bundle-format or runtime-schema change is required.

Verification checks format version 1, the requested commit and optional exact CI
identity, the complete file inventory, one matching CLI ZIP/TAR pair, required module
reports, byte lengths and SHA-256, report counts and recomputed aggregate totals.
`SHA256SUMS` must match every manifest entry plus the manifest itself, with no missing,
duplicate or extra lines. Reports must pass the same nonempty/no-failure/no-skip parser
as collection. Absolute/traversal paths, duplicate file entries, symlinks and nonregular
files are rejected. Distribution hashes are streamed; manifests/checksum indexes are
limited to 4 MiB and individual XML reports to 32 MiB. Unsupported formats fail closed.

Provenance references are checked for valid, unique path/hash/size metadata. Their
source bytes are not included in the bundle; by default they are **not reverified**.
An explicit `--provenance-root PATH` additionally checks the referenced files as
described below. Neither mode claims that the listed set is sufficient for a release. Likewise,
internal consistency and an expected commit do not authenticate a self-contained
manifest: an attacker who replaces files and all hashes can construct a consistent
bundle. An independently trusted manifest pin binds that reference to the manifest's
file digests and detects such replacement. It cannot establish who supplied the pin,
make an untrusted CI run trustworthy or prove test execution by itself. Obtain the
pin or bundle through a trusted channel and separately confirm the run's
final successful conclusion. Local `ci: null` evidence cannot satisfy CI expectations.
Use a trusted parent directory and stable extracted files; concurrent host-level path
replacement is outside this check. Access timestamps may change under filesystem policy.

Twenty-one verifier tests cover detached CLI use, commit/run identity and local/CI separation,
file damage/inventory, unsafe and duplicate paths, file/directory/root symlinks,
malformed metadata, checksum-index changes, rehashed failed reports, count mismatches,
required modules/distribution pairs, provenance and strict arguments. Pin tests cover
CI/local CLI use, full bundle replacement with recomputed hashes, malformed pins,
changed raw manifest bytes and continued payload checks. Six of these cases cover
provenance binary bytes, missing/changed/nonregular files, unsafe metadata, symlinks,
strict arguments, full-reference coverage and preserved pin ordering. Run all 32 tests:

```bash
node --test scripts/release-evidence.test.mjs scripts/verify-release-evidence.test.mjs
```

CI now verifies its freshly collected bundle against its own commit/repository/run/attempt
and all provenance bytes in the checked-out workspace before upload. A failed
verification prevents artifact publication. This is an additional
consistency gate, not a signature, named release approval or new schema compatibility claim.

## Verify provenance files

Supply a separate directory containing the referenced source files at their recorded
relative paths. This may be an exported source tree; no Git executable or metadata
is needed. Use a trusted verifier and independently retained manifest pin:

```bash
node scripts/verify-release-evidence.mjs /path/to/extracted/release-evidence \
  --commit FULL_COMMIT_SHA --repository Khmelyuk/SOTA-OS --run RUN_ID --attempt ATTEMPT \
  --manifest-sha256 TRUSTED_MANIFEST_SHA256 --provenance-root /path/to/source-tree
```

The verifier checks **every** listed provenance file's exact byte length and SHA-256,
including binary SQLDelight snapshots, historical fixtures and review documents.
It reads only the listed files, streams their hashes and never executes source code,
opens a database through SQLite, repairs a file or writes to either directory.
The source directory can contain other files; it is not recursively inventoried.
Missing, changed, truncated or nonregular entries fail. The root and each listed
path component must be a regular directory/file, with no symlinks. Use trusted parent
directories and stable files: concurrent host-level replacement remains outside the
verification contract. The independent manifest pin is checked before source reads.

A supplied but invalid root fails; it never silently falls back to unchecked mode.
CLI success reports `Provenance file bytes: N matched`; without the option it reports
`not checked`. The API returns `provenanceFilesVerified` as a count or `null`.
Detached verification without sources remains supported, as does local `ci: null`
evidence; source-file equality does not turn local evidence into CI evidence.

This proves agreement with the manifest for its **listed files only**. It does not
verify an entire Git tree, a clean checkout, commit ancestry, completeness of the
provenance list or the authority of policy documents. A different checkout can have
identical listed files. Obtain the source revision and the manifest pin independently,
confirm the final CI conclusion, and keep named-release approval separate. CI now
uses `--provenance-root "$GITHUB_WORKSPACE"` to check its own collected references;
this is an additional consistency check, not an external signature.

## What this proves and what it does not

`SHA256SUMS` detects changed bundle contents. Obtain its trusted reference from the
matching GitHub workflow artifact and inspect that run's **final successful conclusion**;
the manifest cannot know the upload/job outcome while it is being written. CI places
collection after every existing acceptance step and does not use `always()` to turn
failed verification into release evidence. The upload fails if output is absent.

Local collection records the available outputs and sets `ci` to `null`. It does not
run Gradle or prove that reports/distributions are fresh or were built from the stated
commit. For release evidence, use the clean CI run; for a separate local rehearsal,
run the complete build and smoke commands first and retain their execution records.
JUnit parsing supports Gradle's single-testsuite format; this is not a general XML
validator or cryptographic attestation of test execution. Node collector tests and
CLI smoke steps are evidenced by the linked workflow, not the Gradle JUnit total.

The current runtime schema stays at `1`. Commit/tree and artifact digests distinguish
builds sharing the `0.1.0-mvp` filename, but neither an artifact name nor these hashes
certifies a named release upgrade, downgrade, all possible historical data or schema
version 2. A release still needs immutable release identity, declared supported source
profiles, migration-specific acceptance and a retained backup/recovery procedure.
See the [upgrade matrix](release-upgrade-matrix.md) and
[numbered migration contract](adr/ADR-031-numbered-sqlite-migrations.md).
