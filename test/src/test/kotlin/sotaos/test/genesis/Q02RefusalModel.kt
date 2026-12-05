package sotaos.test.genesis

internal data class Q02AttemptKey(val attempt: String, val digest: String, val generation: Long)

/** Fixture attestation backed by the authoritative file, not a signature or a cross-host fence certificate. */
internal data class Q02NoEffectProof(val key: Q02AttemptKey, val storeId: String, val barrier: String)

internal sealed interface Q02AttemptDecision {
    data class Pending(val key: Q02AttemptKey) : Q02AttemptDecision
    data class Applied(val result: Q02JournalResult) : Q02AttemptDecision
    data class Refused(val proof: Q02NoEffectProof) : Q02AttemptDecision
}

internal class Q02VerifiedRefusal(val proof: Q02NoEffectProof, cause: Throwable) :
    IllegalStateException("Confirmed rollback and durable attempt closure", cause)

internal class Q02FinalRefusal(val proof: Q02NoEffectProof) : IllegalStateException("Final refusal: $proof")
internal class Q02JournalConflict(val attempt: String) : IllegalStateException("Conflicting outcomes: $attempt")
