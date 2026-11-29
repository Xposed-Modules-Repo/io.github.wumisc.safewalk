package io.github.wumisc.safewalk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 【5.7.20】夜间照明手动否决策略。
 *
 * 这些用例锁住的是用户真机上踩到的坑：大城市有路灯时关灯 → 下一轮重算又亮
 * → 只能回设置关功能。回归点任何一条挂了，都意味着「关灯关不掉」会复发。
 */
class NightTorchManualPolicyTest {

    private val gap = NightTorchManualPolicy.WALK_GAP_RESET_MS
    private val now = 1_700_000_000_000L

    @Test
    fun `没有否决记录时按开关与夜间直接点亮`() {
        assertTrue(NightTorchManualPolicy.autoLit(true, true, 0L, true, now, now))
        assertFalse(NightTorchManualPolicy.autoLit(false, true, 0L, true, now, now))
        assertFalse(NightTorchManualPolicy.autoLit(true, false, 0L, true, now, now))
    }

    @Test
    fun `关过灯后仍在走路则一直压制`() {
        val off = now - 30_000L
        assertFalse(
            NightTorchManualPolicy.autoLit(true, true, off, true, now - 5_000L, now)
        )
        // 走了 40 分钟也不该自己亮回来：这一趟用户已经明确不要灯
        assertFalse(
            NightTorchManualPolicy.autoLit(true, true, now - 40 * 60_000L, true, now - 5_000L, now)
        )
    }

    @Test
    fun `刚停下不到十分钟仍然压制`() {
        val off = now - 60_000L
        val lastWalk = now - 60_000L
        assertTrue(NightTorchManualPolicy.suppressed(off, false, lastWalk, now))
        assertFalse(NightTorchManualPolicy.autoLit(true, true, off, false, lastWalk, now))
    }

    @Test
    fun `停走满十分钟视为这一趟结束，否决作废`() {
        val off = now - 20 * 60_000L
        val lastWalk = now - gap
        assertFalse(NightTorchManualPolicy.suppressed(off, false, lastWalk, now))
        assertTrue(NightTorchManualPolicy.autoLit(true, true, off, false, lastWalk, now))
        assertTrue(NightTorchManualPolicy.shouldClear(off, false, lastWalk, now))
    }

    @Test
    fun `正在走路时不清记录`() {
        val off = now - 15 * 60_000L
        assertFalse(NightTorchManualPolicy.shouldClear(off, true, now, now))
        assertTrue(NightTorchManualPolicy.suppressed(off, true, now, now))
    }

    @Test
    fun `时钟回拨不压制也不卡死`() {
        val off = now + 60_000L
        assertFalse(NightTorchManualPolicy.suppressed(off, true, 0L, now))
        assertTrue(NightTorchManualPolicy.shouldClear(off, true, 0L, now))
        assertTrue(NightTorchManualPolicy.autoLit(true, true, off, true, 0L, now))
    }

    @Test
    fun `没有走过的基线时按关灯时刻判断`() {
        val off = now - 3 * 60_000L
        assertTrue(NightTorchManualPolicy.suppressed(off, false, 0L, now))
        val old = now - gap - 1
        assertFalse(NightTorchManualPolicy.suppressed(old, false, 0L, now))
        assertTrue(NightTorchManualPolicy.shouldClear(old, false, 0L, now))
    }
}
