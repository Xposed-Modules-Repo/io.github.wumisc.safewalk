package io.github.wumisc.safewalk

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 【5.7.24 行程信号诊断】把「到站识别」的每一次判断留在本机。
 *
 * ## 为什么先做这个
 *
 * 144 的文案表来自几张截图，145 的车票窗口来自一条短信。真机上到底哪些通知会来、
 * 文案长什么样、误报集中在哪种助手，全靠猜。继续往词表里加词不会让识别变稳，
 * 只会让词表更难维护。
 *
 * 所以这一步只做一件事：**记录**。每条候选通知（命中与未命中）都落一行：
 * 时间 / 通道 / 包名 / 场景 / 标题与正文前 40 字（手机号与长数字已打码）。
 * 本机留最近 50 条可查，上报时随 diag.log 一起带走，按机型聚合后再决定 147 补什么。
 *
 * 存成纯文本行，不引入 JSON：出问题时用文件管理器也能看，不必再写解析器。
 */
object JourneySignalLog {

    const val MAX = 50
    private const val KEY = "journeySignalLog"
    private const val SEP = " | "

    /** 通道：出行 App 自己的通知 / 厂商助理转发 / 短信 / 测速状态机 */
    const val CH_APP = "app"
    const val CH_ASSISTANT = "assistant"
    const val CH_SMS = "sms"
    const val CH_MOTION = "motion"

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("safewalk_xsp", Context.MODE_PRIVATE)

    /**
     * 记一条。
     *
     * @param kind 判定出的场景；未命中传 null，这样「有这条通知但没认出来」
     *             才是诊断里最有价值的信息。
     */
    @JvmStatic
    fun record(
        ctx: Context,
        channel: String,
        pkg: String?,
        title: String?,
        text: String?,
        kind: JourneyEndPolicy.Kind?
    ) {
        try {
            val line = buildString {
                append(System.currentTimeMillis())
                append(SEP).append(channel)
                append(SEP).append(pkg ?: "-")
                append(SEP).append(kind?.name ?: "MISS")
                append(SEP).append(clip(title))
                append(SEP).append(clip(text))
            }
            val old = prefs(ctx).getString(KEY, "").orEmpty()
            val lines = if (old.isBlank()) mutableListOf() else old.split('\n').toMutableList()
            lines.add(line)
            while (lines.size > MAX) lines.removeAt(0)
            prefs(ctx).edit().putString(KEY, lines.joinToString("\n")).apply()
            DiagLog.log("[diag] 行程信号 ${channel} ${kind?.name ?: "未命中"} ${pkg ?: "-"}")
        } catch (_: Throwable) {
            // 诊断失败不能影响主流程
        }
    }

    /** 本机可读的整段文本（给诊断页显示） */
    @JvmStatic
    fun pretty(ctx: Context): String {
        val raw = prefs(ctx).getString(KEY, "").orEmpty()
        if (raw.isBlank()) return "还没有记录。\n\n收到行程类通知、购票短信或判停后，这里会出现一行。"
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        return raw.split('\n').joinToString("\n") { line ->
            val p = line.split(SEP)
            if (p.size < 6) line else {
                val ts = p[0].toLongOrNull() ?: 0L
                "${fmt.format(Date(ts))}  ${p[1]}  ${p[3]}  ${p[2]}\n    ${p[4]} / ${p[5]}"
            }
        }
    }

    @JvmStatic
    fun count(ctx: Context): Int {
        val raw = prefs(ctx).getString(KEY, "").orEmpty()
        return if (raw.isBlank()) 0 else raw.split('\n').count { it.isNotBlank() }
    }

    @JvmStatic
    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }

    /**
     * 截断并打码。
     *
     * 通知正文里常见「您已购 6 月 6 日 G7661 次」「订单 E295745618」这类内容：
     * 车次留着有用（要用来改词表），订单号、手机号、身份证号一律只留形状。
     */
    private fun clip(s: String?): String {
        if (s.isNullOrBlank()) return "-"
        var t = s.replace('\n', ' ').replace('|', '/').trim()
        t = t.replace(Regex("\\d{11,}"), "****")
        t = t.replace(Regex("\\d{6,}"), "****")
        return if (t.length > 40) t.substring(0, 40) + "…" else t
    }
}
