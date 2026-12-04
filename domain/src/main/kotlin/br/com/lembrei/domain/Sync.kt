package br.com.lembrei.domain

data class AdminCommand(val id: String, val adminId: String, val entityId: String,
    val baseRevision: Long, val counter: Long, val expiresAt: Long)
enum class CommandResult { APPLIED, DUPLICATE, CONFLICT, DENIED, EXPIRED, REPLAY }
class CommandGate {
    private val applied = mutableSetOf<String>()
    private val counters = mutableMapOf<String, Long>()
    // shortcut: in-memory reference gate, production adapters must persist this state in the same transaction as the mutation.
    @Synchronized fun apply(command: AdminCommand, authorized: Boolean, signatureValid: Boolean, revision: Long, now: Long): CommandResult {
        if (!authorized || !signatureValid) return CommandResult.DENIED
        if (command.expiresAt <= now) return CommandResult.EXPIRED
        if (command.id in applied) return CommandResult.DUPLICATE
        if (command.counter <= (counters[command.adminId] ?: 0)) return CommandResult.REPLAY
        if (command.baseRevision != revision) return CommandResult.CONFLICT
        counters[command.adminId] = command.counter
        applied += command.id
        return CommandResult.APPLIED
    }
}
