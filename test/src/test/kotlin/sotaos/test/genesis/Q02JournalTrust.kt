package sotaos.test.genesis

import java.sql.Connection
import java.sql.SQLException

internal class Q02JournalUnknown : IllegalStateException("Independent W policy/history is unconfirmed")
internal sealed interface Q02JournalProfile {
    data object Legacy : Q02JournalProfile
    data object Unknown : Q02JournalProfile
    data class Protected(val witness: Q02IndependentWitness) : Q02JournalProfile
}

/** Trusted fixture configuration is outside both restored files; there is no implicit/default legacy profile. */
internal class Q02JournalTrust(initial: Q02JournalProfile) {
    var profile: Q02JournalProfile = initial
        private set

    fun protect(witness: Q02IndependentWitness) {
        check(profile == Q02JournalProfile.Legacy) { "Explicit quiescent enrollment only, no downgrade" }
        profile = Q02JournalProfile.Protected(witness)
    }

    fun <T> transaction(db: Connection, action: (Connection) -> T): T = when (val selected = profile) {
        Q02JournalProfile.Legacy -> db.a3Transaction(A3Hooks()) { action(db) }
        Q02JournalProfile.Unknown -> throw Q02JournalUnknown()
        is Q02JournalProfile.Protected -> guarded(db, selected.witness, action)
    }

    fun authorizeRefusal(db: Connection, proof: Q02NoEffectProof, request: Q02WRequest?) {
        when (profile) {
            Q02JournalProfile.Legacy -> check(request == null) { "Explicit legacy model has no W capability" }
            Q02JournalProfile.Unknown -> throw Q02JournalUnknown()
            is Q02JournalProfile.Protected ->
                Q02WAuthority(db).verify(proof, checkNotNull(request) { "Explicit W request required" }.actor)
        }
    }

    private fun <T> guarded(db: Connection, witness: Q02IndependentWitness, action: (Connection) -> T): T {
        var before: Q02WMark? = null
        var after: Q02WMark? = null
        val result = try {
            db.a3Transaction(A3Hooks()) {
                val expected = witness.expected()
                if (db.wHistory() != expected || db.wStateHash() != expected.stateHash) throw Q02JournalUnknown()
                before = expected
                val value = action(db)
                after = db.advanceWHistory(expected)
                value
            }
        } catch (failure: SQLException) {
            // Keep real write contention observable; no automatic retry.
            throw if (failure.errorCode == 5) failure else Q02JournalUnknown()
        }
        // No distributed atomicity claim: a failure here leaves W ahead of the witness and closes the gate.
        witness.confirm(checkNotNull(before), checkNotNull(after))
        return result
    }
}
