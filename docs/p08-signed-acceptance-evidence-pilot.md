# P08: source-signed acceptance evidence (isolated pilot)

With signing explicitly enabled, the source authenticates the invitee,
validates the original invitation and representative's authority, then
uses the authenticated actor's enrolled public key to check the signature.
The signed acceptance binds scope, origin, key ID, participant, terms,
invitation event ID and invitation hash. The existing transaction commits
membership and evidence together; signing or storage failure rolls back
both. Previously unsigned history is not re-signed.

A receiver uses an independently trusted source-actor key and the expected
source unit and context. Verification is read-only. A source signature does
not prove present eligibility, appoint a representative, create local
consent, or replace a separately authorized local invitation and fresh
acceptance. Post-verification decisions still use the local policy.

The evidence has its own signature domain. It is not an executable P09
record or a new automatic import path. The existing CLI composition,
schema, and deployed profiles are unchanged. No federation or historical
key-validity claim follows from this pilot.

## Opt-in terminal path

In the local pilot only, the invited participant can pass both
`--signing-keystore` and `--signing-alias` to `admission accept`.
Use a local PKCS#12 file with the already enrolled Ed25519 actor key.
The keystore password is read from `SOTA_P08_SIGNING_PASSWORD`.
Do not place the password on the command line or in recorded transcripts.
These options are refused by invite/review/withdraw. The normal explicit
confirmation and fresh authentication still apply. Keystore loading is
outside the transaction; the current public key is verified again before
the event and membership become durable. If either signing option is
requested, errors never fall back to an unsigned acceptance.
