# Core Genesis Mandate — decision package

Status: **ADR-032 Proposed; the owner approved the scoped Q02 rules on
2026-12-03. Other decisions and production integration remain gated.**
Prepared 2026-11-29.
Companion to [ADR-032](adr/ADR-032-core-genesis-mandate.md), the
[open questions](core-genesis-mandate-questions.md), and the owner's
[proposal](core-genesis-mandate-proposal.md). Publication, merge and successful CI
do not approve these recommendations or constitute anyone's founding consent.
Schema **1** remains operational. No constitutional text is changed.

## Review basis and proposed scope

The owner's requirements are voluntary bounded delegation, consent of **100% of
the defined founders** to both the initial agreement and mandate, the possibility
of one or several founding subjects, and equal standing of human and digital
intellect-subjects. The **2/3 renewal threshold is a proposal**, not an enacted
constitutional number. No vote supplies a capacity its delegators do not possess.

Use the [pinned trace](core-genesis-mandate-traceability.md) and
[source manifest](core-genesis-mandate-sources.json): constitutional draft at
`430621221c7873936211f6fe0533b451ff50ca76`, reviewed local engineering notes,
and the recorded limits of that review. This package does not establish adoption,
source precedence, or a fresh review of the whole Doctrine. In particular, the
human-centred notes and wider constitutional subject model require a separate
source/policy decision. The implementation baseline for this package is
`c59ca7408f8b1d07f5cd4aa4603dc31f32a49740`.

**Recommended first functional scope:** founding a new, standalone collective.
Exclude formalization of existing Cores and nested collective representation from
that first release only through an explicit scope decision. This reduces the
initial implementation, but does not resolve or waive Q03/Q08, remove digital
subject eligibility, or permit skipping preservation tests. If recognition or
source standing is unresolved, activation stays unavailable; a human-only shortcut
is not assumed. Below, “A recommended” means an engineering recommendation awaiting
the authorized decision makers, not a runtime default.

## Q01 — recognized subjects and technical identities

**A — recommended:** define recognized subject identity separately from account,
credential, representative and technical AGENT. Apply the approved recognition,
continuity and appeal criteria equally to human and digital subjects. Recognition
does not itself give authority over resources. A technical AGENT is not silently
promoted into a principal, nor is a digital subject encoded as a fictitious Person.

**B:** retain preparation-only documents and test prototypes, with activation
disabled until subject recognition is settled. This avoids premature model changes,
but does not deliver functional Genesis.

**Required decision:** source standing; recognition evidence and decision makers;
identity continuity, representation and appeal; treatment of disputed recognition.
Reconcile ADR-006 **and its referenced architectural constraints**, not merely its
implementation wording. Neither the Constitution nor those constraints may be
silently weakened. Identity, Membership and Consent currently use PersonId; A needs
an explicit compatible subject model and migration strategy preserving those rows.
Evidence: trace subject-equality row; **GEN-02/17/24**.

## Q02 — collective, governing holder and domain types

**Owner decision, 2026-12-03.** This records the approved design rules for Q02
within first-release standalone genesis. It builds on the logical separation
confirmed on 2026-12-02. It is not acceptance of the whole ADR or permission to
integrate into the working application, migrate databases or activate real mandates.

### Binding

- Select prototype option C's typed model with option A's Core-only release scope:
  separate `HolderId` and one immutable `CollectiveRef.Core(CoreId)`. Use one
  Genesis holder per Core and at most one current representative per holder. An ID,
  membership or node role proves no authority. A holder is not a second collective.
- `CollectiveRef.Sota(SotaId)`, dual or implicit bindings, inheritance across Cores,
  re-binding, nested representation and merge/split are outside this scope. A
  representative replacement or key rotation does not change holder, binding or
  mandate. The holder does not originate or expand its powers.

### Appointment, recall and evidence

- **First appointment:** approve a separate decision by explicit affirmative consent
  of all founders on the fixed roster under the founding agreement. A sole founder
  signs separately in the constituent capacity. Founding consent is not an
  appointment. The appointment takes effect no earlier than the valid mandate.
- **Later appointment or recall:** require a decision by a body with the relevant
  explicit, independently sourced and current competence under the agreement.
  Verify its own electorate and decision rule; do not reuse the renewal threshold.
  Neither the representative by office, a host administrator, nor historical
  founders automatically obtain this competence. A source can withdraw its own
  delegation, disabling affected powers, without gaining the right to choose a
  successor. Existing-Core formalization without proven procedure remains Q03.
