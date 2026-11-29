package io.github.wumisc.safewalk

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 【5.7.24】行程信号诊断的硬约束。
 *
 * 这几条一断，诊断就退化成「只在命中时记一条」，等于把最该看的
 * 「收到通知但没认出来」又藏起来了 —— 下一版会继续靠猜文案。
 */
class JourneyDiagContractTest {

    private fun read(rel: String): String {
        val f = File("src/main/$rel")
        return if (f.exists()) f.readText() else File("app/src/main/$rel").readText()
    }

    @Test
    fun `记录器留存上限 50 条且落盘前打码`() {
        val s = read("java/io/github/wumisc/safewalk/JourneySignalLog.kt")
        assertTrue("上限必须是 50", s.contains("const val MAX = 50"))
        assertTrue("要有出行 App 通道", s.contains("const val CH_APP"))
        assertTrue("要有助理通道", s.contains("const val CH_ASSISTANT"))
        assertTrue("要有短信与测速通道", s.contains("CH_SMS") && s.contains("CH_MOTION"))
        assertTrue("未命中要写成 MISS", s.contains("\"MISS\""))
        assertTrue("长数字必须打码", s.contains("Regex(\"\\\\d{6,}\")"))
        assertTrue("正文要截到 40 字", s.contains("substring(0, 40)"))
    }

    @Test
    fun `三条来源都写进诊断`() {
        val svc = read("java/io/github/wumisc/safewalk/ArrivalSignalService.kt")
        assertTrue("通知命中与未命中都要记", svc.contains("JourneySignalLog.record"))
        assertTrue("未命中也要记（不能只在 kind 非空时记）",
            svc.contains("kind != null || ArrivalSignal.looksRelevant"))
        assertTrue("测速判停要记", svc.contains("JourneySignalLog.CH_MOTION"))
        val sms = read("java/io/github/wumisc/safewalk/SmsTicketReceiver.kt")
        assertTrue("短信识别要记", sms.contains("JourneySignalLog.CH_SMS"))
    }

    @Test
    fun `诊断页入口与上报通道`() {
        val m = read("AndroidManifest.xml")
        assertTrue("诊断页必须注册且不导出",
            m.contains(".JourneyDiagActivity") && m.contains("android:exported=\"false\""))
        val layout = read("res/layout/activity_smart_reminder.xml")
        assertTrue("智能提醒页要有入口行", layout.contains("@+id/row_journey_diag"))
        assertTrue("入口要显示条数", layout.contains("@+id/tv_journey_diag"))
        val act = read("java/io/github/wumisc/safewalk/JourneyDiagActivity.kt")
        assertTrue("上报复用 DiagUploader", act.contains("DiagUploader.upload"))
        assertTrue("未同意时不得替用户开", act.contains("DiagUploader.hasConsented"))
        val page = read("res/layout/activity_journey_diag.xml")
        assertTrue("诊断页要有正文与两个按钮",
            page.contains("@+id/tv_diag") && page.contains("@+id/btn_upload") && page.contains("@+id/btn_clear"))
    }
}
