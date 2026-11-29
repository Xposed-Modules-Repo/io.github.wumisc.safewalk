package io.github.wumisc.safewalk

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 【5.7.21 行程结束】微信报平安：把「我到了 + 位置」带进微信，用户选人后点发送。
 *
 * ## 为什么是 ACTION_SEND 而不是自动发
 *
 * 微信没有任何公开接口能替用户发消息。唯一能「带着内容进去」的正规通道是系统分享
 * （`ACTION_SEND` text/plain，`setPackage("com.tencent.mm")`）：微信会弹自己的
 * 「选择聊天」，正文已经填在输入框里，用户只需挑人并点发送。
 *
 * 这条路的好处是把「发给谁」留给用户 —— 报平安不一定是发给急救卡那个人，
 * 有人在家庭群、有人在对象那里。
 *
 * ## 为什么最多等 1.5 秒地名
 *
 * 系统 Geocoder 是阻塞调用，网络差时能卡好几秒。「刚落地想赶紧报平安」的人
 * 不该盯着一个空白页；1.5 秒拿不到地名就只带坐标发出去，坐标本来就能定位到街区。
 *
 * ## 兜底
 *
 * 微信未装或被拒：文案已进剪贴板，提示「已复制，去微信里粘贴」。
 * 绝不假装已发送。
 */
class PeaceShareActivity : android.app.Activity() {

    companion object {
        private const val TAG = "peace-share"
        private const val WECHAT_PKG = "com.tencent.mm"
        private const val ADDRESS_WAIT_MS = 1_500L
    }

    private val main = Handler(Looper.getMainLooper())
    private var launched = false

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(applicationContext)

        EmergencyVault.init(this)
        val userName = EmergencyVault.readCard().name
        val coord = PeaceReport.lastCoordinate(this)

        // 透明窗口，只为拿到一次「前台身份」以便拉起微信；用户看不到这一页
        Thread {
            val latch = CountDownLatch(1)
            var address = ""
            Thread {
                address = PeaceReport.addressOf(this, coord)
                latch.countDown()
            }.start()
            latch.await(ADDRESS_WAIT_MS, TimeUnit.MILLISECONDS)
            val msg = PeaceReport.message(userName, address, coord, System.currentTimeMillis())
            main.post { deliver(msg, address.isNotEmpty()) }
        }.start()
    }

    private fun deliver(text: String, withAddress: Boolean) {
        if (launched || isFinishing || isDestroyed) return
        copy(text)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            setPackage(WECHAT_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(send)
            launched = true
            DiagLog.log("[$TAG] 已交给微信分享（带地名=$withAddress），等用户选人并点发送")
        } catch (e: ActivityNotFoundException) {
            DiagLog.log("[$TAG] 微信不可用，复制后打开微信首页")
            fallbackOpenWeChat()
        } catch (t: Throwable) {
            DiagLog.log("[$TAG] 分享失败: ${t.javaClass.simpleName}")
            fallbackOpenWeChat()
        }
        finish()
    }

    private fun fallbackOpenWeChat() {
        val open = packageManager.getLaunchIntentForPackage(WECHAT_PKG)
        if (open != null) {
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(open)
            } catch (_: Throwable) {
            }
            toast("文案已复制，进微信粘贴给家人")
        } else {
            toast("没装微信：文案已复制，可用短信发送")
        }
    }

    private fun copy(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("报平安", text))
        } catch (_: Throwable) {
        }
    }

    private fun toast(msg: String) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
        }
    }
}
