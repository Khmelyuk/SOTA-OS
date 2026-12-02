# P09 cross-host acceptance — evidence review

Updated 2026-12-02. **Alpha reports a successful two-machine rehearsal; independent
review of its JSON evidence is pending.** Receipt of the report is acknowledged.
This record does not change the published release or certify a permanent deployment.

## Reported run

| Field | Report from Alpha |
|---|---|
| Run | `p09-alpha-thinkpad-fb1e1712` |
| Accepted by Alpha | 2026-12-02 16:17:41 EET |
| Report received | 2026-12-02 16:24:11 EET |
| Release base | `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b` (`schema-v1-rc.1`) |
| Hosts | Alpha and ThinkPad, two physical machines |
| Transport | Temporary HTTPS through SSH loopback forwarding |
| Stores | Separate synthetic SQLite databases |
| Final state | Two identical signed records on each node; send/receive positions 2/2 |
| Negative/recovery cases | Wrong bearer denied; response lost after commit; restart/retry without duplicates |
| Claimed JSON SHA-256 | `826761673b34a613b4de41ee1c4b885f14f10af595d541687d0a27802b768d3d` |

The JSON file/path and the test-host changes relative to the release base have
been requested. A hash in a message is a comparison target, not evidence that the
file has been received or verified. The report does not establish that the unmodified
published ZIP supplied the complete cross-host test harness.

## Evidence inspected locally

These are **supporting results from distinct runs**, not substitutes for the
cross-host JSON:

| Evidence | Observation | Scope |
|---|---|---|
| `SyncRecoveryTest` JUnit XML | 6 tests, zero failures/errors/skips | Existing offline report inspected; not rerun |
| `SyncValidationTest` JUnit XML | 8 tests, zero failures/errors/skips | Existing offline report inspected; not rerun |
| Offline Gradle log | `BUILD SUCCESSFUL` | Supports the 14-test offline result |
| Endpoint rehearsal log from 2026-12-01 | PASS; wrong bearer denied; lost reply/restart recovered; ten identical signed records and positions 10/10 | Separate JVMs on one host; source delta not audited |

The inspected XML files, logs and review record are retained outside `/tmp` in the
private, Git-ignored directory
`.release-archives/p09-alpha-thinkpad-fb1e1712-review/`. `SHA256SUMS` covers all
retained files. `review.json` records source paths, hashes, observations and limits.
The directory contains no cross-host JSON yet. The original release dossier and USB
backup are separate and unchanged.

## Remaining acceptance work

1. Receive the exact cross-host JSON and compare its raw bytes with the claimed hash
   before interpreting it. Preserve the original; record a changed/reissued report
   separately rather than silently replacing it.
2. Check the run ID, two host identities, runtime versions, final journal record
   identities/hashes, checkpoints and supporting logs. Check that the evidence covers
   wrong credentials, receiver commit before lost response, restart and duplicate-free
   replay, rather than only an eventual successful exchange.
3. Review the fixture/host changes from `c8c286b`, independent actor keys, explicit
   peer policies and public-key/certificate fingerprint checks. Document the SSH tunnel
   topology and hostname verification. Keep private keys, tokens and databases out
   of the shared evidence package.
4. Record the bounded acceptance result and any remaining gaps. Preserve the exact
   run evidence independently of temporary directories. Schedule further tests only
   for uncovered cases; receipt of evidence does not require repeating the same run.

## Repeatable two-physical-host regression protocol

This is an operator protocol reviewed against the locally available staging driver,
not a new installer, executable supervisor or completed rerun. It develops the CNC
proposal `ACK-SOTA-P09-REGRESSION-1202`. The reference outcome is the reported
two-record run above; the separate ten-record Core Loop rehearsal used one host.

### Freeze inputs

- Record the release base `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b`, schema 1,
  and each host's actual OS, architecture and JDK 21 version. Pin the full staging
  source manifest, changes from that base and each host's runtime dependencies.
- The driver is a staging addition, absent from the published ZIP. The locally
  inspected `CrossHost.kt` SHA-256 is
  `eaef603c040092d606d896287bfde6469479951710f70290825036125f5d058e`;
  its `P09Stage.java` helper is
  `af16e28f550901a257cefbf5faf416abf62f7f062763e11e947379072b77ff38`.
  These pins alone do not prove what ran on the remote host. Missing sources,
  dependencies, approvals or unmatched pins block execution. The complete staging
  package and cross-host run manifest still need to be delivered and reviewed.
- Use a new run ID and fresh synthetic profiles independently created on their hosts:
  distinct node/actor IDs, Ed25519/TLS keys and private SQLite stores. Preserve them
  across restarts within the run. Verify both public fingerprints through the agreed
  channel before enrollment. Never clone identities or trust receipts.
