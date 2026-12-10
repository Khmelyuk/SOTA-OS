package sotaos.test.genesis

import java.sql.Connection

/** Only this modeled entry point accepts reconciliation writes in the W authorization tests. */
internal class Q02AuthorizedJournal(private val journal: Q02ResultJournal) {
    fun preflight(proof: Q02NoEffectProof, actor: String) = transaction { Q02WAuthority(it).verify(proof, actor) }

    fun finalizeRefusal(
        proof: Q02NoEffectProof,
        actor: String = "reconciler",
        afterGatewayCheck: () -> Unit = {},
        afterWValidation: () -> Unit = {}
    ): Q02RecoveredReceipt = try {
        preflight(proof, actor)
        afterGatewayCheck()
        Q02RecoveredReceipt.Refused(journal.refuse(proof, request = Q02WRequest(actor),
            afterAuthorization = afterWValidation))
    } catch (_: Q02JournalUnknown) {
        Q02RecoveredReceipt.Unknown(proof.key.attempt)
    } catch (_: Q02Unreconciled) {
        Q02RecoveredReceipt.Unknown(proof.key.attempt)
    }

    fun revoke() = a4Connection(journal.path).use { Q02WAuthority(it).revoke(journal.trust) }

    fun outcome(proof: Q02NoEffectProof): Q02AttemptDecision? = transaction { db ->
        check(db.a3Number("SELECT may_read FROM w_state") == 1L) { "No independent current read permission" }
        db.journalFind(proof.key.attempt, proof.key.digest)
    }

    private fun <T> transaction(action: (Connection) -> T): T = journal.transaction(action)
}
