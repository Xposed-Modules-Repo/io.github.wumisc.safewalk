package io.github.wumisc.safewalk

/**
 * 【5.7.20 夜间照明 · 手动否决】用户在城市路灯下不想点灯时，本次行走不再自动点亮。
 *
 * ## 为什么需要这一层
 *
 * 旧逻辑是「夜间 + 开关开 + 小窗显示 → 灯必须亮」。城市里半夜也有路灯，
 * 用户点通知上的「关灯」后，下一轮 doShow 又按开关算一遍 → 灯重新亮起；
 * 想真正关掉，只能回「智能提醒」把整个夜间手电功能关掉 —— 于是下次走到真的
 * 黑胡同里又得回去打开。功能一开一关，用户被夹在中间。
 *
 * 现在的语义是「按会话否决」：
 *  · 用户关一次灯 → 记录 [manualOffTs]，本次行走内一律不再自动点亮；
 *  · 用户再点一次「开灯」→ 清掉记录，回到自动规则；
 *  · **停走够久**（[WALK_GAP_RESET_MS]，默认 10 分钟）视为这一趟走完了，
 *    记录自动作废 —— 下一趟夜间出门仍按开关正常点灯。
 *
 * 纯逻辑、无 `android.*` 依赖，可直接单测。
 */
object NightTorchManualPolicy {

    /**
     * 停走多久算「上一趟走完了」。
     *
     * 取值理由：红绿灯、便利店停留都在 2~5 分钟内，10 分钟不动基本可以认定
     * 这趟行走结束。太短会让手动否决莫名失效（走两步灯又亮），太长则要等
     * 到下一趟走很久才恢复自动。
     */
    const val WALK_GAP_RESET_MS = 10L * 60_000L

    /** 手动关灯后，在「这一趟」里是否仍然压制自动点灯 */
    @JvmStatic
    fun suppressed(manualOffTs: Long, walking: Boolean, lastWalkTs: Long, now: Long): Boolean {
        if (manualOffTs <= 0L) return false
        // 时钟回拨 / 记录比现在更晚：状态不可信，直接放弃压制（宁可亮，不要卡死）
        if (manualOffTs > now) return false
        // 还在走：压制有效
        if (walking) return true
        // 已停：停够 WALK_GAP_RESET_MS 才解除，避免红灯 30 秒后灯又自己亮
        if (lastWalkTs <= 0L) return now - manualOffTs < WALK_GAP_RESET_MS
        return now - lastWalkTs < WALK_GAP_RESET_MS
    }

    /** 这次应当自动点亮吗（唯一入口，服务与单测共用） */
    @JvmStatic
    fun autoLit(linkEnabled: Boolean, night: Boolean, manualOffTs: Long,
                walking: Boolean, lastWalkTs: Long, now: Long): Boolean =
        linkEnabled && night && !suppressed(manualOffTs, walking, lastWalkTs, now)

    /** 记录是否该清掉（停走够久 / 时钟回拨） */
    @JvmStatic
    fun shouldClear(manualOffTs: Long, walking: Boolean, lastWalkTs: Long, now: Long): Boolean {
        if (manualOffTs <= 0L) return false
        if (manualOffTs > now) return true
        if (walking) return false
        return if (lastWalkTs <= 0L) now - manualOffTs >= WALK_GAP_RESET_MS
        else now - lastWalkTs >= WALK_GAP_RESET_MS
    }
}
