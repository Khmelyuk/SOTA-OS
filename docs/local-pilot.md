# Installed local pilot — schema-v1-rc.1

Completed on the development host: 2026-11-30. This is a **manual, local, synthetic
CLI deployment**, installed from the published release ZIP without rebuilding it.
It is not a public service or approval to process real participants' data.

For the later, separate two-machine rehearsal reported by Alpha on 2026-12-02,
see the [cross-host evidence review](p09-cross-host-acceptance.md). It does not
convert this installation's unsigned demo history into signed P09 facts.

| Item | Value |
|---|---|
| Installation | `/home/zvd/sota-os/local-pilot/schema-v1-rc.1` |
| Release | [schema-v1-rc.1](https://github.com/Khmelyuk/SOTA-OS/releases/tag/schema-v1-rc.1) |
| Binary commit | `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b` |
| Downloaded ZIP SHA-256 | `73aae93971de0ee8ee041440a8144343a9b14d699eaa1eb9c69dcb6b8028dc0c` |
| Java | JDK 21, `/usr/lib/jvm/java-21-openjdk-amd64` |
| Runtime schema | 1; 38 tables, two explicit indexes, 51 triggers |
| Launch mode | One manual CLI process at a time; no listener or service autostart configured |

These paths describe the completed installation on this host. Cloning the repository
does not install the pilot or reproduce its private runtime files. The installation,
databases, test passphrase, logs, exports and backups are excluded from Git by
`/local-pilot/`. The original release archive and USB copy remain unchanged.

## Use the installed pilot

```bash
cd /home/zvd/sota-os/local-pilot/schema-v1-rc.1
./bin/sota help
```

Open the installation's Ukrainian `README.md` for the exact generated Core ID and
ready-to-use status/obligations commands. The test login is `cli-founder`; its random
test passphrase is in `secrets/test-passphrase.txt` with mode 0600. Enter it at the
hidden terminal prompt, not as a command-line argument. It represents the synthetic
demo Person, not the operator's personal identity. No passphrase was written to the
acceptance logs or repository.

`bin/sota` selects the existing `data/node.db`, refuses an explicit `--db` override
or a missing/empty primary database, and uses a nonblocking `flock` to serialize its
CLI invocations. Direct use of the distribution launcher does not share that guard;
the operator must still prevent competing writers. After each command exits there
is no persistent node process to stop. A subsequent command opens the same store.

The primary database retains **ACTIVE membership** and the completed demo history.
The `demo` command has already run once; running it again creates additional data,
not a restart. Its sample grant has a one-hour validity window and expires normally.
Knowledge remains a candidate; no canonical validation was performed.

## Acceptance performed against the installed binary

Fourteen checks completed successfully. They exercised the released launcher,
interactive authentication through a pseudoterminal, and SQLite observations:

1. Verified the downloaded release ZIP and JDK 21; ran `help` and fresh `init`.
2. Ran the existing unsigned `demo` through Person, Core, Membership, Mission,
   Authority, Decision, Action, Result, Event, Experience and candidate Knowledge.
3. Explicitly enrolled the synthetic demo identity through `auth enroll`, inspected
   active membership and reopened the database in a new CLI process.
4. Created a consistent snapshot through SQLite's backup API after all CLI processes
   exited. Verified integrity, foreign keys, version, full catalog and all table rows.
5. Restored that snapshot to a separate rehearsal database. A wrong password was
   denied. An intentional output-file collision was preserved and left P10 at
   **EXPORT_READY**, with membership still ACTIVE and the scoped grant REVOKED.
6. Backed up that intermediate state, restored it to a new path, and resumed through
   normal `exit leave`. Exactly one exit reached **COMPLETED**; membership became
   REVOKED. The JSON archive matched the stored bytes/hash and had mode 0600.
7. Reopened the restored database, inspected status, verified the archive and copied
   it again through authenticated commands. These reads preserved the completed
   lifecycle; the historical memory rows remained intact.
8. Confirmed that the primary database and both backup files retained their exact
   hashes. The installation is private (0700); credentials/databases/backups are 0600.

The locally retained `tools/accept-pilot.py` is the one-time operator acceptance
script, not a general deployment installer. It refuses existing scenario directories.
`reports/acceptance.json` records the generated IDs, database roles, snapshot hashes,
checks and limitations. `reports/installation.json` records the distribution identity
and all 19 installed file hashes. Fifteen command logs are under `logs/`.

## Database roles and recovery

| Relative path | Retained state |
|---|---|
| `data/node.db` | Primary pilot: original Core Loop and ACTIVE membership |
| `rehearsal/exit.db` | Test copy: pending P10 at EXPORT_READY |
| `restored/node.db` | Restored test copy: P10 COMPLETED, membership REVOKED |
| `backups/node-before-exit.db` | Consistent primary snapshot before P10 |
| `backups/exit-export-ready.db` | Consistent snapshot of the resumable P10 state |
| `exports/restored-exit.json` / `exports/recovered-exit.json` | Matching authenticated P10 archive deliveries |

The copies represent the **same synthetic logical node**, not independent network
nodes. Do not run them as simultaneous peer identities. Backup checks can be repeated:

```bash
cd /home/zvd/sota-os/local-pilot/schema-v1-rc.1/backups
sha256sum -c SHA256SUMS
```

Restore into a new file, keep the original snapshot, and follow the
[stopped-node recovery procedure](node-backup-recovery.md). This pilot's snapshots
are local and are not part of the already archived release dossier on USB. They
include the synthetic identity's authentication verifier and need private handling.

## Boundaries and next stage

The existing demo uses a trusted local bootstrap and an explicit sample Core grant;
it does not implement or prove a Genesis mandate. History is unsigned, no P09/TLS
peer is provisioned, and no independent second node was deployed. No obligations
were seeded, so retained-obligation or multiparty settlement behavior was not tested
in this pilot. The release's separate acceptance tests cover their stated boundaries.

Schema 1, ADR-032 Proposed and constitutional source documents are unchanged. This
acceptance does not establish power-loss recovery, remote freshness, production
identity recognition or public deployment readiness. The next operational stage is
an independently provisioned second test installation, with explicit peer/key trust,
HTTPS configuration and partition/rejoin checks; each node needs its own identity.
