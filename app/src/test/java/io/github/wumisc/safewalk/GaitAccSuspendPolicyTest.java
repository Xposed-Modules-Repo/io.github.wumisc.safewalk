package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 【5.8.0 功耗】熄屏静置暂停加速度计的判定边界。
 */
public class GaitAccSuspendPolicyTest {

    private static final long NOW = 10_000_000L;

    private static boolean suspend(
            boolean suspended, boolean gaitRegistered, boolean stepReady,
            boolean screenOn, boolean walking, boolean showing, long lastStepTs) {
        return GaitAccSuspendPolicy.shouldSuspend(
                suspended, gaitRegistered, stepReady, screenOn, walking, showing,
                lastStepTs, NOW);
    }

    @Test
    public void suspends_onlyWhenScreenOffIdleAndStepDetectorReady() {
        long idle = NOW - GaitAccSuspendPolicy.IDLE_BEFORE_SUSPEND_MS - 1L;
        assertTrue(suspend(false, true, true, false, false, false, idle));
    }

    @Test
    public void keepsSamplingWhenScreenOnWalkingOrShowing() {
        long idle = 0L;
        assertFalse("亮屏不暂停", suspend(false, true, true, true, false, false, idle));
        assertFalse("行走中不暂停", suspend(false, true, true, false, true, false, idle));
        assertFalse("小窗显示不暂停", suspend(false, true, true, false, false, true, idle));
    }

    @Test
    public void refusesToSuspendWithoutHardwareStepDetector() {
        long idle = 0L;
        assertFalse("没有逐帧计步器就没有唤醒源，不能停",
                suspend(false, true, false, false, false, false, idle));
        assertFalse("加速度计已不在监听，无事可做",
                suspend(false, false, true, false, false, false, idle));
        assertFalse("已经暂停时不重复动作",
                suspend(true, true, true, false, false, false, idle));
    }

    @Test
    public void idleWindowIsTwoMinutes() {
        long justBefore = NOW - GaitAccSuspendPolicy.IDLE_BEFORE_SUSPEND_MS + 1L;
        assertFalse("差 1ms 未到 2 分钟", suspend(false, true, true, false, false, false, justBefore));
        long exactly = NOW - GaitAccSuspendPolicy.IDLE_BEFORE_SUSPEND_MS;
        assertTrue("满 2 分钟", suspend(false, true, true, false, false, false, exactly));
    }

    @Test
    public void neverHadStepCountsAsLongIdle() {
        assertTrue(suspend(false, true, true, false, false, false, 0L));
    }

    @Test
    public void resumeOnlyWhenSuspendedAndEvidence() {
        assertTrue(GaitAccSuspendPolicy.shouldResume(true, true));
        assertFalse(GaitAccSuspendPolicy.shouldResume(false, true));
        assertFalse(GaitAccSuspendPolicy.shouldResume(true, false));
    }
}
