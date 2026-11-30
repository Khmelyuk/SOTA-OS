Schema v1 prerelease of the local SOTA OS CLI for JDK 21.

Pinned source: `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b`.
The attached CLI ZIP/TAR are the original distributions from
[successful CI 46500961530, attempt 1](https://github.com/Khmelyuk/SOTA-OS/actions/runs/46500961530), not rebuilt binaries.

Evidence: 489 passing JUnit tests, including 51 migration/recovery cases; 32 Node evidence-tool tests; four CLI checks and the two-node signed Core Loop/exit rehearsal. Both downloaded distributions also passed local JDK 21 fresh/reopen, schema catalog and unchanged-byte version-2 rejection checks.

Compatibility is limited to schema 1 and the four pinned synthetic legacy profiles: durable-p09, knowledge-versions, runtime-signed and runtime-p10. No named release-to-release upgrade, downgrade, arbitrary production-data, live-backup or power-loss guarantee is made. Stop and fence writers and use the pinned recovery procedure before replacing a node.

Assets include original evidence, source export, the preparation-time candidate descriptor, a completed USB-backup verification record and SHA256SUMS. The descriptor intentionally preserves its original Prepared status; this prerelease does not rewrite archived evidence.

Verify manifest SHA-256:
`2949cafe67633d5afbc9090f89f061a34fb0d6ef29e611311caaeb6ab7b312d6`.

See the [candidate dossier](https://github.com/Khmelyuk/SOTA-OS/blob/5eec251960d86144bce9324dab6bb9cb706ed105/docs/releases/schema-v1-rc.1.md) and the source export's `docs/node-backup-recovery.md`.

ADR-032 remains Proposed. This prerelease grants no authority, activates no Genesis mandate, changes no Constitution, and includes no schema-2 migration or production deployment approval.
