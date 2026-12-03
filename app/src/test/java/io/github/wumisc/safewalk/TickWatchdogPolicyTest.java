package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 【5.8.0 稳定性】巡检链停摆判定。 */
public class TickWatchdogPolicyTest {

    private static final long NOW = 5_000_000L;

    @Test
    public void notRearmedBeforeFirstTick() {
        assertFalse(TickWatchdogPolicy.shouldRearm(0L, NOW));
    }

    @Test
    public void rearmedAfterStaleWindow() {
        assertTrue(TickWatchdogPolicy.shouldRearm(
                NOW - TickWatchdogPolicy.STALE_AFTER_MS, NOW));
        assertFalse(TickWatchdogPolicy.shouldRearm(
                NOW - TickWatchdogPolicy.STALE_AFTER_MS + 1L, NOW));
    }

    @Test
    public void staleWindowCoversSlowestNormalCadence() {
        // 最慢正常节拍 8 秒（熄屏静置），90 秒门槛必须远大于它
        assertTrue(TickWatchdogPolicy.STALE_AFTER_MS >= 8_000L * 10);
        assertTrue(TickWatchdogPolicy.CHECK_INTERVAL_MS < TickWatchdogPolicy.STALE_AFTER_MS);
    }
}
