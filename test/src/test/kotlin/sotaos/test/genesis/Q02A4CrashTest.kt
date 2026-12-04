package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02A4CrashTests() {
    test("A4 forced JVM death with prepared rows before COMMIT leaves no effect operation or receipt") {
        Q02SqliteFixture().use { f ->
            Q02A4Child(f).killAt("BEFORE_COMMIT")
            f.ready().use { reopened ->
                reopened.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                reopened.reconcile(f.command) shouldBe null
                reopened.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
            }
        }
    }

    test("A4 forced JVM death after COMMIT before reply preserves original receipt and exact replay") {
        Q02SqliteFixture().use { f ->
            Q02A4Child(f).killAt("AFTER_COMMIT")
            f.ready(1).use { reopened ->
                val expected = A3Receipt(f.command.envelope.id, f.command.envelope.operationId,
                    "founder-1", "R1", 1, 1)
                reopened.reconcile(f.command) shouldBe expected
                repeat(2) { reopened.execute(f.command) shouldBe expected }
                reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
            }
            f.ready(1).use { reopened ->
                reopened.reconcile(f.command)?.appointment shouldBe "R1"
                reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
            }
        }
    }
}
