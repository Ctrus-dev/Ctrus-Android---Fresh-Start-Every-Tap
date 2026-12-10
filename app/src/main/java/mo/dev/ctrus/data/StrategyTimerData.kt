package mo.dev.ctrus.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mo.dev.ctrus.strategy.StrategyIds
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Port of StrategyTimerData.swift, trimmed to what Android uses: Ctrus NFC's optional end time
 * (iOS 5db26b4), kept in the profile's `strategyData` as JSON. iOS also stores the minutes until
 * that time when a session starts; here they're worked out from the session's own start instead,
 * which gives the same length without writing to the profile.
 */
@Serializable
data class StrategyTimerData(val endHour: Int? = null, val endMinute: Int? = null) {
    val endTime: LocalTime? get() = if (endHour != null && endMinute != null) LocalTime.of(endHour, endMinute) else null

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(data: String?): StrategyTimerData =
            data?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: StrategyTimerData()

        /** What Ctrus NFC stores: the end time, or nothing to run until scanned. */
        fun forEndTime(time: LocalTime?): String? = time?.let { StrategyTimerData(it.hour, it.minute).encode() }

        /**
         * Milliseconds from [fromEpochMilli] until the clock next reads [time] (a time that has
         * already gone by that day is the next day's), at least a minute — iOS's `minutesUntil`.
         */
        fun millisUntil(time: LocalTime, fromEpochMilli: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
            val from = Instant.ofEpochMilli(fromEpochMilli).atZone(zone)
            var end = from.with(time).withSecond(0).withNano(0)
            if (!end.isAfter(from)) end = end.plusDays(1)
            return maxOf(60_000L, end.toInstant().toEpochMilli() - fromEpochMilli)
        }
    }
}

/** Ctrus NFC's end time, when it has one. */
val BlockedProfileEntity.nfcEndTime: LocalTime?
    get() = if (blockingStrategyId == StrategyIds.NFC) StrategyTimerData.decode(strategyData).endTime else null

/**
 * How long a session started at [sessionStartEpochMilli] runs before it stops on its own, or null
 * when only the Ctrus (or Alarm mode's alarm) ends it. Only Ctrus NFC with an end time has one now:
 * Schedule mode dropped its duration (iOS 5db26b4).
 */
fun BlockedProfileEntity.fixedSessionDurationMillis(sessionStartEpochMilli: Long): Long? =
    nfcEndTime?.let { StrategyTimerData.millisUntil(it, sessionStartEpochMilli) }
