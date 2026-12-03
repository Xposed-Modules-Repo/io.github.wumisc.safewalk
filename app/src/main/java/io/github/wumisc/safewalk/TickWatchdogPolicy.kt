package io.github.wumisc.safewalk

/**
 * 【5.8.0 稳定性】常驻巡检链的自愈判定。
 *
 * `WalkPreviewService.gaitTick` 是一条自己排自己的链（正常节拍 1s / 3s / 8s）。
 * 链一旦断掉，服务还在、通知还在、心跳也还在，但判走、判停、久走、夜间提醒
 * 全部无声停摆 —— 表现和「用户没走路」完全一样，只能重启进程才恢复。
 * 5.7.24-lx104 已经把续链放进 finally 挡住了已知路径；这里再加一层外部看门狗：
 * 独立线程定期看「上一拍的时间戳」，太久没动就重挂一条链并留痕。
 *
 * 纯逻辑，方便单测。
 */
object TickWatchdogPolicy {

    /** 看门狗自身的检查周期。 */
    const val CHECK_INTERVAL_MS = 60_000L

    /**
     * 判「链断了」的门槛。
     *
     * 最慢的正常节拍是熄屏静置 8 秒；90 秒 = 11 拍，足以跨过一次 GC / 主线程
     * 短暂卡顿 / ROM 的冻结窗口，又不会把真停了的功能一直藏到用户发现。
     */
    const val STALE_AFTER_MS = 90_000L

    @JvmStatic
    fun shouldRearm(lastTickAtElapsed: Long, nowElapsed: Long): Boolean {
        if (lastTickAtElapsed <= 0L) return false // 尚未起跑，由 onCreate 自己排
        return nowElapsed - lastTickAtElapsed >= STALE_AFTER_MS
    }
}
