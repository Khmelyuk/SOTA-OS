# Q02 — binding and representation experiment

Status: **test-only prototype and discussion options; production decisions open**.
The owner confirmed identity separation in `f61f75635f6776dd8d8d46e8560c26d3a4af21d1`
and subsequently authorized a synthetic prototype and tests. This authorizes neither
working-database migration nor activation of real mandates. ADR-032 remains Proposed;
schema v1, existing authorities and the Constitution are unchanged.

## Confirmed principle

The founded collective, mandate holder and representative are distinct. The holder
has its own logical identity explicitly bound to the collective; it is neither a
second collective nor the founder's personal identity. Founding consent does not
authorize representation. Even a sole founder needs a separate explicit, bounded,
time-limited and revocable authorization. The holder cannot create or expand its
own mandate. The technical choices below do not amend this principle.

## Binding options for the next decision

All options retain an independent logical `HolderId`; none uses a Person ID, account,
host administrator, key or plain existing collective ID as the holder's authority.
Names below describe candidate logical types, not approved tables or public APIs.

| Option | Explicit binding | Advantages | Consequences and unresolved choices |
|---|---|---|---|
| A — recommended first experiment | `HolderId → CoreId` for one standalone founded collective | Directly addresses the existing Core membership container; smallest scenario to test | Does not equate constitutional SOTA with every domain Core; mapping, cardinality and standalone release scope still need approval |
| B | `HolderId → SotaId` | Fits a constituted unit represented by the existing domain Sota | Sota can contain several Cores; attachment grants no authority over them. Their scopes, electorate and sources require independent checks; creating a fictitious second collective is forbidden |
| C | `HolderId → CollectiveRef(CoreId OR SotaId)` with an explicit kind | Supports both approved levels without confusing equal textual IDs | More validation and consumer changes; no implicit hierarchy, dual binding or fallback from one kind to the other; nested representation remains separately gated |

Prototype **A** fixes one holder/one Core and one current representative. These are
experimental constraints, not accepted cardinalities. A collective with multiple
holders, a joint representative set, Core-to-Sota rebinding or merge/split cannot be
inferred from this experiment. A tag or lookup alone proves identity, not mandate validity.

## What the executable prototype does

[Q02Prototype](../test/src/test/kotlin/sotaos/test/genesis/Q02Prototype.kt) and its
[synthetic fixture](../test/src/test/kotlin/sotaos/test/genesis/Q02Fixture.kt) live only
in `test/src/test`. They are not part of production source sets or CLI distributions.
There are no SQL files, migrations, network calls or adapters to existing Authority.

The model keeps these facts separate:

- Immutable `HolderBinding`: separate holder and Core IDs.
- `FixtureMandate`: the externally supplied root, exact action/resource/context
  capabilities and finite validity interval.
- `ReviewedRepresentation`: a distinct decision ID binding representative, holder,
  Core, mandate, narrower capabilities, finite interval and replaced appointment ID.
- Representation transitions and successful actions, retaining their original actor,
  mandate and appointment references. Rejections add no transition or successful action.

`FixtureReview` is a **trusted synthetic review stub**. Tests supply approved records;
absence means no current approval/source. It does not verify who can appoint, legal
capacity, a signature, founding votes or whether a remote withdrawal has arrived.
The authenticated `PersonId` and clock are also trusted test inputs. Person-based
fixtures do not decide recognition of digital subjects under Q01.

An appointment is installed only after lookup of its reviewed ID and validation of
binding, current source, finite interval and scope containment. On every action the
prototype re-reads both review and mandate, rejects altered/withdrawn approval,
checks the exact actor and requested binding, then checks the capability and time.
It does not infer approval from founding, membership, credentials or administrator access.

Replacement requires the exact preceding appointment ID and records one transition.
Competing stale replacements and replay of an old consumed appointment fail. Exact
redelivery of the current unchanged appointment is idempotent, while still subject to
current review/source/time checks. This tests appointment-reference replay, **not**
cryptographic signature replay or distributed concurrent transactions.

## Proposed production verification sequence — not implemented

1. Authenticate the acting subject and bind the signed request to its exact purpose,
   collective, holder, mandate revision and representation decision. Key possession
   establishes neither representation nor source entitlement.
