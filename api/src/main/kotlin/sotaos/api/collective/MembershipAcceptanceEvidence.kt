package sotaos.api.collective

import sotaos.application.ports.ActorSigningKeyRecord
import sotaos.domain.memory.Event
import sotaos.domain.shared.Context
import sotaos.domain.shared.SotaId
import sotaos.domain.shared.SubjectRef
import sotaos.domain.sync.SyncRecord
import sotaos.protocol.JsonSyncRecordCodec
import sotaos.security.Ed25519EventSigner
import sotaos.security.EventSigner
import java.security.MessageDigest

/** Verification of a source decision, not an invitation, authority, or permission to mutate a local Core. */
object MembershipAcceptanceEvidence {
    internal const val ACCEPTED = "MEMBERSHIP_ACCEPTED"
    internal const val KEY_ID = "evidenceSigningKeyId"
    private const val ED25519_SIGNATURE_BYTES = 64
    private const val DOMAIN = "SOTA-P08-MEMBERSHIP-ACCEPTANCE-EVIDENCE-v1\n"
    private val digestPattern = Regex("[0-9a-f]{64}")
    private val codec = JsonSyncRecordCodec()

    internal fun sign(event: Event, origin: SotaId, key: ActorSigningKeyRecord, signer: EventSigner): Event {
        require(event.signature == null && KEY_ID !in event.payload)
        val evidence = event.copy(payload = event.payload + (KEY_ID to key.keyId))
        val digest = hash(evidence, origin)
        return evidence.copy(contentHash = digest, signature = signer.sign(digest)).also {
            verify(it, origin, event.context, key)
        }
    }

    /**
     * The caller supplies a key independently trusted for the source unit and actor.
     * Validity is cryptographic, not proof of current membership, consent or local authority.
     */
    fun verify(event: Event, expectedOrigin: SotaId, expectedContext: Context, trustedKey: ActorSigningKeyRecord) {
        require(event.type == ACCEPTED && event.actor is SubjectRef.Person && trustedKey.actor == event.actor)
        require(event.context == expectedContext && event.payload["unitId"] == expectedOrigin.value)
        require(event.payload[KEY_ID] == trustedKey.keyId && event.provenance.author == event.actor)
        require(event.timestamp == event.provenance.recordedAt && event.provenance.sourceEventId != null)
        val member = event.payload["membership"] as? Map<*, *>
        require(member?.get("person") == (trustedKey.actor as SubjectRef.Person).id.value)
        require(member?.get("state") == "ACTIVE")
        require((event.payload["invitationContentHash"] as? String)?.matches(digestPattern) == true)
        require(event.contentHash == hash(event, expectedOrigin)) { "Acceptance evidence was changed." }
        val verifier = Ed25519EventSigner.fromPublicKeyEncoded(trustedKey.publicKeyBase64)
        require(verifier.verify(event.contentHash, requireNotNull(event.signature))) {
            "Acceptance signature does not match the trusted actor key."
        }
    }

    /** Check the historical envelope, without requiring that its signing key still be active. */
    internal fun requireLocalDigest(event: Event, origin: SotaId) {
        val signature = requireNotNull(event.signature)
        require(signature.startsWith("ed25519:"))
        val bytes = java.util.Base64.getDecoder().decode(signature.removePrefix("ed25519:"))
        require(bytes.size == ED25519_SIGNATURE_BYTES)
        require((event.payload[KEY_ID] as? String)?.isNotBlank() == true)
        require(event.contentHash == hash(event, origin)) { "Local acceptance evidence was changed." }
    }

    private fun hash(event: Event, origin: SotaId): String {
        val unsigned = event.copy(contentHash = "", signature = null)
        val encoded = codec.encode(SyncRecord(unsigned, origin, setOfNotNull(unsigned.provenance.sourceEventId)))
        return MessageDigest.getInstance("SHA-256").digest((DOMAIN + encoded).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
