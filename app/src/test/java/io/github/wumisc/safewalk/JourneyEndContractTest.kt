package io.github.wumisc.safewalk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 【5.7.21】行程结束报平安的硬约束。
 *
 * 这几条改坏了就等于「App 背着用户发消息」或「提醒永远不来」，必须锁住：
 *  · 微信只能走系统分享，绝不自己调发送接口；
 *  · 通知使用权服务必须注册，且只听通知、不申请多余权限；
 *  · 开关字段与通知按钮必须真实存在。
 */
class JourneyEndContractTest {

    private fun read(rel: String): String {
        val f = File("src/main/$rel")
        return if (f.exists()) f.readText() else File("app/src/main/$rel").readText()
    }

    @Test
    fun `微信走系统分享且指定微信包名`() {
        val src = read("java/io/github/wumisc/safewalk/PeaceShareActivity.kt")
        assertTrue("必须用 ACTION_SEND 分享文本", src.contains("Intent.ACTION_SEND"))
        assertTrue("必须限定微信包名", src.contains("com.tencent.mm"))
        assertTrue("必须把正文放进 EXTRA_TEXT", src.contains("Intent.EXTRA_TEXT"))
        assertFalse("不得自己拼微信协议或调用发送接口", src.contains("sendReq"))
    }

    @Test
    fun `通知使用权服务已注册`() {
        val m = read("AndroidManifest.xml")
        assertTrue(m.contains("android.service.notification.NotificationListenerService"))
        assertTrue(m.contains("BIND_NOTIFICATION_LISTENER_SERVICE"))
        assertTrue(m.contains(".ArrivalSignalService"))
    }

    @Test
    fun `三个场景的文案各不相同`() {
        val nm = read("java/io/github/wumisc/safewalk/SafeWalkNotificationManager.kt")
        assertTrue(nm.contains("落地了？报个平安"))
        assertTrue(nm.contains("到站了？报个平安"))
        assertTrue(nm.contains("到了？报个平安"))
        assertTrue("必须有微信按钮", nm.contains("微信报平安"))
        assertTrue("必须有短信按钮", nm.contains("短信报平安"))
    }

    @Test
    fun `开关与授权入口都在智能提醒页`() {
        val layout = read("res/layout/activity_smart_reminder.xml")
        assertTrue(layout.contains("@+id/sw_journey_end"))
        assertTrue(layout.contains("@+id/row_journey_perm"))
        val act = read("java/io/github/wumisc/safewalk/SmartReminderActivity.java")
        assertTrue("开关必须落库", act.contains("SafeWalkPrefKey.journeyEndReport"))
        assertTrue("必须能跳到系统授权页", act.contains("ArrivalSignalService.openGrantSettings"))
    }

    // ---------------------------------------------------- 5.7.23 短信状态机

    @Test
    fun `短信接收器只登记行程 不申请读收件箱`() {
        val m = read("AndroidManifest.xml")
        assertTrue("必须声明 RECEIVE_SMS", m.contains("android.permission.RECEIVE_SMS"))
        assertTrue("不得申请 READ_SMS（只收广播，不读收件箱）", !m.contains("android.permission.READ_SMS"))
        assertTrue("接收器必须注册", m.contains(".SmsTicketReceiver"))
        assertTrue("短信广播要有 BROADCAST_SMS 保护", m.contains("android.permission.BROADCAST_SMS"))
        val r = read("java/io/github/wumisc/safewalk/SmsTicketReceiver.kt")
        assertTrue("只用 SMS_RECEIVED", r.contains("SMS_RECEIVED_ACTION"))
        assertTrue("解析结果落库", r.contains("RailTicketStore.save"))
    }

    @Test
    fun `短信通道接到状态机与设置页`() {
        val svc = read("java/io/github/wumisc/safewalk/ArrivalSignalService.kt")
        assertTrue("采样前要读车票窗口", svc.contains("RailTicketStore.isRailWindow"))
        assertTrue("要把车票提示喂给状态机", svc.contains("policy.setRailHint"))
        assertTrue("铁路提醒后清掉车票", svc.contains("RailTicketStore.clear"))
        val layout = read("res/layout/activity_smart_reminder.xml")
        assertTrue("设置页要有短信行", layout.contains("@+id/row_sms_perm"))
        val act = read("java/io/github/wumisc/safewalk/SmartReminderActivity.java")
        assertTrue("要能申请短信权限", act.contains("Manifest.permission.RECEIVE_SMS"))
    }

    @Test
    fun `厂商助理通道按车次门控`() {
        val s = read("java/io/github/wumisc/safewalk/ArrivalSignal.kt")
        assertTrue("要有助理包名表", s.contains("ASSISTANT_PACKAGES"))
        assertTrue("小米智能助理必须在表里", s.contains("com.miui.personalassistant"))
        assertTrue("要有更严的助理判定", s.contains("fun classifyAssistant"))
        val svc = read("java/io/github/wumisc/safewalk/ArrivalSignalService.kt")
        assertTrue("服务要接助理通道", svc.contains("isAssistantApp"))
    }
}
