package io.github.wumisc.safewalk

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 【5.7.23 火车行程】12306 购票短信 → 记成一条「这趟在跑」的提示。
 *
 * 短信是 12306 唯一跨机型保底会发的东西，比任何厂商卡片都稳定；
 * 但正文明文只含车次、出发站、开车时刻（见 [RailTicketSms]），所以这里只做记录，
 * 不在这条短信上弹任何东西 —— 提醒交给开到站时的测速判停。
 *
 * 只收 `SMS_RECEIVED`，不读收件箱（不需要 READ_SMS）。
 * 权限没给时系统不会投递，所以 `onReceive` 里再兜一次 checkSelfPermission。
 */
class SmsTicketReceiver : BroadcastReceiver() {

    override fun onReceive(ctx: Context?, intent: Intent?) {
        val c = ctx?.applicationContext ?: return
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            if (ContextCompat.checkSelfPermission(c, Manifest.permission.RECEIVE_SMS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            // 总开关关着就没必要记：功能都不提醒，存一条车票只会让设置页文案骗人
            if (!ArrivalSignalService.isEnabled(c)) return

            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (msgs.isEmpty()) return
            val sender = msgs.firstOrNull()?.originatingAddress
            val body = buildString {
                for (m in msgs) append(m?.messageBody ?: "")
            }
            val ticket = RailTicketSms.parse(sender, body) ?: return
            RailTicketStore.save(c, ticket)
            val hm = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(Date(ticket.depAtMs))
            // 【5.7.24】短信这条也要进诊断：哪天用户说「我买了票却没反应」，
            // 一看就知道是没收到、还是解析没认出来。
            JourneySignalLog.record(
                c, JourneySignalLog.CH_SMS, sender ?: "12306",
                "${ticket.train} ${ticket.depStation} $hm",
                ticket.arrCity?.let { "到达城市=$it" } ?: "-",
                JourneyEndPolicy.Kind.RAIL
            )
            DiagLog.log(
                "[rail] 记下行程 ${ticket.train} ${ticket.depStation} 开车=$hm"
                    + (ticket.arrCity?.let { " 到达城市=$it" } ?: "")
            )
        } catch (t: Throwable) {
            DiagLog.log("[rail] 解析购票短信失败: ${t.javaClass.simpleName}")
        }
    }
}