2. Resolve the holder's approved collective binding; reject wrong IDs/kinds, disputed
   bindings and implicit substitution of a founder or administrator.
3. Resolve the original source entitlement and mandate; verify status, scope, dependency
   chain and current validity. A holder's assertion cannot establish its own root.
4. Verify the separate representation decision and the appointing authority's basis.
   Possible procedures are an explicit constituent appointment, or later appointment
   by an independently authorized body with bounded `appoint` competence. **Neither
   procedure is selected here.** The first appointment must not require a representative
   to create their own missing power; a technical recorder is not the decision maker.
5. Check exact representative identity, binding, capability, time limits, revocations,
   conflicts and required freshness. Consent to founding or a renewal vote cannot be
   reused as this separate authorization. Authorization cannot outlive its sources.
6. In the same mutation transaction, recheck the current appointment/version and
   record attributable evidence with the action. A queued command from an old
   representative must not acquire the successor's authorization automatically.

Canonical signing, reviewer recognition, key lifecycle, transactional storage and
partition/freshness policy need their own reviewed design. The prototype is
single-threaded, in-memory and caller-clocked; it cannot enforce these production checks.

## Continuity when the representative changes

Recommended rule for discussion: retain the **holder ID, its collective binding,
mandate reference and historical evidence** when replacing only a representative.
Create a new representation decision; preserve the old decision and actions with
their original actor. A new representative gains only explicitly granted remaining
powers; replacement neither renews the mandate nor changes its source or duration.
Key rotation, representative replacement, mandate renewal and creation of a new
holder are separate lifecycle operations.

The prototype uses immediate single-representative replacement at an accepted cutover;
the old appointment stops authorizing actions then. Withdrawal or expiry denies
subsequent actions without deleting holder identity, past actions or mandates.
After source narrowing it conservatively rejects an appointment whose complete scope
no longer fits; partial continuation is not chosen silently. It has no durable
revocation ledger, restore semantics or asynchronous handover implementation.

## Decisions still needed

| ID | Decision | Prototype assumption / dependency |
|---|---|---|
| Q02-BIND | Core, Sota or typed union; holder/collective cardinality; permissible rebinding | A / one-to-one only in tests; broader scope and Q03/Q08 remain open |
| Q02-ISSUER | Who appoints/revokes the first and later representatives, with what evidence and quorum? | External review stub; Q04/Q07/Q09, no founder/admin privilege |
| Q02-TERMS | Capability vocabulary, duration ceilings, multiple or joint representatives and redelegation | Exact capabilities, finite terms, one representative; no subdelegation implemented |
| Q02-CUTOVER | Atomic replacement, gap/overlap, pending commands and conflict resolution | Expected prior ID; immediate exclusive cutover in one process |
| Q02-CONTINUITY | When is it replacement of a representative versus creation/replacement/dissolution of the holder? | Holder stays stable for representative change; structural changes unsupported |
| Q02-EVIDENCE | Signed payloads, attribution/privacy, key changes, revocation freshness and clock uncertainty | In-memory evidence and injected clock; Q01/Q05/Q06/Q09 unresolved |

These decisions still gate production integration, real activation and migration.
They do not block further explicitly isolated tests of alternative hypotheses.

## Verification and limits

Run with JDK 21:

```bash
./gradlew :test:test --tests 'sotaos.test.genesis.Q02PrototypeTest' :test:detekt --console=plain --max-workers=2
```

Fourteen [prototype tests](../test/src/test/kotlin/sotaos/test/genesis/Q02PrototypeTest.kt)
cover missing appointment for founder/admin, explicit installation, denied self-appointment,
stable holder replacement, stale/replayed decisions, exact redelivery, half-open validity,
withdrawal, source cessation, actor/binding mismatch, capability bounds, invalid replacement,
changed review terms and mutation of fixture scope input. Local tests and Detekt passed.
The full JDK 21 build also passed: 503 tests across existing module reports, with zero
failures/errors/skips (including these 14). This remains prototype/regression evidence.

They explore parts of GEN-01/04/07/08/11/16/23 but do **not** certify any complete
GEN row, the full Genesis protocol or a v1→v2 migration. Existing CI tests these
classes through the ordinary test source set. Production approval, live identity
recognition and the source of appointing competence remain separate decisions.