- Record canonical signed evidence binding the decision kind, typed collective,
  holder, agreement and mandate revisions, prior appointment, representative,
  scope and finite term; verify signer identity, decision authority, applicable
  electorate/quorum, source entitlement and current revocations. Scope and validity
  cannot exceed the mandate or the applicable source. Signature verification alone
  does not prove competence. Canonical wire format, operational trust and clock/
  freshness parameters remain protocol work, not proven capabilities.

### Replacement, pending commands and conflicts

- Use one atomic transition against the expected predecessor for the authoritative
  state. From the authorized cutover, the predecessor ceases to authorize new
  effects and the successor has only the explicitly granted remaining powers.
  There is no overlap or grace period. If recall or expiry leaves no valid successor,
  the holder remains without a representative. Keep prior decisions and original
  actor attribution in the audit record.
- Bind every command to the authorizing appointment and exact mandate revision at
  issuance. Revalidate that binding and current authority at the mutation/effect
  boundary; same subject or key does not make an old command current. Unexecuted
  effects from stale commands do not transfer. A successor must sign a new linked
  command if still authorized. Keep finalized effects attributed to the original
  actor; for an external effect already attempted with unknown outcome, reconcile
  its status before any retry or replacement.
- Exact redelivery must not create another transition or execution. Preserve rival
  valid decisions and their causal references. If the applicable procedure cannot
  establish one valid current appointment, deny disputed powers until a competent
  independent decision resolves them. Neither timestamps, delivery order nor node
  count supplies authority. Nodes without sufficient current evidence may draft
  and retain evidence, but may not execute the affected delegated actions.

The [test-only prototype](core-genesis-q02-prototype.md) is evidence of an isolated
experiment. Synthetic tests may continue independently of Alpha. The decision
sets the acceptance target, not a claim that the prototype already enforces it.
Scope depends on Q01 and Q03–Q09 where those decisions apply.

## Q03 — first formal mandate in an existing Core

**A — recommended:** explicitly exclude existing-Core activation from the first
functional release. Keep its data and existing contract; separately establish the
current agreement, entitled electorate, source capacities and formalization rule.
Historic founders and current membership are neither automatically eligible nor
automatically sufficient.

**B:** include formalization in the first release only after those rules and their
evidence are approved. This delivers broader coverage but couples release to the
harder transition decision. Neither the genesis unanimity rule nor proposed 2/3
renewal rule may be substituted for that procedure without a separate decision.

**Required decision:** explicit exclusion or a complete current-authority procedure.
Under A, Q03 remains deferred and existing-Core activation must be rejected. No
historical signatures or membership events become founding approvals. Evidence:
trace bounded-source and voluntary-participation rows; **GEN-18/19/23**.

## Q04 — renewal electorate and continuing confidence

**A — recommended:** use proposed `ceil(2*N/3)` for renewal only, with an explicit,
fixed snapshot of eligible subjects and one count per subject. For N=1,2,3,4 the
required counts are 1,2,2,3; N=0 cannot approve anything. Absence, abstention and
recusal do not silently reduce N. Material eligibility/roster changes invalidate
the ballot and require a new epoch and approvals bound to it; preserve old facts.
Withdrawal of an approval invalidates that approval, not its denominator entry.

Loss of continuing political support alone would not terminate an unexpired
mandate under A; expiry, source withdrawal, recall and other validity constraints
still apply independently. **B:** make continuing confidence a condition of active
authority. That requires an additional support/electorate/freshness rule and can
reduce availability when participation or network evidence changes.

**Required decision:** eligible subjects and representatives, recusal consequences,
ballot window, finite mandate duration, changes that restart a ballot, recall rule,
and whether A or B applies. No default number of days or renewal grace is supplied.
Approval cannot extend a source's scope or validity. Affects Membership snapshots,
Consent revisions, lifecycle evaluation and Audit. Evidence: trace unanimity/quorum
row, Article 54 and owner proposal; **GEN-05/06/07/14/16**.

## Q05 — withdrawal, partial suspension and whole-mandate recall

