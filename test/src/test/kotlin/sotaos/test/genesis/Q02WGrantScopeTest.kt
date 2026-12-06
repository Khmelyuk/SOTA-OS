package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02WGrantScopeTests() {
    test("Q02 W protected endpoint cannot omit authorization through the earlier journal or gateway") {
        Q02WFixture().use { f ->
            shouldThrow<IllegalStateException> { f.visibility.journal.refuse(f.proof) }
            f.visibility.gateway(1).use { gate ->
                shouldThrow<IllegalStateException> { gate.reconcileRefusal(f.visibility.x, "attempt-x") }
            }
            f.visibility.assertIntent()
            f.visibility.assertNoEffect()
        }
    }
    val changes = listOf(
        "issuer competence" to "UPDATE w_issuers SET may_delegate=0",
        "issuer store scope" to "UPDATE w_issuers SET store_id='other'",
        "issuer action scope" to "UPDATE w_issuers SET action='read'",
        "delegate identity" to "UPDATE w_grants SET actor='other'",
        "store scope" to "UPDATE w_grants SET store_id='other'",
        "attempt scope" to "UPDATE w_grants SET attempt='other'",
        "command digest" to "UPDATE w_grants SET digest='other'",
        "generation scope" to "UPDATE w_grants SET generation=2",
        "action scope" to "UPDATE w_grants SET action='read'",
        "not-yet-valid grant" to "UPDATE w_grants SET valid_from=11",
        "expired grant" to "UPDATE w_state SET now=60",
        "grant exceeds source duration" to "UPDATE w_grants SET valid_until=61"
    )
    for ((name, sql) in changes) {
        test("Q02 W checks $name in the outcome transaction after successful gateway preflight") {
            Q02WFixture().use { f ->
                var preflightPassed = false
                var finalCheckPassed = false
                shouldThrow<IllegalStateException> {
                    f.journal.finalizeRefusal(f.proof, afterGatewayCheck = {
                        preflightPassed = true
                        f.mutateW(sql) // Separate connection, committed before the final W write transaction.
                    }, afterWValidation = { finalCheckPassed = true })
                }
                preflightPassed shouldBe true
                finalCheckPassed shouldBe false
                f.visibility.assertIntent()
                f.visibility.assertNoEffect()
                f.visibility.gateway(1).use { gate ->
                    gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                    shouldThrow<Q02Unreconciled> { gate.execute(f.visibility.x, "attempt-x") }
                }
            }
        }
    }
}
