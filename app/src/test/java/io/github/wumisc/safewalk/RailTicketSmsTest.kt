package io.github.wumisc.safewalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

/**
 * 【5.7.23】12306 购票短信解析：用真机原文锁住。
 *
 * 短信只写「车次 / 出发站 / 几点开」，没有到达站与到达时间 —— 测试就是防止
 * 哪天凭想象去解析「到达时间」这类不存在的内容。
 */
class RailTicketSmsTest {

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        Calendar.getInstance().apply {
            set(y, mo - 1, d, h, mi, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** 截图原文（姓名已隐去）：12306 真实购票短信 */
    private val REAL_SMS =
        "【铁路12306】订单E295745618，陈女士您已购6月6日G7661次7车11F号，" +
            "杭州东站19:09开，检票口：8B。"

    @Test
    fun `真机购票短信 → 车次 出发站 开车时刻`() {
        val now = at(2026, 6, 1, 12, 0)
        val t = RailTicketSms.parse("12306", REAL_SMS, now)!!
        assertEquals("G7661", t.train)
        assertEquals("杭州东站", t.depStation)
        assertEquals(at(2026, 6, 6, 19, 9), t.depAtMs)
        assertNull("短信里没有到达站，不该凭空造一个", t.arrCity)
    }

    @Test
    fun `行程提醒短信带到达城市 → 顺手记下`() {
        val now = at(2026, 7, 1, 9, 0)
        val body = "订单E016816818，何先生您已购7月14日G123次9车8C号北京南7:20开，" +
            "检票口二楼检口7。到达城市：张家界，多云，最高气温38度。中国铁路祝您一路平安。"
        val t = RailTicketSms.parse("12306", body, now)!!
        assertEquals("G123", t.train)
        assertEquals("北京南", t.depStation)
        assertEquals(at(2026, 7, 14, 7, 20), t.depAtMs)
        assertEquals("张家界", t.arrCity)
    }

    @Test
    fun `退票短信不记`() {
        assertNull(RailTicketSms.parse(
            "12306", "【铁路12306】您购买的6月6日G7661次车票已办理退票，票款将原路退回。"
        ))
    }

    @Test
    fun `不是 12306 的短信不记`() {
        assertNull(RailTicketSms.parse(
            "10086", "您已购6月6日G7661次7车11F号，杭州东站19:09开。"
        ))
    }

    @Test
    fun `没有车次的短信不记`() {
        assertNull(RailTicketSms.parse(
            "12306", "【铁路12306】您的账号已实名认证成功，祝您旅途愉快。"
        ))
    }

    @Test
    fun `凌晨收到当天车票 → 按当天算`() {
        // 凌晨 01:00 收到「G7661 19:09 开」：是今天傍晚那趟，不是昨天
        val now = at(2026, 6, 6, 1, 0)
        val t = RailTicketSms.parse("12306", REAL_SMS, now)!!
        assertEquals(at(2026, 6, 6, 19, 9), t.depAtMs)
    }

    @Test
    fun `12 月底买次年 1 月的票 → 补到明年`() {
        val now = at(2026, 12, 20, 10, 0)
        val t = RailTicketSms.parse(
            "12306", "【铁路12306】您已购1月5日G1234次3车5A号，北京南08:00开。", now
        )!!
        assertEquals(at(2027, 1, 5, 8, 0), t.depAtMs)
    }

    @Test
    fun `行程窗口从开车后 10 分钟开始`() {
        // 窗口由 RailTicketStore 管，这里只锁「缓冲 10 分钟」这个约定值
        val src = java.io.File("src/main/java/io/github/wumisc/safewalk/RailTicketStore.kt")
            .let { if (it.exists()) it else java.io.File("app/src/main/java/io/github/wumisc/safewalk/RailTicketStore.kt") }
            .readText()
        org.junit.Assert.assertTrue(
            "上车缓冲必须是 10 分钟",
            src.contains("BOARD_BUFFER_MS = 10L * 60_000L")
        )
        org.junit.Assert.assertTrue("窗口下界要加缓冲", src.contains("t.depAtMs + BOARD_BUFFER_MS"))
    }
}