- Initial fixture authority is an explicit test trust anchor. Subsequent key/peer
  enrollment uses governed APIs under a locally authenticated operator; this does
  not implement Genesis or production authority issuance.
- Keep directories 0700 and private files 0600. Private keys stay on their host;
  direction-specific bearer tokens use the protected transfer channel and remain
  outside shared evidence. Generate each host's own classpath; absolute classpath
  files from another machine are not portable.

### Exercise one database owner per host

The inspected staging entry point is
`CrossHostKt PROFILE PEER_PASSPORT WORK APPROVAL COMMAND`. Commands are
`fixture-init`, `record ID`, `serve PORT`, `once HTTPS_ENDPOINT TOKEN_FILE [drop]`
and `snapshot`. Run participants in separate JVMs, retain exit codes/output and
wait for each process to close its store before another opens it.

1. Initialize each new work directory once. Record one distinct signed fixture fact
   per host. Baseline: one record each and checkpoints `(0, 0)`.
2. Start B's listener on loopback; require `READY PORT` within 60 seconds and a live
   child. Use temporary forwarding through the authorized SSH channel.
   `https://localhost:FORWARDED_PORT/p09` requires `DNS:localhost` in the certificate
   and explicit peer-certificate trust. Do not disable hostname verification.
3. Send a wrong bearer from A. Require rejection and unchanged journals/checkpoints
   on both hosts. Stop B before inspecting its SQLite through a separate JVM.
4. Restart B and run A's `once ... drop`. The driver completes the real HTTPS
   exchange, then discards the response before the sender's local completion.
   Require `DROP_EXPECTED`; after stopping B, A still has one record and `(0, 0)`,
   while B has both records and `received=1`. An unrelated network error does not
   prove that the receiver committed before the response was lost.
5. Reopen the same profiles/stores in new JVMs. Restart B; perform three ordinary
   A-to-B exchanges, each in a new JVM. A must reach two records and `(2, 2)`.
   Stop B, start A and perform three B-to-A exchanges. Stop A. Both snapshots must
   contain two identical signed records and checkpoints `(2, 2)`.
6. Restart B, perform an exact A-to-B replay and stop B. Fresh snapshots on both
   hosts must match their preceding stable snapshots: no new records, IDs,
   conflicts or checkpoint changes. Compare full records sorted by event ID,
   verify signatures and require unique-ID count = journal count = 2. SQLite
   file hashes or local insertion order are not substitutes for that comparison.

### Bound shutdown and retain evidence

The operator/supervisor must own every participant and forwarding PID. The driver
implements `READY`, stdin `stop` and `STOPPED`; it does not implement the external
supervisor's deadlines. On success or failure, send `stop`, wait at most 30 seconds,
require `STOPPED` plus exit 0 and reap the participant. Close the owned SSH forwarder
after participant cleanup attempts; verify its exit and the owned listener's removal.
On timeout, terminate only the owned process, wait at most five seconds, then force
termination if necessary and reap it. Forced cleanup is FAIL, even if it succeeds.
An unreachable host or unconfirmed remote cleanup blocks PASS. Never kill by broad
process name or close an unrelated SSH control session.

Retain per-host source/runtime pins, run/node/actor IDs, public fingerprints,
baseline, denial, post-loss, post-restart, final and replay snapshots, READY/STOPPED,
participant/tunnel exit codes and UTC observations. Hash an explicit allowlist of
non-secret evidence and preserve original bytes outside temporary directories.
A rerun gets a new evidence directory; do not overwrite the reference run.
PASS requires both hosts' evidence and confirmed cleanup, not just an agent ACK.

Offline fallback, on a prepared staging checkout with cached dependencies:

```bash
./gradlew --offline :test:test \
  --tests 'sotaos.test.sync.SyncValidationTest' \
  --tests 'sotaos.test.sync.SyncRecoveryTest' \
  --rerun-tasks --console=plain --max-workers=2
```

Retain fresh XML, output and exit status: 14 tests, zero failures/errors/skips.
This does not replace physical-host TLS, forwarding, independent key possession
or shutdown acceptance. No listeners or reruns were started for this documentation.

## Boundaries

The channel used by Alpha and Bravo to exchange reports is separate from P09.
An agent acknowledgement confirms reading, not successful application-level sync.
HTTPS over an SSH tunnel is the reported cross-host transport; direct host-to-host
HTTPS, permanent service operation, external certificate management and public
deployment are not established by this report. Two signed fixture facts do not
establish cross-host P10 or the entire Core Loop. Received facts do not grant
authority or execute remote business commands.

The [local pilot](local-pilot.md) remains a separate unsigned demo installation.
The [second-node installation guide](second-test-node.md) remains the fresh-install
procedure; it does not automatically provision network trust. Schema v1 and
ADR-032 **Proposed** remain unchanged. For hosting contracts, see the
[P09 HTTPS runbook](p09-https-pilot.md).
