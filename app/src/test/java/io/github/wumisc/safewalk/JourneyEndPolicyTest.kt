package io.github.wumisc.safewalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 【5.7.21】行程结束状态机：火车/飞机/汽车三种场景都要能判出来，也要能被不该算的东西挡住。
 *
 * 这些用例全部是「用户真机上会遇到的情况」：高速上一个收费站、隧道里断档十分钟、
 * 高铁跑了半小时才停、出租车在楼下等了五分钟。
 */
class JourneyEndPolicyTest {

    private val t0 = 1_700_000_000_000L

    /** 按 30 秒一个采样灌数据，返回策略实例 */
    private fun feed(
        policy: JourneyEndPolicy,
        seconds: Long,
        kmh: Float,
        deltaKmPerSample: Double = 0.0,
        startAt: Long = t0,
        accuracy: Float = 30f
    ): Long {
        var ts = startAt
        var left = seconds
        while (left > 0) {
            policy.onSample(kmh, accuracy, deltaKmPerSample, ts)
            ts += 30_000L
            left -= 30
        }
        return ts
    }

    @Test
    fun `高速公路跑四十分钟后停稳 → 汽车行程结束`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 40 * 60L, 70f, 0.55)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        val e = p.poll()
        assertEquals(JourneyEndPolicy.Kind.CAR, e?.kind)
        assertTrue(e!!.distanceKm > 40.0)
    }

    @Test
    fun `高铁持续一小时 → 判成到站而不是开车`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 60 * 60L, 250f, 2.0)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        val e = p.poll()
        assertEquals(JourneyEndPolicy.Kind.RAIL, e?.kind)
    }

    @Test
    fun `飞机巡航后落地 → 判成落地`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 30 * 60L, 700f, 5.8)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        val e = p.poll()
        assertEquals(JourneyEndPolicy.Kind.AIR, e?.kind)
    }

    @Test
    fun `只在楼下挪了两分钟车 → 不提醒`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 2 * 60L, 30f, 0.2)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertNull(p.poll())
    }

    @Test
    fun `跑了很久但只挪了三公里以内的高速堵车 → 不提醒`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 20 * 60L, 25f, 0.05)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertNull(p.poll())
    }

    @Test
    fun `红灯停一分半又起步 → 不算到达`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 20 * 60L, 80f, 0.6)
        ts = feed(p, 90L, 0f, 0.0, startAt = ts)
        ts = feed(p, 10 * 60L, 80f, 0.6, startAt = ts)
        assertNull(p.poll())
        assertTrue(p.inJourney)
    }

    @Test
    fun `定位精度太差的点直接丢掉，不能伪造出速度`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 30 * 60L, 90f, 5.0, accuracy = 900f)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts, accuracy = 900f)
        assertNull(p.poll())
        assertFalse(p.inJourney)
    }

    @Test
    fun `隧道断档十分钟不算停稳，也不清零`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 25 * 60L, 250f, 2.0)
        // 十分钟没有采样
        ts += 10 * 60_000L
        p.onSample(250f, 30f, 2.0, ts)
        ts += 30_000L
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertEquals(JourneyEndPolicy.Kind.RAIL, p.poll()?.kind)
    }

    @Test
    fun `取走一次事件后不会重复触发`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 40 * 60L, 70f, 0.55)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertTrue(p.poll() != null)
        assertNull(p.poll())
    }

    // ------------------------------------------------------ 5.7.23 车票提示

    @Test
    fun `有车票提示时 慢速列车停稳也判到站`() {
        // C/K/T 字头跑 65 km/h，按速度只算车程；短信说这趟是火车 → 判到站
        val p = JourneyEndPolicy()
        p.setRailHint(true)
        var ts = feed(p, 40 * 60L, 65f, 0.55)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertEquals(JourneyEndPolicy.Kind.RAIL, p.poll()?.kind)
    }

    @Test
    fun `没有车票提示时 同样速度判车程`() {
        val p = JourneyEndPolicy()
        var ts = feed(p, 40 * 60L, 65f, 0.55)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertEquals(JourneyEndPolicy.Kind.CAR, p.poll()?.kind)
    }

    @Test
    fun `车票提示不会把已判定的航空降级`() {
        val p = JourneyEndPolicy()
        p.setRailHint(true)
        var ts = feed(p, 40 * 60L, 700f, 5.8)
        ts = feed(p, 150L, 0f, 0.0, startAt = ts)
        assertEquals(JourneyEndPolicy.Kind.AIR, p.poll()?.kind)
    }
}