**A — recommended:** record explicit required-source dependencies for each power.
A valid known withdrawal denies the affected powers and their descendants; retain
only powers proven separable and still fully supported. If the affected set cannot
be bounded, deny all potentially affected powers, including the whole mandate when
necessary. All sources marked required must remain valid; there is no implicit
alternative-source fallback. **B:** suspend the whole mandate on any source
withdrawal. B is simpler to verify but interrupts otherwise independent powers.

**Required decision:** separability proof, authorized whole-mandate recall procedure,
handover limits and accountability. Withdrawal of one's own source needs no holder
permission; a recall threshold is not automatically 2/3. Neither withdrawal nor
P10 exit erases duties or historical accountability, and neither automatically
stands in for the other. Affects Authority lineage, Consent, P10 and atomic consumer
checks. Evidence: trace cessation row, Articles 51–52/55/57; **GEN-08/09/16/22/23**.

## Q06 — offline operation, time and rejoin

**A — recommended:** deny activation, renewal and dependent delegated mutations
when their required current evidence cannot be established. Allow local drafts,
withdrawal recording and independently authorized actions within their own rules.
A sole founder whose required authoritative sources are available locally need not
contact unrelated servers; this does not waive source or freshness validation.

**B:** permit bounded offline execution through explicitly approved leases and a
bounded revocation exposure window. B improves availability but knowingly permits
some actions before a remote revocation is learned; it cannot promise immediate
global cessation.

**Required decision:** authoritative evidence sources, operation-specific freshness,
maximum clock uncertainty, causal checkpoint/fencing and mutation ordering; for B,
lease duration, eligible operations and accepted exposure. Connectivity alone is
not freshness, and an online check still has an observation-to-commit gap. Approve
the protocol that addresses that gap before claiming its guarantees. Known valid
withdrawal must defeat older grants; conflicting unresolved facts deny dependent
operations rather than use last-writer-wins. Restored nodes require revalidation
before use. Affects Sync, Memory Chain, authorization transactions and recovery.
Evidence: trace cessation/provenance rows and ADR-032 offline limits;
**GEN-07/13/14/15/20/21/23**.

## Q07 — original capacity and delegated source evidence

**A — recommended:** distinguish typed evidence of original capacity from existing
delegated Authority chains. State exact resources, actions, validity and onward
delegation ceilings, including non-transferable constraints. Independently verify
the applicable basis; no fabricated parent grant or self-referential proof closes
the bootstrap gap. Authentication proves an actor; a signature proves a statement
under a key; neither alone proves entitlement.

**B:** rely on scoped capacity attestations from explicitly identified external
issuers under an approved verification policy. This moves validation dependencies
outside the node and requires a justified issuer trust model. An attestation still
describes a basis; it cannot create a power the source does not have.

**Required decision:** admissible evidence and challenge process for each capacity
type, issuer/verifier standing, resource boundaries and source expiry. Unverified
or disputed capacity cannot support activation. Affects Authority roots and lineage;
Right remains a constraint, not a transferable grant. Evidence: trace source row,
Articles 49–54, A05/A06/A07; **GEN-03/04/07/10/16/23/24**.

## Q08 — legacy preservation and consumer cutover

**A — recommended with Q03-A:** isolate new Genesis bindings. Existing rows keep
their historical meaning and old contract; DDL creates no consents, mandates or
roots and neither blesses nor mass-revokes old authority. New founding uses new
collective identities through its explicit activation path, not an existing Core
row relabeled “new”. All consumers of a Genesis-bound collective must reject
unlinked/legacy-root fallback, even if another consumer would accept it under the
old contract. Mere schema version or database creation time is not a binding.

**B:** add reviewed per-root legacy conversion with an approved current formalization
procedure and coordinated consumer rollout. B enables existing Cores but requires
the unresolved Q03 procedure and explicit operator evidence.

**Required decision:** scope boundary and auditable binding, complete consumer list,
deployment order and downgrade/rejoin controls. Under A, legacy conversion remains
deferred; isolation and preservation are mandatory. Fresh and upgraded v2 stores
must both begin with zero automatically granted Genesis authority. Schema migration
and mandate activation are separate transactions/use cases. Evidence: trace model
compatibility table and recovery plan; **GEN-18/19/20/21/22/23**.

## Q09 — conflict review and private evidence

**A — recommended:** agreement-designated independent reviewers for specific cases,
with disclosure, recusal and appeal. A holder cannot finally determine its own
contested competence. Founding interest alone does not disqualify a sole founder
from founding. If required independent review is unavailable, contested powers
remain unusable; no external jurisdiction is invented to overcome that blockage.
**B:** establish a standing independent review body with its own justified powers,
appointment and accountability. This improves review availability but adds governance
and operational obligations; membership of that body grants no general authority.

