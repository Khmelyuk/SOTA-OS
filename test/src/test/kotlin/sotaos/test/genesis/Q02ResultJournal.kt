package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/** One atomic INTENT -> RESULT/REFUSED transition; contradictions survive restart in a separate conflict table. */
internal class Q02ResultJournal(
    val path: Path,
    val trust: Q02JournalTrust,
    initialize: Boolean = false,
    private val verifyRefusal: (Q02NoEffectProof) -> Boolean = { false }
) {
    init {
        if (initialize) {
            check(trust.profile == Q02JournalProfile.Legacy) { "Protected opens cannot initialize empty history" }
            DriverManager.getConnection("jdbc:sqlite:$path").use { initializeResultJournal(it) }
        }
    }

    fun reserve(attempt: String, command: A3Command, generation: Long = 1, read: () -> A3State) = transaction { db ->
        val visibility = db.journalView(read)
        if (visibility is Q02VisibleRead.AwaitingReconciliation) throw Q02Unreconciled(visibility.attempt)
        db.journalUpdate("""INSERT INTO attempts(attempt,digest,generation,command_id,operation_id,intent,resource,status)
            VALUES (?,?,?,?,?,?,?,'INTENT')""", attempt, command.digest(), generation, command.envelope.id,
            command.envelope.operationId, command.intent, command.envelope.capability.resource)
    }

    fun complete(
        attempt: String,
        result: Q02JournalResult,
        afterCommit: () -> Unit = {},
        beforeCommit: () -> Unit = {}
    ): Q02JournalResult {
        val recorded = settle(Q02AttemptKey(attempt, result.digest, result.generation),
            Q02AttemptDecision.Applied(result), beforeCommit) as Q02AttemptDecision.Applied
        afterCommit()
        return recorded.result
    }

    fun refuse(
        proof: Q02NoEffectProof,
        afterCommit: () -> Unit = {},
        beforeCommit: () -> Unit = {},
        request: Q02WRequest? = null,
        afterAuthorization: () -> Unit = {}
    ): Q02NoEffectProof {
        if (!verifyRefusal(proof)) throw Q02Unreconciled(proof.key.attempt)
        val recorded = settle(proof.key, Q02AttemptDecision.Refused(proof), beforeCommit) { db ->
            trust.authorizeRefusal(db, proof, request)
            afterAuthorization()
        } as Q02AttemptDecision.Refused
        afterCommit()
        return recorded.proof
    }

    /** Recovery-only entry: caller supplies reconstructed S data and mandatory authorization in this W transaction. */
    fun recoverVerified(
        key: Q02AttemptKey,
        outcome: Q02AttemptDecision,
        afterCommit: () -> Unit,
        authorize: (Connection) -> Unit
    ): Q02AttemptDecision {
        check(outcome !is Q02AttemptDecision.Pending)
        val recorded = settle(key, outcome, {}, authorize)
        afterCommit()
        return recorded
    }

    // Compatibility observation used by earlier tests: absence of a success result is NOT a negative decision.
    fun lookup(attempt: String, digest: String): Q02JournalResult? =
        (find(attempt, digest) as? Q02AttemptDecision.Applied)?.result

    fun find(attempt: String, digest: String): Q02AttemptDecision? = transaction { it.journalFind(attempt, digest) }

    fun visible(read: () -> A3State): Q02VisibleRead = try {
        transaction { it.journalView(read) }
    } catch (_: Q02JournalUnknown) {
        Q02VisibleRead.AwaitingReconciliation("w-history")
    }

    private fun settle(
        key: Q02AttemptKey,
        next: Q02AttemptDecision,
        beforeCommit: () -> Unit,
        authorizeInTransaction: (Connection) -> Unit = {}
    ): Q02AttemptDecision {
        val transition = transaction { db ->
            val previous = checkNotNull(db.journalFind(key.attempt, key.digest)) { "Missing original intent" }
            check(previous.generation() == key.generation) { "Generation mismatch" }
            val contradictory = previous !is Q02AttemptDecision.Pending && previous != next
            authorizeInTransaction(db) // W admission and revocation share this BEGIN IMMEDIATE with the outcome.
            when {
                previous is Q02AttemptDecision.Pending -> db.journalStore(key, next)
                contradictory -> db.journalUpdate("INSERT INTO conflicts VALUES (?,?)", key.attempt, next.toString())
            }
            beforeCommit()
            contradictory to if (previous is Q02AttemptDecision.Pending) next else previous
        }
        // Throw AFTER the conflict marker commits, so a retry/restart cannot silently discard the contradiction.
        if (transition.first) throw Q02JournalConflict(key.attempt)
        return transition.second
    }

    internal fun <T> transaction(block: (Connection) -> T): T = try {
        a4Connection(path).use { db -> trust.transaction(db, block) }
    } catch (failure: SQLException) {
        if (trust.profile == Q02JournalProfile.Legacy || failure.errorCode == 5) throw failure
        throw Q02JournalUnknown() // mode=rw never creates a missing journal.
    }
}

private fun initializeResultJournal(db: Connection) {
    db.a3Sql("PRAGMA journal_mode=DELETE")
    db.a3Sql("PRAGMA synchronous=FULL")
    db.a3Sql("""CREATE TABLE attempts (
        attempt TEXT PRIMARY KEY, digest TEXT NOT NULL, generation INTEGER NOT NULL,
        command_id TEXT NOT NULL UNIQUE, operation_id TEXT NOT NULL UNIQUE, intent TEXT NOT NULL UNIQUE,
        resource TEXT NOT NULL, status TEXT NOT NULL CHECK(status IN ('INTENT','RESULT','REFUSED')),
        actor TEXT, appointment TEXT, value INTEGER, revision INTEGER, proof_store TEXT, barrier TEXT,
        CHECK((status='INTENT' AND actor IS NULL AND appointment IS NULL AND value IS NULL AND revision IS NULL
               AND proof_store IS NULL AND barrier IS NULL)
           OR (status='RESULT' AND actor IS NOT NULL AND appointment IS NOT NULL AND value IS NOT NULL
               AND revision IS NOT NULL AND proof_store IS NULL AND barrier IS NULL)
           OR (status='REFUSED' AND actor IS NULL AND appointment IS NULL AND value IS NULL AND revision IS NULL
               AND proof_store IS NOT NULL AND barrier IS NOT NULL)))""")
    db.a3Sql("CREATE TABLE conflicts (attempt TEXT NOT NULL REFERENCES attempts(attempt), proposed TEXT NOT NULL)")
    db.a3Sql("""CREATE TRIGGER terminal_immutable BEFORE UPDATE ON attempts WHEN OLD.status!='INTENT'
        BEGIN SELECT RAISE(ABORT,'Terminal result is immutable'); END""")
    db.a3Sql("""CREATE TRIGGER binding_immutable BEFORE UPDATE OF
        attempt,digest,generation,command_id,operation_id,intent,resource ON attempts
        BEGIN SELECT RAISE(ABORT,'Attempt binding is immutable'); END""")
}
