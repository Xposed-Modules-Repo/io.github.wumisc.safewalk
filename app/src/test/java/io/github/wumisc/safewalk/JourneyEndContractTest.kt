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
}
