package io.github.wumisc.safewalk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.github.wumisc.safewalk.torch.TorchResult

/**
 * 手电通知按钮的落点（**应用进程**）。
 *
 * 通知由两个进程发出：
 *  · Hook（SystemUI）里的夜间照明提醒与静置提醒；
 *  · 应用自己的提醒卡片。
 * 以前按钮都投给 SystemUI 的 Hook，由它调 setTorchMode。现在统一投到这里，
 * 因为只有应用进程知道「自己的后视预览是不是正占着摄像头」，也只有它能先
 * 把预览收起来。Hook 那条通道保留作兜底，但不再是主路径。
 *
 * 跨进程（SystemUI → 应用）必须是 exported，靠令牌挡伪造。
 */
class TorchActionReceiver : BroadcastReceiver() {

    companion object {
        // @JvmField：跨层直接读常量，避免走 Companion.getX()
        @JvmField val ACTION_TORCH_ON = io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_ON
        @JvmField val ACTION_TORCH_OFF = io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_OFF
        /** 【5.8.9】Hook 委托：手电静置省电提醒由应用进程（本接收器）发通知 */
        @JvmField val ACTION_TORCH_IDLE_NOTIFY =
            io.github.wumisc.safewalk.torch.ACTION_TORCH_IDLE_NOTIFY
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // 【5.8.9】手电静置提醒：Hook 在 SystemUI 里点不了「本应用的通知」，
        // 只发指令过来，由应用进程真正 notify（包名/渠道都归属本应用）。
        if (action == ACTION_TORCH_IDLE_NOTIFY) {
            if (!ReceiverCompat.isTrustedCommand(
                    this, intent.getStringExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN)
                )
            ) return
            val app = context.applicationContext
            DiagLog.init(app)
            DiagLog.log("[torch] 收到 Hook 委托：手电静置提醒 → 应用进程发通知")
            try {
                SafeWalkNotificationManager(app).torchIdleReminder()
            } catch (t: Throwable) {
                DiagLog.log("[torch] 手电静置提醒发送失败: ${t.message}")
            }
            return
        }
        if (action != ACTION_TORCH_ON && action != ACTION_TORCH_OFF) return
        // uid 优先（API 34+）+ 令牌兜底：否则任意应用发一条广播就能点灯/熄灯
        if (!ReceiverCompat.isTrustedCommand(
                this, intent.getStringExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN)
            )
        ) return

        val app = context.applicationContext
        DiagLog.init(app)
        val enable = action == ACTION_TORCH_ON
        DiagLog.log("[torch] 通知按钮: ${if (enable) "开灯" else "关灯"}")

        TorchController.set(app, enable) { r: TorchResult ->
            if (!r.ok) {
                // 失败必须说出来。以前这里只有一行 false 日志，
                // 用户看到的就是「按了没反应」
                try {
                    Toast.makeText(app, "手电打不开：${r.message}", Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