**Required decision:** reviewer eligibility, appointment, challenge effects, appeal,
and private-evidence access, retention and disclosure. Reviewers receive only the
needed evidence; public Audit/Memory references must not leak private recognition
or capacity data. Public hashes of sensitive values can themselves disclose data;
opaque references and access controls need an explicit design. CI uses synthetic
evidence. No routine third-party approval of every uncontested sole founding is
silently required. Evidence: trace review/privacy rows, Articles 59/62/98/101–102,
unresolved A21; **GEN-10/16/17/24**.

## Worked cases under the recommendations — not runtime examples

**One founder:** S has verified original capacity for resource R and delegates a
specific action until an explicit finite expiry to a distinct governing holder of
a new collective. S approves the exact agreement and mandate (1/1). Multiple
accounts of S still count once. No pre-existing delegated grant is fabricated.
Recognition and capacity gates apply equally if S is digital. Renewal under Q04-A
would need 1/1 and still-valid source capacity. Withdrawal denies R-dependent work;
obligations and signed history survive. None of these steps is currently implemented.

**Three founders:** A contributes capacity over R1, B over R2, and C contributes no
resource power. All three approve the same founding terms (3/3); unanimity does not
mean each founder owns every contributed resource. Every power must have its own
sufficient verified source. With an unchanged eligible snapshot, renewal under
Q04-A needs 2/3, but A and C cannot thereby recreate a source B withdrew. Under
Q05-A, only demonstrably separable R1 powers may continue; ambiguous dependencies
deny the potentially affected set. A new eligible member triggers a new ballot
epoch under the proposed Q04 rule, not an edited denominator on old signatures.

## Decision record and implementation gates

Create a review record naming the exact package and ADR revision (commit and content
digest). The following is an **unfilled template**, not approval:

| Field | Required recorded value |
|---|---|
| Decision authority | Named responsible decision makers and basis for deciding this architecture/scope |
| Revision | Exact package, ADR and source references reviewed |
| Q02 | First-release binding, appointment, recall and cutover rules approved by the owner on 2026-12-03; protocol and integration evidence remain gated |
| Q01, Q03–Q09 | **UNDECIDED** until selected/modified options and rationale are recorded |
| Parameters | Recognition, bindings, electorate, durations, recall, freshness/clock, source validation, cutover and review/privacy rules |
| Scope | Included founding/subject/representation cases; explicitly excluded legacy formalization and deferred decisions, if chosen |
| Evidence | Resolved source tensions or separately recorded blockers; test obligations and protocol specifications |
| Approval | Explicit disposition, authorized approvers and date; no inferred approval from merge/CI |

Blank required fields block dependent production integration, migration and activation.
The owner has separately authorized synthetic Q02 prototypes/tests; their explicit
hypotheses are not decisions or approval of production behavior. Scoped deferral of Q03 or
legacy conversion in Q08 must still decide the rejection/isolation behavior for
the first release. Engineering approval is distinct from the later consent of
each actual founder and never supplies that consent.

1. Record decisions and source-standing resolution; explicitly accept a coherent,
   scoped ADR. Preserve unresolved matters as blockers for their dependent features.
2. Specify canonical signed payloads, replay/idempotency rules, key lifecycle,
   representation, source validation, time and synchronization protocol. Review
   effects on Identity, Membership, Authority, Consent, Audit and Memory Chain.
3. Implement the actual numbered v1→v2 migration and all affected consumers with
   atomic activation/revalidation; preserve populated v1 data without auto-grants.
4. Turn [GEN-01–GEN-24](core-genesis-mandate-acceptance.md) into named executable
   tests under the approved scope. Excluded cases need explicit rejection tests,
   not silently dropped rows. Exercise conflicts, partitions and restored nodes.
5. Rehearse the [recovery procedure](core-genesis-mandate-recovery.md), certify actual
   migration interruption/retry, then retain named release/CI evidence. Review-input
   hashes identify this proposal; they are neither signatures of approval nor proof
   that planned Genesis behavior works.

Meanwhile, independent schema-1 node operation, release evidence and P10 work can
continue. This package makes no schema, authority, Identity or Constitution change.
