package sotaos.test.genesis

import java.sql.Connection

internal class Q02SourceUnknown : IllegalStateException("S history does not match the independent observation")

/** An unforgeable-in-this-model scope owns one connection/thread until its surrounding transaction ends. */
internal class Q02SourceTransaction private constructor(private val db: Connection, private val trust: A3Trust) {
    private val owner = Thread.currentThread()
    private var active = true
    private val sql = Q02SqliteQueries(db)

    fun inspect(): A3State { requireOwner(); return sql.inspect() }
    fun generation(): Long { requireOwner(); return db.a3Number("SELECT generation FROM executor") }
    fun verify(command: A3Command) { requireOwner(); trust.verify(command) }
    fun requireRead(message: String) { requireOwner(); check(trust.mayReadReceipts) { message } }

    fun apply(command: A3Command, key: Q02AttemptKey): A3Receipt {
        requireOwner()
        trust.verify(command)
        check(key.digest == command.digest() && key.generation == generation())
        // Registration joins this transaction; it must neither COMMIT nor change S before the history check.
        sql.update("INSERT INTO write_attempts VALUES (?,?,?,'OPEN',NULL)", key.attempt, key.digest, key.generation)
        Q02WriteAuthority(db).requireOpen(key)
        val existing = sql.find(command)
        if (existing != null) {
            requireRead("Historical receipt read not authorized")
            return existing
        }
        val authorityRevision = sql.authorize(command, trust.now)
        val resource = sql.resource(command)
        val value = Math.addExact(resource.first, command.delta)
        sql.apply(command, authorityRevision, value)
        val receipt = A3Receipt(command.envelope.id, command.envelope.operationId,
            command.envelope.actor.value, command.envelope.appointmentId, value, resource.second + 1)
        sql.save(command, receipt)
        sql.advanceCheckpoint()
        return receipt // Staged data only: the caller cannot publish it before run() confirms COMMIT.
    }

    fun reconstruct(command: A3Command, key: Q02AttemptKey): Q02SourceOutcome? {
        requireOwner()
        return db.sourceOutcome(command, key)
    }

    private fun requireOwner() { check(Thread.currentThread() === owner && active) { "Inactive or foreign S scope" } }

    companion object {
        fun <T> run(
            db: Connection,
            expected: Q02SourceEvidence,
            trust: A3Trust,
            hooks: Q02SourceHooks = Q02SourceHooks(),
            action: (Q02SourceTransaction) -> T
        ): T = db.a3Transaction(A3Hooks(beforeCommit = hooks.beforeCommit, afterCommit = hooks.afterLocalCommit)) {
            if (db.sourceEvidence() != expected) throw Q02SourceUnknown()
            val scope = Q02SourceTransaction(db, trust)
            try {
                hooks.afterObservation() // The BEGIN IMMEDIATE write reservation is still owned here.
                action(scope)
            } finally {
                scope.active = false
            }
        }
    }
}
