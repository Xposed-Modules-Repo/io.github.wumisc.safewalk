package io.github.wumisc.safewalk

import java.util.Calendar

/**
 * 【5.7.23 火车行程】12306 购票 / 行程短信解析（纯逻辑，无 android 依赖）。
 *
 * ## 为什么走短信
 *
 * 厂商的「12306 行程卡片」是 12306 推给**系统助理**的数据，落在负一屏 / 超级岛里，
 * 没有公开接口可调，`NotificationListenerService` 也读不到卡片本身 —— 只能等助理
 * 恰好发一条通知（见 [ArrivalSignal.classifyAssistant]）。短信则是 12306 一定会发的，
 * 跨机型、跨系统，不依赖任何厂商。
 *
 * ## 短信里有什么、没有什么
 *
 * 真机原文（截图，2026-05）：
 * 「【铁路12306】订单E295745618，陈女士您已购6月6日G7661次7车11F号，
 *   杭州东站19:09开，检票口：8B。」
 *
 * 只有 **车次 / 出发站 / 开车时刻**，**没有到达站、也没有到达时间**。
 * 所以它不能算出「几点到」，只能用来确认「这趟确实是火车，几点开」——
 * 开车后把这趟的测速判停标成「到站了」而不是「到了」，慢速列车（C/K/T 字头
 * 时速 60~90）也不必硬凑 90 km/h 的高铁门槛。
 *
 * 行程提醒短信（中国铁路的 MMS）多一句「到达城市：张家界」，那就顺手记下来，
 * 供设置页显示，不参与判定。
 */
object RailTicketSms {

    /** 一条已识别的车票行程 */
    data class Ticket(
        val train: String,
        val depStation: String,
        val depAtMs: Long,
        val arrCity: String?
    )

    /** G7661 / D5101 / C6942 / K1234 / Z21 / T110 / Y…，中间可能被空格或全角分隔 */
    private val TRAIN_RE = Regex("([GDCZTKYS]\\s?\\d{1,4})\\s*次", RegexOption.IGNORE_CASE)

    /** 普速还有纯数字车次（1461 次），同一张短信里照样只写车次不看车种 */
    private val TRAIN_DIGIT_RE = Regex("(\\d{3,4})\\s*次")

    /** 「杭州东站19:09开」 —— 带「站」是最常见的写法 */
    private val DEP_WITH_STATION_RE =
        Regex("([\\u4e00-\\u9fa5]{2,10}站)\\s*(\\d{1,2})[:：](\\d{2})\\s*开")

    /** 老短信会省掉「站」字：「北京南7:20开」 */
    private val DEP_BARE_RE =
        Regex("([\\u4e00-\\u9fa5]{2,6})\\s*(\\d{1,2})[:：](\\d{2})\\s*开")

    private val DATE_RE = Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日")
    private val ARR_CITY_RE = Regex("到达城市[:：]\\s*([\\u4e00-\\u9fa5]{2,10})")

    /** 来源标记：正文字样或发送号码，任一命中即可 */
    private val SOURCE_WORDS = listOf("12306", "中国铁路", "铁路客服")

    /** 这些短信说的是「这趟没了」或「还没定」，不是一条要等的行程。改签短信本身是有效行程，照记。 */
    private val NEGATIVE_WORDS = listOf("退票", "候补", "抢票", "失败", "取消")

    /**
     * 解析一条短信。
     *
     * @param sender 发送号码（可为空，部分机型的 pdus 拿不到）
     * @param body   短信正文（多段已拼接）
     * @param nowMs  当前时刻，用来补年份、判「日期已过」；单测直接喂固定值
     */
    @JvmStatic
    @JvmOverloads
    fun parse(sender: String?, body: String?, nowMs: Long = System.currentTimeMillis()): Ticket? {
        val b = body?.replace('\u3000', ' ')?.trim() ?: return null
        if (b.isEmpty()) return null

        val fromNumber = sender?.contains("12306") == true
        if (!fromNumber && SOURCE_WORDS.none { b.contains(it) }) return null
        if (NEGATIVE_WORDS.any { b.contains(it) }) return null

        val train = (TRAIN_RE.find(b) ?: TRAIN_DIGIT_RE.find(b))
            ?.groupValues?.get(1)?.replace(" ", "")?.uppercase()
            ?: return null

        val dep = DEP_WITH_STATION_RE.find(b) ?: DEP_BARE_RE.find(b) ?: return null
        val station = cleanStation(dep.groupValues[1])
        val hour = dep.groupValues[2].toIntOrNull() ?: return null
        val minute = dep.groupValues[3].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null

        val date = DATE_RE.find(b)
        val month = date?.groupValues?.get(1)?.toIntOrNull()
        val day = date?.groupValues?.get(2)?.toIntOrNull()
        val depAt = departureAt(month, day, hour, minute, nowMs) ?: return null

        return Ticket(
            train = train,
            depStation = station,
            depAtMs = depAt,
            arrCity = ARR_CITY_RE.find(b)?.groupValues?.get(1)?.trim()
        )
    }

    /**
     * 老格式里「北京南7:20开」前面黏着「…11F号，」这类字符，
     * 按标点/「号」/「车」切开，只留最后一截当地名。
     */
    private fun cleanStation(raw: String): String {
        var s = raw
        for (sep in listOf("号", "，", "。", "、")) {
            val i = s.lastIndexOf(sep)
            if (i >= 0 && i < s.length - 1) s = s.substring(i + 1)
        }
        return s.trim()
    }

    /**
     * 补年份：短信只写「6月6日」。
     *
     * · 没写日期（少数行程短信）→ 用今天；若这个点已经过去 2 小时以上，按明天算
     *   （半夜收到「19:09开」的票，说的多半是明天那趟）。
     * · 写了日期但落在 30 天前 → 一定是明年的票（12 月底买 1 月初的票）。
     */
    private fun departureAt(
        month: Int?, day: Int?, hour: Int, minute: Int, nowMs: Long
    ): Long? {
        if (month != null && day != null && (month !in 1..12 || day !in 1..31)) return null
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        if (month != null && day != null) {
            cal.set(Calendar.MONTH, month - 1)
            cal.set(Calendar.DAY_OF_MONTH, day)
        }
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        var ts = cal.timeInMillis
        if (ts < nowMs - 30L * 24 * 3600_000L) {
            cal.add(Calendar.YEAR, 1)
            ts = cal.timeInMillis
        } else if (month == null && ts < nowMs - 2L * 3600_000L) {
            cal.add(Calendar.DAY_OF_MONTH, 1)
            ts = cal.timeInMillis
        }
        return ts
    }
}
