package io.github.wumisc.safewalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 【5.7.21】到达文案识别：该认的认、该挡的挡。
 *
 * 这条链路最容易翻车的地方不是「认不出」，而是「认错」：把打车接驾、高铁预告
 * 当成到达，用户每次出门都会收一条无意义的提醒。
 */
class ArrivalSignalTest {

    @Test
    fun `高德到达目的地 → 车程结束`() {
        val k = ArrivalSignal.classify(true, "高德地图", "已到达目的地附近，本次导航结束")
        assertEquals(JourneyEndPolicy.Kind.CAR, k)
    }

    @Test
    fun `12306 到站 → 铁路`() {
        val k = ArrivalSignal.classify(true, "铁路12306", "G1234 次列车已到达沈阳北站")
        assertEquals(JourneyEndPolicy.Kind.RAIL, k)
    }

    @Test
    fun `航旅落地 → 航空`() {
        val k = ArrivalSignal.classify(true, "航旅纵横", "CA1234 已降落，本次航班结束")
        assertEquals(JourneyEndPolicy.Kind.AIR, k)
    }

    @Test
    fun `打车司机已到达上车点 → 不算行程结束`() {
        assertNull(ArrivalSignal.classify(true, "司机已到达", "司机已到达上车点，请尽快上车"))
    }

    @Test
    fun `高铁预告前方到站 → 不算到达`() {
        assertNull(ArrivalSignal.classify(true, "铁路12306", "前方到站：沈阳北站，请提前准备下车"))
    }

    @Test
    fun `非出行类应用 → 一律不认`() {
        assertNull(ArrivalSignal.classify(false, "微信", "我到了"))
    }

    @Test
    fun `空通知不认`() {
        assertNull(ArrivalSignal.classify(true, null, null))
        assertNull(ArrivalSignal.classify(true, "", "   "))
    }

    @Test
    fun `已知包名与出行类应用名都算出行应用`() {
        assertTrue(ArrivalSignal.isKnownPackage("com.autonavi.minimap"))
        assertTrue(ArrivalSignal.isKnownPackage("com.MobileTicket"))
        assertFalse(ArrivalSignal.isKnownPackage("com.tencent.mm"))
        assertTrue(ArrivalSignal.isTravelLabel("高德地图"))
        assertTrue(ArrivalSignal.isTravelLabel("铁路12306"))
        assertTrue(ArrivalSignal.isTravelLabel("航旅纵横"))
        assertFalse(ArrivalSignal.isTravelLabel("微信"))
    }
}
