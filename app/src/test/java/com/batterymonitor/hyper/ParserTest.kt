package com.batterymonitor.hyper

import com.batterymonitor.hyper.collect.BatteryStatsParser
import com.batterymonitor.hyper.collect.DumpLineFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class ParserTest {

    private val sample = """
DUMP OF SERVICE batterystats:
Battery History (1% used, 115KB used of 8192KB total, 0% free)
  Estimated power use (mAh):
    Capacity: 5000, Computed drain: 123.45, actual drain: 110.5-115.2
    Global
      screen: 52.31 [power_profile] apps: 12.34 duration: 2h 10m 5s 123ms 
      cpu: 30.12 [power_profile] apps: 18.5 duration: 5h 2m 0s 0ms 
      mobile_radio: 14.2 [power_profile] apps: 3.1 duration: 1h 0m 0s 0ms 
      wakelock: 5.5 [power_profile] apps: 2.0 duration: 30m 0s 0ms 
    UID u0a101: 25.3 fg: 12.1 bg: 5.2 fgs: 3.0 cached: 0.4 ( cpu: 10.0 screen: 15.3 ) 
    UID 1000: 8.7 fg: 1.0 bg: 2.0 fgs: 2.0 cached: 0.2 ( cpu: 4.0 screen: 4.7 ) 
    User 0: 30.0 fg: 13.1 bg: 7.2 fgs: 5.0 cached: 0.6 ( cpu: 14.0 screen: 20.0 ) 

  Per-app battery stats:
    uid=10101(label=com.example.app) 12h 30m 0s 0ms
  Time on battery: 6h 12m 0s 0ms (100.0%) realtime, 2h 30m 0s 0ms (40.3%) uptime
  Time on battery screen off: 4h 1m 55s 0ms (64.9%) realtime, 20m 0s 0ms (8.0%) uptime
  Total run time: 6h 12m 0s 0ms realtime, 2h 30m 0s 0ms uptime
  Discharge: 412.5 mAh
  Screen off discharge: 300.0 mAh
  Screen on discharge: 112.5 mAh
  Start clock time: 2026-12-17-08-00-00
  Screen on: 2h 10m 5s 123ms (35.0%) 42x, Interactive: 2h 12m 0s 0ms (35.5%)
  Screen brightnesses:
    Dark 1h 0m 0s 0ms
  All kernel wake locks:
  Kernel Wake lock PowerManagerService.WakeLocks: 1h 2m 3s 456ms (12 times) max=1000 realtime
  Kernel Wake lock IPA_WS: 2m 0s 0ms (5 times) realtime

  All partial wake locks:
  Wake lock u0a101 MyJob: 1h 2m 3s 456ms (12 times) max=1000 realtime
  Wake lock 1000 *alarm*:com.google.android.gms: 30m 0s 0ms (3 times) (running for 123ms) realtime

  All wakeup reasons:
  Wakeup reason 1234:qcom_rx: 0ms (0 times) realtime

  Bluetooth total: 0ms
  """.trimIndent()

    @Test
    fun parsesBatteryStats() {
        val d = BatteryStatsParser.parseBatteryStats(sample)
        assertEquals(5000.0, d.capacityMah ?: -1.0, 0.001)
        assertEquals(123.45, d.computedDrainMah ?: -1.0, 0.001)
        assertEquals(110.5, d.actualDrainMah ?: -1.0, 0.001)
        assertEquals(412.5, d.dischargeMah ?: -1.0, 0.001)
        assertEquals(6 * 3600_000L + 12 * 60_000L, d.realtimeOnBatteryMs)
        assertEquals(2 * 3600_000L + 30 * 60_000L, d.uptimeOnBatteryMs)
        assertEquals((372.0 - 150.0) / 372.0 * 100.0, d.deepSleepPct ?: -1.0, 0.01)
        assertEquals(2 * 3600_000L + 10 * 60_000L + 5_123L, d.screenOnMs)
        val expectedStart = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).parse("2026-12-17-08-00-00")!!.time
        assertEquals(expectedStart, d.statsStartTs)
        assertTrue(d.hasEstimatedPower)
        assertTrue(d.valid)

        assertEquals(4, d.components.size)
        val screen = d.components.first { it.id == "screen" }
        assertEquals(52.31, screen.deviceMah, 0.001)
        assertEquals(12.34, screen.appsMah, 0.001)
        assertEquals(2 * 3600_000L + 10 * 60_000L + 5_123L, screen.durationMs)

        assertEquals(2, d.uids.size)
        val uid = d.uids.first { it.uid == 10101 }
        assertEquals(25.3, uid.totalMah, 0.001)
        assertEquals(12.1, uid.fgMah, 0.001)
        assertEquals(5.2, uid.bgMah, 0.001)
        assertEquals(3.0, uid.fgsMah, 0.001)
        assertEquals(0.4, uid.cachedMah, 0.001)
        assertEquals(10.0, uid.components["cpu"] ?: -1.0, 0.001)
        assertEquals(15.3, uid.components["screen"] ?: -1.0, 0.001)
        val sys = d.uids.first { it.uid == 1000 }
        assertEquals(8.7, sys.totalMah, 0.001)

        assertEquals(2, d.partialWakeLocks.size)
        val wl = d.partialWakeLocks.first { it.uid == 10101 }
        assertEquals("MyJob", wl.name)
        assertEquals(12, wl.count)
        assertEquals(3600_000L + 2 * 60_000L + 3_456L, wl.durationMs)
        val wl2 = d.partialWakeLocks.first { it.uid == 1000 }
        assertEquals("*alarm*:com.google.android.gms", wl2.name)
        assertEquals(3, wl2.count)
        assertEquals(30 * 60_000L, wl2.durationMs)

        assertEquals(2, d.kernelWakeLocks.size)
        assertEquals("PowerManagerService.WakeLocks", d.kernelWakeLocks[0].name)
        assertEquals(12, d.kernelWakeLocks[0].count)
        assertEquals(3600_000L + 2 * 60_000L + 3_456L, d.kernelWakeLocks[0].durationMs)
        assertEquals(1, d.wakeupReasons.size)
        assertEquals("1234:qcom_rx", d.wakeupReasons[0].name)
    }

    @Test
    fun parsesCommaDecimals() {
        val text = """
  Estimated power use (mAh):
    Capacity: 5000, Computed drain: 123,45, actual drain: 110,5-115,2
    Global
      screen: 52,31 [power_profile] apps: 12,34 duration: 1h 0m 0s 0ms 
      cpu: 30,12 [power_profile] apps: 18,5 duration: 2h 0m 0s 0ms 
    UID u0a101: 25,3 fg: 12,1 bg: 5,2 fgs: 3,0 cached: 0,4 ( cpu: 10,0 screen: 15,3 ) 
    """.trimIndent()
        val d = BatteryStatsParser.parseBatteryStats(text)
        assertEquals(5000.0, d.capacityMah ?: -1.0, 0.001)
        assertEquals(123.45, d.computedDrainMah ?: -1.0, 0.001)
        assertEquals(110.5, d.actualDrainMah ?: -1.0, 0.001)
        val screen = d.components.first { it.id == "screen" }
        assertEquals(52.31, screen.deviceMah, 0.001)
        assertEquals(12.34, screen.appsMah, 0.001)
        val uid = d.uids.first()
        assertEquals(10101, uid.uid)
        assertEquals(25.3, uid.totalMah, 0.001)
        assertEquals(15.3, uid.components["screen"] ?: -1.0, 0.001)
    }

    @Test
    fun parsesUidTokens() {
        assertEquals(10101, BatteryStatsParser.parseUidToken("u0a101"))
        assertEquals(1000, BatteryStatsParser.parseUidToken("1000"))
        assertEquals(1010050, BatteryStatsParser.parseUidToken("u10a50"))
        assertEquals(90005, BatteryStatsParser.parseUidToken("u0i5"))
        assertEquals(-1, BatteryStatsParser.parseUidToken("garbage"))
    }

    @Test
    fun parsesDurations() {
        assertEquals(3_600_000L + 2 * 60_000L + 3_456L, BatteryStatsParser.parseDurationMs("1h 2m 3s 456ms "))
        assertEquals(86_400_000L, BatteryStatsParser.parseDurationMs("1d 0h 0m 0s 0ms "))
        assertEquals(0L, BatteryStatsParser.parseDurationMs("0ms "))
        assertEquals(500L, BatteryStatsParser.parseDurationMs("500ms"))
    }

    /** Android 15-17 / HyperOS 4 layout: per-state component sub-blocks and "key=value" UID rows. */
    private val sampleAndroid17 = """
DUMP OF SERVICE batterystats:
  Statistics since last charge:
    Time on battery: 4h 39m 41s 186ms (92,9%) realtime, 2h 4m 48s 613ms (44,6%) uptime
    Discharge: 1265 mAh
    Start clock time: 2026-12-17-16-34-08
    Screen on: 1h 27m 27s 345ms (31,3%) 44x, Interactive: 1h 25m 48s 697ms (30,7%)
    Estimated power use (mAh):
      Capacity: 5766, Computed drain: 1171, actual drain: 1171
      Global
      screen: 183 apps: 183
      cpu: 643 apps: 641 duration: 2h 27m 15s 516ms 
      bluetooth: 0.981 apps: 0.784
      wakelock: 4.85 apps: 4.84 duration: 36m 1s 338ms 
      phone: 0.982 apps: 0
        (on battery, screen on)
        screen: 173 apps: 173
        cpu: 407 apps: 407 duration: 1h 17m 23s 972ms 
        bluetooth: 0.477 apps: 0.401
        (not on battery, screen off/doze)
        cpu: 28.7 apps: 28.5 duration: 9m 1s 231ms 
        wakelock: 0.0162 apps: 0.0162 duration: 7s 241ms 
    UID 1000: 237 bg: 224
        screen=13.2 cpu=219 cpu:bg=219 audio=0.0855 (9s 383ms) audio:bg=0.0855 (9s 383ms) wakelock=0.0428 (1m 8s 160ms) wakelock:bg=0.0428 (1m 8s 160ms)
        (on battery, screen on) screen=13.1 cpu=134 cpu:bg=134 wakelock=0.0123 (17s 898ms)
    UID u0a389: 152 fg: 65.2 (29m 45s 939ms) bg: 17.9 (21m 56s 970ms) cached: 4.62 (14m 36s 367ms)
        screen=64.3 cpu=61.5 cpu:fg=41.1 cpu:bg=15.9 cpu:cached=4.54 audio=13.4 (24m 35s 493ms) audio:fg=12.1 (22m 9s 79ms) wakelock=0.001
        (on battery, screen on) screen=61.1 cpu=54.1 cpu:fg=41.1 audio=13.0 (23m 55s 423ms)
  All kernel wake locks:
  Kernel Wake lock PowerManagerService.WakeLocks: 23m 56s 860ms (819 times) realtime

  All partial wake locks:
  Wake lock u0a372 AudioMix: 3h 0m 3s 856ms (0 times) max=11533841 actual=11533841 (running for 11533841ms) realtime
  Wake lock u0a357 NetworkLocationLocator realtime

  All wakeup reasons:
  Wakeup reason 626 wlan0: 4m 55s 914ms (221 times) realtime
  """.trimIndent()

    @Test
    fun parsesAndroid17Format() {
        val d = BatteryStatsParser.parseBatteryStats(sampleAndroid17)
        assertTrue(d.valid)
        assertTrue(d.hasEstimatedPower)
        assertEquals(5766.0, d.capacityMah ?: -1.0, 0.001)
        assertEquals(1171.0, d.computedDrainMah ?: -1.0, 0.001)
        assertEquals(1265.0, d.dischargeMah ?: -1.0, 0.001)

        // Per-state sub-blocks ("(on battery, screen on)" etc.) must not duplicate or override globals.
        assertEquals(5, d.components.size)
        assertEquals(5, d.components.map { it.id }.toSet().size)
        val screen = d.components.first { it.id == "screen" }
        assertEquals(183.0, screen.deviceMah, 0.001)
        assertEquals(183.0, screen.appsMah, 0.001)
        val cpu = d.components.first { it.id == "cpu" }
        assertEquals(643.0, cpu.deviceMah, 0.001)
        assertEquals(2 * 3600_000L + 27 * 60_000L + 15_516L, cpu.durationMs)
        assertEquals(4.85, d.components.first { it.id == "wakelock" }.deviceMah, 0.001)

        assertEquals(2, d.uids.size)
        val sys = d.uids.first { it.uid == 1000 }
        assertEquals(237.0, sys.totalMah, 0.001)
        assertEquals(0.0, sys.fgMah, 0.001)
        assertEquals(224.0, sys.bgMah, 0.001)
        assertEquals(0.0, sys.cachedMah, 0.001)
        assertEquals(13.2, sys.components["screen"] ?: -1.0, 0.001)
        assertEquals(219.0, sys.components["cpu"] ?: -1.0, 0.001)
        assertEquals(0.0855, sys.components["audio"] ?: -1.0, 0.001)
        assertEquals(0.0428, sys.components["wakelock"] ?: -1.0, 0.001)
        assertFalse(sys.components.containsKey("bg"))
        assertFalse(sys.components.containsKey("cached"))

        val app = d.uids.first { it.uid == 10389 }
        assertEquals(152.0, app.totalMah, 0.001)
        assertEquals(65.2, app.fgMah, 0.001)
        assertEquals(17.9, app.bgMah, 0.001)
        assertEquals(0.0, app.fgsMah, 0.001)
        assertEquals(4.62, app.cachedMah, 0.001)
        assertEquals(64.3, app.components["screen"] ?: -1.0, 0.001)
        assertEquals(61.5, app.components["cpu"] ?: -1.0, 0.001)
        assertEquals(13.4, app.components["audio"] ?: -1.0, 0.001)
        assertEquals(0.001, app.components["wakelock"] ?: -1.0, 0.0001)
        assertFalse(app.components.containsKey("fg"))

        assertEquals(1, d.partialWakeLocks.size)
        assertEquals("AudioMix", d.partialWakeLocks[0].name)
        assertEquals(3 * 3600_000L + 3_856L, d.partialWakeLocks[0].durationMs)
        assertEquals(1, d.kernelWakeLocks.size)
        assertEquals(819, d.kernelWakeLocks[0].count)
        assertEquals(1, d.wakeupReasons.size)
        assertEquals("626 wlan0", d.wakeupReasons[0].name)
        assertEquals(221, d.wakeupReasons[0].count)
    }

    @Test
    fun dumpLineFilterDropsBatteryHistory() {
        val f = DumpLineFilter()
        assertTrue(f.accept("DUMP OF SERVICE batterystats:"))
        assertTrue(f.accept("Battery History [Format: 2] (102% used, 4178KB used of 4096KB, 618 strings using 32KB):"))
        assertFalse(f.accept("  12-13 07:30:19.624 TIME: 2026-12-13-07-30-19"))
        assertFalse(f.accept("  12-17 21:35:16.302 057"))
        assertFalse(f.accept(""))
        assertTrue(f.accept("Per-PID Stats:"))
        assertTrue(f.accept("  PID 0 wake time: +7s559ms"))
        assertTrue(f.accept("Statistics since last charge:"))
        assertTrue(f.accept("  Time on battery: 4h 39m 41s 186ms (92,9%) realtime, 2h 4m 48s 613ms (44,6%) uptime"))
        assertTrue(f.accept("  Estimated power use (mAh):"))
        assertTrue(f.accept("    Capacity: 5766, Computed drain: 1171, actual drain: 1171"))

        // Legacy layout: an indented marker directly under the history header ends the skip.
        val g = DumpLineFilter()
        assertTrue(g.accept("Battery History (1% used, 115KB used of 8192KB total, 0% free)"))
        assertTrue(g.accept("  Estimated power use (mAh):"))
        assertTrue(g.accept("    Capacity: 5000, Computed drain: 123.45, actual drain: 110.5-115.2"))
    }

    @Test
    fun parsesPower() {
        val text = """
POWER MANAGER (dumpsys power)

  mWakefulness=Awake
  mWakefulnessChanging=false
  Display Power: state=ON
  mHoldingDisplaySuspendBlocker=true
Display Power: state=ON
Wake Locks: size=2
  PARTIAL_WAKE_LOCK  'MyJob' ACQ=-1h2m3s456ms (uid=10101, pid=1234) Cnt=1
  PARTIAL_WAKE_LOCK  '*alarm*/com.example' ACQ=-5m0s0ms (uid=1000, pid=555) Cnt=2
Suspend Blockers: size=1
  mBlockCount=1

mDozeScreenState=ON
        """.trimIndent()
        val p = BatteryStatsParser.parsePower(text)
        assertEquals("Awake", p.wakefulness)
        assertEquals("ON", p.displayState)
        assertEquals(2, p.activeWakeLocks.size)
        assertEquals("MyJob", p.activeWakeLocks[0].name)
        assertEquals(10101, p.activeWakeLocks[0].uid)
        assertEquals("PARTIAL_WAKE_LOCK", p.activeWakeLocks[0].type)
        assertEquals("*alarm*/com.example", p.activeWakeLocks[1].name)
        assertEquals(1000, p.activeWakeLocks[1].uid)
        assertEquals(1, p.suspendBlockers.size)
        assertNotNull(p)
    }
}
