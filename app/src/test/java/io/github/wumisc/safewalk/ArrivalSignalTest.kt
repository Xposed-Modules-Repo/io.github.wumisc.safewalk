package io.github.wumisc.safewalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 【5.7.21】到达文案识别：用真机语料锁住。
 *
 * 字符串不是编的：航旅纵横的通知截图（2026-08）里写的是「航班已到达 / 安全抵达…行李转盘」，
 * 12306 实际推的是「列车发车提醒」，页面里才是「列车已到达目的地」，高德是「已到达目的地附近」。
 * 这些差异决定了漏判与误判，必须固定在测试里。
 */
class ArrivalSignalTest {

    @Test
    fun `航旅纵横真实推送 → 航空`() {
        // 截图原文，只截到「行李转…」
        val k = ArrivalSignal.classify(
            true,
            "航班已到达",
            "您关注的CZ3452次航班已于22:23安全抵达深圳宝安T3，比计划晚点18分钟。行李转盘…"
        )
        assertEquals(JourneyEndPolicy.Kind.AIR, k)
    }

    @Test
    fun `备降别处 → 不算到达`() {
        // 真实语料：「航班备降马斯喀特国际机场后延误7小时3分钟到达」
        assertNull(
            ArrivalSignal.classify(
                true, "航班动态", "航班备降马斯喀特国际机场后延误7小时3分钟到达"
            )
        )
    }

    @Test
    fun `12306 真实推送是发车提醒 → 不算到达`() {
        // 截图原文：「列车发车提醒 …距离湛江西站发车时间已不足3小时」
        assertNull(
            ArrivalSignal.classify(
                true, "列车发车提醒", "您好，C6942次列车距离湛江西站发车时间已不足3小时，请提前安排出行时间。"
            )
        )
    }

    @Test
    fun `12306 行程页的列车已到达目的地 判成铁路`() {
        val k = ArrivalSignal.classify(true, "C6942次列车已到达目的地", "请以列车实际运行情况为准")
        assertEquals(JourneyEndPolicy.Kind.RAIL, k)
    }

    @Test
    fun `高德导航结束 → 车程`() {
        val k = ArrivalSignal.classify(true, "高德地图", "已到达目的地附近，本次导航结束")
        assertEquals(JourneyEndPolicy.Kind.CAR, k)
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
    fun `延误与取消都不算到达`() {
        assertNull(ArrivalSignal.classify(true, "航班动态", "CZ3452 航班取消"))
        assertNull(ArrivalSignal.classify(true, "航班动态", "预计延误 2 小时，请耐心等待"))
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
        assertTrue(ArrivalSignal.isKnownPackage("com.umetrip.android.msky.app"))
        assertFalse(ArrivalSignal.isKnownPackage("com.tencent.mm"))
        assertTrue(ArrivalSignal.isTravelLabel("高德地图"))
        assertTrue(ArrivalSignal.isTravelLabel("铁路12306"))
        assertTrue(ArrivalSignal.isTravelLabel("航旅纵横"))
        assertTrue(ArrivalSignal.isTravelLabel("智行火车票"))
        assertFalse(ArrivalSignal.isTravelLabel("微信"))
    }

    // ------------------------------------------------------ 5.7.23 厂商助理通道

    @Test
    fun `智能助理转发 12306 到站 → 铁路`() {
        val k = ArrivalSignal.classifyAssistant(
            "出行助手", "G2597次列车已到达上海虹桥站，欢迎下次乘坐"
        )
        assertEquals(JourneyEndPolicy.Kind.RAIL, k)
    }

    @Test
    fun `助理推的航班到站 → 航空`() {
        val k = ArrivalSignal.classifyAssistant(
            "航班动态", "CZ3452 航班已到达 深圳宝安T3"
        )
        assertEquals(JourneyEndPolicy.Kind.AIR, k)
    }

    @Test
    fun `卡片字段 到达时间 不算已到达`() {
        assertNull(ArrivalSignal.classifyAssistant(
            "出行助手", "G2597 上海虹桥 到达时间 12:30"
        ))
    }

    @Test
    fun `待出行与检票口变更不算到站`() {
        assertNull(ArrivalSignal.classifyAssistant(
            "出行助手", "G2597 待出行 08:00 开 · 检票口 B12"
        ))
        assertNull(ArrivalSignal.classifyAssistant(
            "出行助手", "G2597 检票口变更为 B15，请留意"
        ))
    }

    @Test
    fun `助理的天气快递通知没有车次 → 一律不认`() {
        assertNull(ArrivalSignal.classifyAssistant("天气", "沈阳 已到达 28℃ 多云"))
        assertNull(ArrivalSignal.classifyAssistant("快递", "包裹已到达菜鸟驿站"))
    }

    @Test
    fun `助理包名与应用名都能认`() {
        assertTrue(ArrivalSignal.isAssistantPackage("com.miui.personalassistant"))
        assertTrue(ArrivalSignal.isAssistantPackage("com.huawei.intelligent"))
        assertFalse(ArrivalSignal.isAssistantPackage("com.tencent.mm"))
        assertTrue(ArrivalSignal.isAssistantLabel("智能助理"))
        assertTrue(ArrivalSignal.isAssistantLabel("智慧助手·今天"))
        assertTrue(ArrivalSignal.isAssistantLabel("出行助手"))
        assertFalse(ArrivalSignal.isAssistantLabel("微信"))
    }
}
