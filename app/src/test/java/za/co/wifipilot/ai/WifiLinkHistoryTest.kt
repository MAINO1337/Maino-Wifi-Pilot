package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiLinkHistoryTest {
    private fun sample(time: Long, rssi: Int, state: SmartConnectivityPolicy.WifiState =
        SmartConnectivityPolicy.WifiState.INTERNET_OK) =
        WifiLinkHistory.Sample(time, rssi, state)

    @Test fun encodingRoundTripsWithoutNetworkIdentifiers() {
        val samples = listOf(sample(1_000L, -55), sample(2_000L, -82, SmartConnectivityPolicy.WifiState.NO_INTERNET))
        val encoded = WifiLinkHistory.encode(samples)
        assertEquals(samples, WifiLinkHistory.decode(encoded))
        assertTrue(!encoded.contains("SSID", ignoreCase = true))
        assertTrue(!encoded.contains("BSSID", ignoreCase = true))
    }

    @Test fun malformedHistoryEntriesAreIgnored() {
        val decoded = WifiLinkHistory.decode("broken;1000,-55,INTERNET_OK;2000,not-a-number,NO_INTERNET;3000,-60,UNKNOWN")
        assertEquals(listOf(sample(1_000L, -55)), decoded)
    }

    @Test fun historyIsBoundedToMostRecent288Samples() {
        val samples = (1L..300L).map { sample(it * 1_000L, -60) }
        val encoded = WifiLinkHistory.encode(samples)
        val decoded = WifiLinkHistory.decode(encoded)
        assertEquals(WifiLinkHistory.MAX_SAMPLES, decoded.size)
        assertEquals(13_000L, decoded.first().timestampMs)
        assertEquals(300_000L, decoded.last().timestampMs)
    }

    @Test fun appendReplacesSameTimestampAndKeepsChronologicalOrder() {
        val result = WifiLinkHistory.append(listOf(sample(2_000L, -60), sample(1_000L, -70)), sample(2_000L, -50))
        assertEquals(listOf(sample(1_000L, -70), sample(2_000L, -50)), result)
    }

    @Test fun appendPrunesSamplesOlderThanRolling24HourWindow() {
        val now = 200_000_000L
        val stale = sample(now - WifiLinkHistory.MAX_AGE_MS - 1L, -80)
        val boundary = sample(now - WifiLinkHistory.MAX_AGE_MS, -75)
        val recent = sample(now, -55)
        val result = WifiLinkHistory.append(listOf(stale, boundary), recent)
        assertEquals(listOf(boundary, recent), result)
    }

    @Test fun appendKeepsRecentHistoryWhenWallClockMovesBackwards() {
        val result = WifiLinkHistory.append(
            listOf(sample(50_000L, -60), sample(51_000L, -61)),
            sample(45_000L, -62)
        )
        assertEquals(listOf(sample(45_000L, -62), sample(50_000L, -60), sample(51_000L, -61)), result)
    }

    @Test fun appendDropsCorruptFarFutureTimestampWithoutLosingValidHistory() {
        val now = 10_000_000L
        val valid = sample(now - 60_000L, -65)
        val corruptFuture = sample(now + WifiLinkHistory.MAX_FUTURE_SKEW_MS + 1L, -20)
        val result = WifiLinkHistory.append(listOf(valid, corruptFuture), sample(now, -60))
        assertEquals(listOf(valid, sample(now, -60)), result)
    }

    @Test fun appendPreservesSmallFutureSkewDuringClockRollback() {
        val now = 10_000_000L
        val slightlyFuture = sample(now + 60_000L, -65)
        val result = WifiLinkHistory.append(listOf(slightlyFuture), sample(now, -60))
        assertEquals(listOf(sample(now, -60), slightlyFuture), result)
    }

    @Test fun appendStillEnforcesHardSampleLimit() {
        val samples = (1L..300L).map { sample(it * 60_000L, -60) }
        val result = WifiLinkHistory.append(samples.dropLast(1), samples.last())
        assertEquals(WifiLinkHistory.MAX_SAMPLES, result.size)
        assertEquals(13L * 60_000L, result.first().timestampMs)
    }

    @Test fun validatedInternetScoresHigherThanUnvalidatedWifiAtSameSignal() {
        val good = WifiLinkHistory.analyse(listOf(sample(1_000L, -55)))!!
        val failed = WifiLinkHistory.analyse(listOf(sample(1_000L, -55, SmartConnectivityPolicy.WifiState.NO_INTERNET)))!!
        assertTrue(good.score > failed.score)
        assertEquals(0, good.unvalidatedPercent)
        assertEquals(100, failed.unvalidatedPercent)
    }

    @Test fun weakSignalPercentageUsesMeasurableConnectedSamplesOnly() {
        val summary = WifiLinkHistory.analyse(listOf(
            sample(1_000L, -85),
            sample(2_000L, -55),
            sample(3_000L, -127),
            sample(4_000L, -127, SmartConnectivityPolicy.WifiState.DISCONNECTED)
        ))!!
        assertEquals(50, summary.weakSignalPercent)
    }

    @Test fun weakSignalPercentageIsZeroWhenNoConnectedRssiIsMeasurable() {
        val summary = WifiLinkHistory.analyse(listOf(
            sample(1_000L, -127),
            sample(2_000L, -127, SmartConnectivityPolicy.WifiState.NO_INTERNET),
            sample(3_000L, -127, SmartConnectivityPolicy.WifiState.DISCONNECTED)
        ))!!
        assertEquals(0, summary.weakSignalPercent)
    }

    @Test fun unknownRssiUsesNeutralSignalContributionInsteadOfZero() {
        val validated = WifiLinkHistory.analyse(listOf(sample(1_000L, -127)))!!
        val unvalidated = WifiLinkHistory.analyse(listOf(
            sample(1_000L, -127, SmartConnectivityPolicy.WifiState.NO_INTERNET)
        ))!!
        assertEquals(67, validated.score)
        assertEquals(32, unvalidated.score)
        assertTrue(validated.score > unvalidated.score)
    }

    @Test fun unknownRssiDoesNotCreateFalseSignalTrend() {
        val summary = WifiLinkHistory.analyse((1L..4L).map { sample(it, -127) })!!
        assertEquals(WifiLinkHistory.Trend.STABLE, summary.trend)
    }

    @Test fun detectsImprovingAndDegradingTrends() {
        val improving = listOf(sample(1, -88), sample(2, -85), sample(3, -55), sample(4, -50))
        val degrading = improving.reversed().mapIndexed { index, item -> item.copy(timestampMs = index + 1L) }
        assertEquals(WifiLinkHistory.Trend.IMPROVING, WifiLinkHistory.analyse(improving)!!.trend)
        assertEquals(WifiLinkHistory.Trend.DEGRADING, WifiLinkHistory.analyse(degrading)!!.trend)
    }

    @Test fun trendNeedsAtLeastFourSamples() {
        assertEquals(WifiLinkHistory.Trend.INSUFFICIENT_DATA,
            WifiLinkHistory.analyse(listOf(sample(1, -55), sample(2, -56)))!!.trend)
        assertNull(WifiLinkHistory.analyse(emptyList()))
        assertNotNull(WifiLinkHistory.analyse(listOf(sample(1, -55))))
    }
}
