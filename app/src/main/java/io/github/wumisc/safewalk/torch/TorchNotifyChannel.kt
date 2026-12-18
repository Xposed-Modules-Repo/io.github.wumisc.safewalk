package io.github.wumisc.safewalk.torch

import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager

/**
 * 创建手电筒通知通道（适配Android O+）
 */
fun createTorchNotifyChannel(context: Context) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            TORCH_CHANNEL_ID,
            "SafeWalk夜间手电",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "夜间出行手电筒悬浮提醒"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200, 100, 200)
            setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION), null)
            // 【5.8.9】恢复锁屏可见：5.8.2 一刀切 SECRET 后，人在夜里锁着屏
            // 根本看不到这条提醒（用户反馈「最近看不着了」）。注意主路径已迁到
            // 应用进程的 SafeWalkNotificationManager.CHANNEL_TORCH_IDLE，
            // 这里是 Hook 旧路径的兜底渠道，保持同步设置。
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }
}
