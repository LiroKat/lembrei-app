package br.com.lembrei.domain

data class TrainingState(val level: Int = 1, val hints: Int = 0, val streak: Int = 0) {
    init { require(level in 1..5 && hints in 0..2 && streak in 0..2) }
    fun answer(correct: Boolean): TrainingState = when {
        !correct && hints == 2 -> TrainingState(level = (level - 1).coerceAtLeast(1))
        !correct -> copy(hints = hints + 1, streak = 0)
        hints > 0 -> copy(hints = 0, streak = 0)
        streak == 2 -> TrainingState(level = (level + 1).coerceAtMost(5))
        else -> copy(streak = streak + 1)
    }
}
data class HelpRequest(val id: String, val deadline: Long, val adminIndex: Int = 0,
    val acceptedBy: String? = null, val unanswered: Boolean = false) {
    fun tick(now: Long, timeout: Long): HelpRequest {
        require(timeout > 0)
        if (acceptedBy != null || unanswered || now < deadline) return this
        return if (adminIndex == 2) copy(unanswered = true)
        else copy(adminIndex = adminIndex + 1, deadline = Math.addExact(now, timeout))
    }
    fun accept(adminId: String): HelpRequest {
        require(adminId.isNotBlank())
        check(!unanswered && acceptedBy == null) { "Pedido já atendido ou encerrado" }
        return copy(acceptedBy = adminId)
    }
}
