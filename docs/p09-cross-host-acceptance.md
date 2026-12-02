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
