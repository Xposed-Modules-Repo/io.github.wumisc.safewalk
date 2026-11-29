package io.github.wumisc.safewalk

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 【5.7.23 火车行程】已识别车票的本地存档（只存一趟，新的覆盖旧的）。
 *
 * 存进去的是一条「提示」，不是行程管理器：**发车后 10 分钟**起、到发车后 12 小时，
 * 这段时间里测速判停一律算「到站」；判停发出提醒后即清除，避免同一趟反复弹。
 *
 * 10 分钟缓冲是用户定的：短信只写「19:09 开」，而从检票、进站台到真正坐稳，
 * 中国人普遍留了这段余量；提前开窗会把「在站台上找车厢」误算成已到站。
 */
object RailTicketStore {

    /** 开车后先等这段再进「在跑」状态 —— 上车缓冲 */
    private const val BOARD_BUFFER_MS = 10L * 60_000L

    /** 最长的在跑窗口：G 字头也就 8 小时上下，12 小时兜住极端晚点 */
    private const val TAIL_MS = 12L * 3600_000L

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("safewalk_xsp", Context.MODE_PRIVATE)

    @JvmStatic
    fun save(ctx: Context, t: RailTicketSms.Ticket) {
        prefs(ctx).edit()
            .putString(SafeWalkPrefKey.railTicketTrain, t.train)
            .putString(SafeWalkPrefKey.railTicketDepStation, t.depStation)
            .putLong(SafeWalkPrefKey.railTicketDepTs, t.depAtMs)
            .putString(SafeWalkPrefKey.railTicketArrCity, t.arrCity ?: "")
            .apply()
    }

    @JvmStatic
    fun load(ctx: Context): RailTicketSms.Ticket? {
        val p = prefs(ctx)
        val train = p.getString(SafeWalkPrefKey.railTicketTrain, null) ?: return null
        val station = p.getString(SafeWalkPrefKey.railTicketDepStation, null) ?: return null
        val depAt = p.getLong(SafeWalkPrefKey.railTicketDepTs, 0L)
        if (depAt <= 0L) return null
        val city = p.getString(SafeWalkPrefKey.railTicketArrCity, null)
        return RailTicketSms.Ticket(train, station, depAt, city?.takeIf { it.isNotBlank() })
    }

    /** 现在是否处在这趟车的「在跑」窗口内（发车 + 10 分钟缓冲之后） */
    @JvmStatic
    fun isRailWindow(ctx: Context, nowMs: Long): Boolean {
        val t = load(ctx) ?: return false
        return nowMs >= t.depAtMs + BOARD_BUFFER_MS && nowMs <= t.depAtMs + TAIL_MS
    }

    @JvmStatic
    fun clear(ctx: Context) {
        prefs(ctx).edit()
            .remove(SafeWalkPrefKey.railTicketTrain)
            .remove(SafeWalkPrefKey.railTicketDepStation)
            .remove(SafeWalkPrefKey.railTicketDepTs)
            .remove(SafeWalkPrefKey.railTicketArrCity)
            .apply()
    }

    /** 设置页一行摘要，如「G7661 · 杭州东站 19:09 开」；没有车票返回 null */
    @JvmStatic
    fun summary(ctx: Context): String? {
        val t = load(ctx) ?: return null
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(t.depAtMs))
        val city = t.arrCity?.let { " → $it" } ?: ""
        return "${t.train} · ${t.depStation} $time 开$city"
    }
}
