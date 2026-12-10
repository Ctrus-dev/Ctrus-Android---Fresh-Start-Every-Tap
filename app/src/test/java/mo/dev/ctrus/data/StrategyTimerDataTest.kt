package mo.dev.ctrus.data

import mo.dev.ctrus.strategy.StrategyIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class StrategyTimerDataTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private fun at(hour: Int, minute: Int, second: Int = 0) =
        ZonedDateTime.of(2026, 12, 10, hour, minute, second, 0, zone).toInstant().toEpochMilli()

    @Test
    fun endLaterTodayEndsToday() {
        assertEquals(40 * 60_000L, StrategyTimerData.millisUntil(LocalTime.of(18, 0), at(17, 20), zone))
        // Mid-minute starts still end on the minute.
        assertEquals(39 * 60_000L + 30_000, StrategyTimerData.millisUntil(LocalTime.of(18, 0), at(17, 20, 30), zone))
    }

    @Test
    fun endAlreadyGoneEndsTomorrow() {
        assertEquals(23 * 3_600_000L, StrategyTimerData.millisUntil(LocalTime.of(17, 0), at(18, 0), zone))
        assertEquals(24 * 3_600_000L, StrategyTimerData.millisUntil(LocalTime.of(18, 0), at(18, 0), zone))
    }

    @Test
    fun onlyCtrusNfcHasAnEndTime() {
        val data = StrategyTimerData.forEndTime(LocalTime.of(7, 30))
        val nfc = BlockedProfileEntity(name = "A", blockingStrategyId = StrategyIds.NFC, strategyData = data)
        assertEquals(LocalTime.of(7, 30), nfc.nfcEndTime)
        assertNull(nfc.copy(blockingStrategyId = StrategyIds.NFC_MANUAL).nfcEndTime)
        assertNull(nfc.copy(strategyData = null).nfcEndTime)
        assertNull(StrategyTimerData.forEndTime(null))
    }
}
