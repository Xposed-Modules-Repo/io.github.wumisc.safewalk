package io.github.wumisc.safewalk

/**
 * 【5.8.0 功耗】什么时候可以把「步态加速度计」暂时关掉。
 *
 * 背景：`WalkPreviewService` 是 camera 前台服务，只要开着就一直以
 * `SENSOR_DELAY_UI`（约 16Hz）采加速度计。白天走路时这是必需的，但整夜
 * 熄屏静置时它就是纯耗电：每秒 16 次唤醒 + 16 次回调，一晚上几百万次，
 * 而这段时间根本不会有「走路」需要判定。
 *
 * 守夜交给硬件计步器（TYPE_STEP_DETECTOR，HAL 内部低功耗计数，每迈一步
 * 才回调一次）。一旦检测到步子就立刻把加速度计装回去，重走 GaitDetector
 * 的 8 步确认流程 —— 用户醒来走几步，小窗照常出现。
 *
 * 纯逻辑，方便单测；服务里只负责调用。
 */
object GaitAccSuspendPolicy {

    /** 熄屏且完全没步子多久之后才暂停：太短会把「坐下歇一会儿」也当成整夜静置。 */
    const val IDLE_BEFORE_SUSPEND_MS = 120_000L

    /**
     * @param suspended           当前是否已经暂停
     * @param gaitRegistered      加速度计监听是否仍在（false 时无事可做）
     * @param stepDetectorReady   硬件逐帧计步器是否可用（唯一的唤醒源，缺了就不能停）
     * @param screenInteractive   屏幕是否点亮
     * @param walking             是否已判定行走中
     * @param previewShowing      小窗是否正在显示
     * @param lastStepCallbackTs  最近一次步传感器回调（elapsedRealtime）；0=本次启动从未
     * @param nowElapsed          当前 elapsedRealtime
     */
    @JvmStatic
    fun shouldSuspend(
        suspended: Boolean,
        gaitRegistered: Boolean,
        stepDetectorReady: Boolean,
        screenInteractive: Boolean,
        walking: Boolean,
        previewShowing: Boolean,
        lastStepCallbackTs: Long,
        nowElapsed: Long
    ): Boolean {
        if (suspended || !gaitRegistered || !stepDetectorReady) return false
        // 亮屏、行走中、小窗显示中都不动：这三种场景随时可能需要波形
        if (screenInteractive || walking || previewShowing) return false
        // 从未有过步回调时按「已经静置很久」处理，否则熄屏后永远等不到第一次
        if (lastStepCallbackTs <= 0L) return true
        return nowElapsed - lastStepCallbackTs >= IDLE_BEFORE_SUSPEND_MS
    }

    /** 任何一条唤醒证据都要求立刻恢复；恢复本身在服务里做幂等。 */
    @JvmStatic
    fun shouldResume(suspended: Boolean, hasWakeEvidence: Boolean): Boolean =
        suspended && hasWakeEvidence
}
