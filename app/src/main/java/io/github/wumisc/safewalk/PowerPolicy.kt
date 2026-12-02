package io.github.wumisc.safewalk

/**
 * 「省电计划」：SystemUI Hook 侧定时轮询的自适应节拍（纯逻辑，便于 JVM 单测）。
 *
 * ## 背景
 *
 * Hook 运行在 SystemUI 进程，`tickRunnable` 每 2 秒醒一次，跑 [check] + updateOverlay。
 * 这是**常驻**轮询：只要总开关开着，一天 86400 秒就要醒 4.3 万次。
 * 但真正需要 2 秒级响应的只有两种情况：
 *   · 用户正在走 —— 需要及时判定步数达标、触发提醒；
 *   · 路况预览正在显示 —— 需要及时下发显隐指令。
 * 其余时间（开机解锁后放口袋里不动）没有任何事要做，2 秒轮询纯属空转耗电。
 *
 * ## 关键前提：计步是事件驱动的，不靠轮询
 *
 * 计步来自加速度计 / TYPE_STEP_DETECTOR 的 `onSensorChanged` 回调，步子一来
 * 立刻累加，与 tick 无关。所以「放慢 tick」**不会**增加走路检测的延迟 ——
 * 它只是推迟了「每 2 分钟一条日志」「静置判定」这类不急的周期性杂活。
 * 走路一旦开始，下一次 tick（最多 5 秒后）就会看到步数并切回快节拍。
 *
 * ## 三档
 *
 * | 状态 | 节拍 | 理由 |
 * | --- | --- | --- |
 * | 总开关关 | [IDLE_OFF_MS] | 只清状态，5 秒足够 |
 * | 开但静置/无预览 | [IDLE_ON_MS] | 无事可做，放慢到 5 秒 |
 * | 正在走 或 预览显示中 | [ACTIVE_MS] | 需要及时响应，维持 2 秒 |
 *
 * 这样静止场景唤醒次数直接砍半以上，而走路体验零变化。
 */
object PowerPolicy {

    const val ACTIVE_MS = 2_000L
    const val IDLE_ON_MS = 5_000L
    const val IDLE_OFF_MS = 5_000L

    /**
     * 【5.7.24-lx104】熄屏档：屏幕黑着、人也没在走、预览没显示时，10 秒一拍。
     *
     * 口袋/床头放一夜是最长的常驻场景（8 小时 = 28800 秒）。原来 5 秒一拍要醒
     * 5760 次，每次还查一遍配置与前台包名；改成 10 秒只剩 2880 次。
     *
     * 安全性：所有提醒判定用的都是 `System.currentTimeMillis()`/`elapsedRealtime()`
     * 的**绝对时刻差**，不是「tick 累加计数」，放宽节拍只会让判定晚到最多 8 秒，
     * 不会漏判、不会把 45 分钟累计少算。熄屏时本来也没有悬浮窗要显隐；
     * 一旦人开始走（传感器事件把 walking 置真），下一拍立刻回到 2 秒档。
     */
    const val SCREEN_OFF_MS = 10_000L

    /**
     * 算下一次 tick 的间隔。
     *
     * @param masterOn 总开关
     * @param walking Hook 侧最近一次 check 判定的「正在走」
     * @param previewActive 路况预览是否正在显示（含手动预览窗口）
     */
    @JvmStatic
    fun tickIntervalMs(masterOn: Boolean, walking: Boolean, previewActive: Boolean): Long =
        tickIntervalMs(masterOn, walking, previewActive, true)

    /**
     * 带屏幕状态的版本（【5.7.24-lx104】）。
     *
     * 优先级：总开关关 > 走/预览 > 熄屏 > 亮屏静置。
     * 走/预览必须压过熄屏：用户熄屏走路时，判停与提醒仍要 2 秒级响应。
     *
     * @param screenOn 屏幕是否点亮；拿不到状态时按 true 处理（保守，不降频）
     */
    @JvmStatic
    fun tickIntervalMs(
        masterOn: Boolean,
        walking: Boolean,
        previewActive: Boolean,
        screenOn: Boolean
    ): Long {
        if (!masterOn) return IDLE_OFF_MS
        if (walking || previewActive) return ACTIVE_MS
        return if (screenOn) IDLE_ON_MS else SCREEN_OFF_MS
    }
}
