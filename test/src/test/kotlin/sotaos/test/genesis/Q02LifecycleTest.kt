package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class Q02LifecycleTest : FunSpec({
    test("source narrowing denies the whole broad appointment without rewriting history") {
        val f = Q02Fixture()
        val broad = f.appointment.copy(capabilities = setOf(f.read, f.write))
        f.approve(broad)
        f.prototype.appoint(broad.id, f.now)
        val before = f.act()
        val history = f.prototype.representationHistory
        f.mandates[f.mandate.id] = f.mandate.copy(capabilities = setOf(f.read))
        for (capability in listOf(f.read, f.write)) {
            shouldThrow<IllegalStateException> {
                f.prototype.act(f.founder, f.binding, capability, f.now.plusSeconds(1))
            }
        }
        f.prototype.actionHistory shouldBe listOf(before)
        f.prototype.representationHistory shouldBe history
        f.prototype.binding shouldBe f.binding
    }

    test("fresh narrower appointment can replace one invalidated by source narrowing") {
        val f = Q02Fixture()
        f.approve(f.appointment.copy(capabilities = setOf(f.read, f.write)))
        f.prototype.appoint(f.appointment.id, f.now)
        f.mandates[f.mandate.id] = f.mandate.copy(capabilities = setOf(f.read))
        val next = f.replacement()
        f.approve(next)
        val at = next.term.from
        f.prototype.appoint(next.id, at)
        f.act(f.successor, at).representationId shouldBe next.id
        shouldThrow<IllegalStateException> { f.act(f.founder, at) }
        shouldThrow<IllegalStateException> {
            f.prototype.act(f.successor, f.binding, f.write, at)
        }
        f.prototype.representationHistory.map { it.next.capabilities } shouldBe
            listOf(setOf(f.read, f.write), setOf(f.read))
    }

    test("source expansion and renewal cannot expand or prolong an installed appointment") {
        val f = Q02Fixture()
        f.mandates[f.mandate.id] = f.mandate.copy(capabilities = setOf(f.read))
        f.appoint()
        f.mandates[f.mandate.id] = f.mandate.copy(term = Term(f.now, f.now.plusSeconds(200)))
        shouldThrow<IllegalStateException> {
            f.prototype.act(f.founder, f.binding, f.write, f.now.plusSeconds(1))
        }
        shouldThrow<IllegalStateException> { f.act(at = f.appointment.term.until) }
        shouldThrow<IllegalStateException> {
            f.prototype.appoint(f.appointment.id, f.appointment.term.until)
        }
        f.prototype.representationHistory.single().next shouldBe f.appointment
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("withdrawn candidate leaves the current representative and history unchanged") {
        val f = Q02Fixture()
        f.appoint()
        val next = f.replacement()
        f.approve(next)
        f.approvals.remove(next.id)
        shouldThrow<IllegalStateException> { f.prototype.appoint(next.id, next.term.from) }
        f.act(at = next.term.from).representationId shouldBe f.appointment.id
        shouldThrow<IllegalStateException> { f.act(f.successor, next.term.from) }
        f.prototype.representationHistory.size shouldBe 1
    }

    test("source withdrawal blocks actions whether it precedes or follows replacement") {
        for (withdrawFirst in listOf(true, false)) {
            val f = Q02Fixture()
            f.appoint()
            val before = f.act()
            val next = f.replacement()
            f.approve(next)
            if (withdrawFirst) {
                f.mandates.clear()
                shouldThrow<IllegalStateException> { f.prototype.appoint(next.id, next.term.from) }
            } else {
                f.prototype.appoint(next.id, next.term.from)
                f.mandates.clear()
            }
            for (actor in listOf(f.founder, f.successor)) {
                shouldThrow<IllegalStateException> { f.act(actor, next.term.from) }
            }
            f.prototype.actionHistory shouldBe listOf(before)
            f.prototype.representationHistory.size shouldBe if (withdrawFirst) 1 else 2
            f.prototype.binding shouldBe f.binding
        }
    }

    test("withdrawn incumbent needs a separately reviewed replacement with the exact predecessor") {
        val f = Q02Fixture()
        f.appoint()
        f.approvals.remove(f.appointment.id)
        val next = f.replacement()
        val missingPredecessor = next.copy(id = "unlinked", replaces = null)
        f.approve(missingPredecessor)
        shouldThrow<IllegalStateException> {
            f.prototype.appoint(missingPredecessor.id, next.term.from)
        }
        shouldThrow<IllegalStateException> { f.prototype.appoint(next.id, next.term.from) }
        f.approve(next)
        f.prototype.appoint(next.id, next.term.from)
        f.act(f.successor, next.term.from).binding shouldBe f.binding
        shouldThrow<IllegalStateException> { f.act(f.founder, next.term.from) }
        f.prototype.representationHistory.size shouldBe 2
    }

    test("an expired successor never falls back to an unexpired predecessor") {
        val f = Q02Fixture()
        f.appoint()
        val next = f.replacement().copy(term = Term(f.now.plusSeconds(10), f.now.plusSeconds(20)))
        f.approve(next)
        f.prototype.appoint(next.id, next.term.from)
        for (actor in listOf(f.founder, f.successor)) {
            shouldThrow<IllegalStateException> { f.act(actor, next.term.until) }
        }
        shouldThrow<IllegalStateException> {
            f.prototype.appoint(f.appointment.id, next.term.until)
        }
        f.prototype.representationHistory.size shouldBe 2
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("a source record returned under the wrong identity cannot authorize replacement or action") {
        val f = Q02Fixture()
        f.appoint()
        val next = f.replacement()
        f.approve(next)
        for (wrong in listOf(f.mandate.copy(id = "substituted"),
            f.mandate.copy(binding = f.binding.copy(holder = HolderId("other"))))) {
            f.mandates[f.mandate.id] = wrong
            shouldThrow<IllegalStateException> { f.act(at = next.term.from) }
            shouldThrow<IllegalStateException> { f.prototype.appoint(next.id, next.term.from) }
        }
        f.prototype.representationHistory.size shouldBe 1
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("history readers cannot mutate the installed or previous capability sets") {
        val f = Q02Fixture()
        val broad = f.appointment.copy(capabilities = setOf(f.read, f.write))
        f.approve(broad)
        f.prototype.appoint(broad.id, f.now)
        val published = f.prototype.representationHistory.single().next
        shouldThrow<UnsupportedOperationException> {
            (published.capabilities as MutableSet<Capability>).clear()
        }
        f.act().representationId shouldBe broad.id
        val next = f.replacement()
        f.approve(next)
        f.prototype.appoint(next.id, next.term.from)
        val previous = checkNotNull(f.prototype.representationHistory.last().previous)
        shouldThrow<UnsupportedOperationException> {
            (previous.capabilities as MutableSet<Capability>).clear()
        }
        previous.capabilities shouldBe setOf(f.read, f.write)
        f.act(f.successor, next.term.from).representationId shouldBe next.id
    }
})
