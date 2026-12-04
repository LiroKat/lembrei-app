package br.com.lembrei.domain

import kotlin.test.*

class SyncTest {
    @Test fun duplicateCannotApplyTwiceAndConflictDoesNotOverwrite() {
        val gate = CommandGate()
        val c = AdminCommand("command", "admin", "entity", 1, 1, 500)
        assertEquals(CommandResult.APPLIED, gate.apply(c, true, true, 1, 100))
        assertEquals(CommandResult.DUPLICATE, gate.apply(c, true, true, 2, 100))
        assertEquals(CommandResult.CONFLICT, gate.apply(c.copy(id="other", counter=2), true, true, 2, 100))
    }
    @Test fun revokedForgedExpiredAndReplayCommandsAreRejected() {
        val gate = CommandGate()
        val c = AdminCommand("command", "admin", "entity", 1, 1, 500)
        assertEquals(CommandResult.DENIED, gate.apply(c, false, true, 1, 100))
        assertEquals(CommandResult.DENIED, gate.apply(c, true, false, 1, 100))
        assertEquals(CommandResult.EXPIRED, gate.apply(c, true, true, 1, 501))
        assertEquals(CommandResult.APPLIED, gate.apply(c, true, true, 1, 100))
        assertEquals(CommandResult.REPLAY, gate.apply(c.copy(id="replay"), true, true, 1, 100))
    }
}
