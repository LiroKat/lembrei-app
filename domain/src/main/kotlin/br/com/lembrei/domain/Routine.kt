package br.com.lembrei.domain

import java.time.*
import java.text.Normalizer
import java.util.Locale

enum class DoseState { PENDING, NOT_YET, NO_RESPONSE, REPORTED_TAKEN }
enum class DoseAction { CONFIRM, NOT_YET, DISMISS }
data class Occurrence(val id: String, val scheduledAt: Long, val state: DoseState = DoseState.PENDING,
    val confirmedAt: Long? = null, val alertCount: Int = 0, val snoozeUntil: Long? = null) {
    fun respond(action: DoseAction, now: Long): Occurrence = when (action) {
        DoseAction.DISMISS -> this
        DoseAction.CONFIRM -> copy(state = DoseState.REPORTED_TAKEN, confirmedAt = now, snoozeUntil = null)
        DoseAction.NOT_YET -> copy(state = DoseState.NOT_YET, confirmedAt = null)
    }
    fun alerted(limit: Int): Occurrence {
        require(limit in 1..10)
        if (state == DoseState.REPORTED_TAKEN || alertCount >= limit) return this
        val count = alertCount + 1
        return copy(alertCount = count, state = if (count == limit) DoseState.NO_RESPONSE else state)
    }
    fun snooze(now: Long, minutes: Int): Occurrence {
        require(state != DoseState.REPORTED_TAKEN && minutes in setOf(10, 30))
        return copy(snoozeUntil = Math.addExact(now, minutes * 60_000L))
    }
}
fun nextDaily(time: LocalTime, zone: ZoneId, after: Instant): Instant {
    val today = after.atZone(zone).toLocalDate()
    val candidate = today.atTime(time).atZone(zone).toInstant()
    return if (candidate > after) candidate else today.plusDays(1).atTime(time).atZone(zone).toInstant()
}
fun nextOccurrence(time:LocalTime,zone:ZoneId,now:Instant,scheduled:Instant):Instant = nextDaily(time,zone,maxOf(now,scheduled))
fun normalize(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9 ]"), " ")
fun matchesMemory(text: String, query: String): Boolean {
    val stop = setOf("onde", "esta", "estao", "meu", "meus", "minha", "minhas", "o", "a", "os", "as", "guardei")
    val tokens = normalize(query).split(' ').filter { it.isNotBlank() && it !in stop }
    val words = normalize(text).split(' ').toSet()
    return tokens.isNotEmpty() && tokens.all { it in words }
}
